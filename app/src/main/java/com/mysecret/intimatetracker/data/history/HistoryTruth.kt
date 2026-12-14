package com.mysecret.intimatetracker.data.history

import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.domain.RecordHistoryLinks
import com.mysecret.intimatetracker.domain.RecordLinkSelection
import com.mysecret.intimatetracker.domain.ResolvedLink
import com.mysecret.intimatetracker.domain.ResolvedLinks
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.partnerDisplayName
import com.mysecret.intimatetracker.domain.resolveLinkLabels
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 历史真相 module。
 *
 * 写侧：把 record 的关联解析成规范 label 并落库；字典 / 伴侣改名时同步刷新全部历史 label。
 * 读侧：只按 label 渲染标记（详情 / 编辑幽灵项 / 筛选标签），不再用父行当前名覆盖 label。
 *
 * label 是历史展示名的唯一真相；调用方只传 id，不传名字，也不拼后缀。
 * 写方法需要在调用方的 Room 事务里执行，保证父行 / 关联 / label 同步。
 */
@Singleton
class HistoryTruth @Inject constructor(
    private val db: AppDatabase,
) {

    /** 解析待写入的关联，返回规范 label；一个人 / 有伴侣不再单独存储，统一由关联推导。 */
    suspend fun resolveLinks(
        recordId: String?,
        selection: RecordLinkSelection,
    ): ResolvedLinks {
        val recordDao = db.recordDao()
        val previousPartnerLabels = recordId
            ?.let { recordDao.partnerLinkRows(it).associate { link -> link.partnerId to link.label } }
            .orEmpty()
        val currentPartnerNames = selection.partnerIds.distinct().associateWith { id ->
            db.partnerDao().findIncludingDeleted(id)?.name
        }
        val partners = resolveLinkLabels(selection.partnerIds, currentPartnerNames, previousPartnerLabels)

        val previousDictionaryLabels = recordId
            ?.let { id ->
                recordDao.dictionaryLinkRows(id)
                    .groupBy({ it.kind }, { it.itemId to it.label })
                    .mapValues { (_, rows) -> rows.toMap() }
            }
            .orEmpty()
        val dictionary = DictionaryKind.entries.associateWith { kind ->
            val ids = selection.idsFor(kind)
            val currentNames = ids.distinct().associateWith { id ->
                db.dictionaryDao().byIdIncludingDeleted(kind.key, id)?.name
            }
            resolveLinkLabels(ids, currentNames, previousDictionaryLabels[kind.key].orEmpty())
        }
        return ResolvedLinks(partners = partners, dictionary = dictionary)
    }

    /** 用解析结果整体替换一条记录的关联；必须在调用方事务里执行。 */
    suspend fun replaceLinks(recordId: String, links: ResolvedLinks) {
        val dao = db.recordDao()
        dao.clearPartners(recordId)
        dao.clearDictionaryLinks(recordId)
        links.partners.forEach { link ->
            dao.linkPartner(RecordPartnerCrossRef(recordId = recordId, partnerId = link.id, label = link.label))
        }
        links.dictionary.forEach { (kind, items) ->
            items.forEach { link ->
                dao.linkDictionary(
                    RecordDictionaryRef(recordId = recordId, kind = kind.key, itemId = link.id, label = link.label),
                )
            }
        }
    }

    /** 字典改名 / 恢复改名：刷新这个 id 的全部历史 label；必须在调用方事务里执行。 */
    suspend fun syncDictionaryName(kind: DictionaryKind, id: String, name: String) {
        db.recordDao().relabelDictionary(kind.key, id, name)
    }

    /** 伴侣改名 / 恢复改名：刷新这个 id 的全部历史 label；必须在调用方事务里执行。 */
    suspend fun syncPartnerName(id: String, name: String) {
        db.recordDao().relabelPartner(id, name)
    }

    /** 详情 / 编辑读取：关联 label 已是真相，这里只按父行状态补伴侣标记。 */
    suspend fun linksFor(recordId: String): RecordHistoryLinks {
        val dao = db.recordDao()
        val partners = dao.partnerLinkNames(recordId).mapNotNull { link ->
            link.name?.takeIf { it.isNotBlank() }?.let { name ->
                partnerDisplayName(name, link.deleted)
            }
        }
        val dictionary = dao.dictionaryLinkNames(recordId)
        fun names(kind: DictionaryKind): List<String> =
            dictionary.filter { it.kind == kind.key }.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        return RecordHistoryLinks(
            partners = partners,
            types = names(DictionaryKind.SEX_TYPE),
            locations = names(DictionaryKind.LOCATION),
            positions = names(DictionaryKind.POSITION),
            toys = names(DictionaryKind.TOY),
        )
    }

}

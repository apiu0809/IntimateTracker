package com.mysecret.intimatetracker.data.db

import androidx.room.Dao
import androidx.room.Query

/** 统计用：一条记录关联到一个字典项的原始行（kind + record + 规范 label）。 */
data class DictionaryRefRow(
    val kind: String,
    val recordId: String,
    val label: String,
)

/** 统计用：一条记录关联到一个伴侣的原始行（record + partner + 规范 label）。 */
data class PartnerRefRow(
    val recordId: String,
    val partnerId: String,
    val label: String,
)

/**
 * 统计只做三件事：按时间范围一次加载记录、字典关联、伴侣关联。
 *
 * 不再为每种统计范围写一条重复的聚合 SQL：所有「和谁」筛选、分母、去重、合并与排行
 * 都在 Kotlin 的 [com.mysecret.intimatetracker.data.repo.StatsReport] 里用同一份数据算。
 * 查询只按「记录未删除 + 时间范围」过滤，不加 who / 一个人 / is_solo 条件；
 * 一个人 = 没有伴侣关联，由 StatsReport 从伴侣关联推导。
 *
 * ORDER BY 保证输入顺序确定（时间 → 记录 id → 关联 id）：同名合并取第一条 label 作展示名。
 */
@Dao
interface StatsDao {

    @Query(
        """
        SELECT * FROM record
        WHERE deleted_at IS NULL AND timestamp BETWEEN :from AND :to
        ORDER BY timestamp, id
        """,
    )
    suspend fun recordsBetween(from: Long, to: Long): List<RecordEntity>

    @Query(
        """
        SELECT x.kind AS kind, x.record_id AS recordId, x.label AS label
        FROM record_dictionary_ref x
        JOIN record r ON r.id = x.record_id
        WHERE r.deleted_at IS NULL AND r.timestamp BETWEEN :from AND :to
        ORDER BY r.timestamp, x.record_id, x.kind, x.item_id
        """,
    )
    suspend fun dictionaryRefsBetween(from: Long, to: Long): List<DictionaryRefRow>

    @Query(
        """
        SELECT x.record_id AS recordId, x.partner_id AS partnerId, x.label AS label
        FROM record_partner_cross_ref x
        JOIN record r ON r.id = x.record_id
        WHERE r.deleted_at IS NULL AND r.timestamp BETWEEN :from AND :to
        ORDER BY r.timestamp, x.record_id, x.partner_id
        """,
    )
    suspend fun partnerRefsBetween(from: Long, to: Long): List<PartnerRefRow>
}

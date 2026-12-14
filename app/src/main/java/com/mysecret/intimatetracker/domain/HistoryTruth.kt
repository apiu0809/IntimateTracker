package com.mysecret.intimatetracker.domain

import com.mysecret.intimatetracker.domain.model.DictionaryKind

/**
 * 历史真相的展示规则：字典项只显示名字；伴侣保留「已删除 / 已归档」标记。
 *
 * 关联行的 `label` 就是历史展示名（写入 / 改名时由 HistoryTruth module 维护），
 * 这里只负责把 label 按父行状态渲染成展示名，不再回查父行当前名。
 */
const val DELETED_SUFFIX = "（已删除）"
const val ARCHIVED_SUFFIX = "（已归档）"

fun partnerDisplayName(label: String, deleted: Boolean): String =
    if (deleted) label + DELETED_SUFFIX else label

fun partnerFilterLabel(name: String, deleted: Boolean, archived: Boolean): String = when {
    deleted -> partnerDisplayName(name, deleted = true)
    archived -> name + ARCHIVED_SUFFIX
    else -> name
}

/** DAO 聚合出的 `|` 分隔 label 与 deleted 位 → 记录行 / 日历里的伴侣展示名。 */
fun partnerNamesFromCsv(labelsCsv: String?, deletedCsv: String?): List<String> {
    val labels = labelsCsv?.split('|')?.filter { it.isNotEmpty() } ?: emptyList()
    if (labels.isEmpty()) return emptyList()
    val deletedBits = deletedCsv?.split('|') ?: emptyList()
    return labels.mapIndexed { index, label ->
        partnerDisplayName(label, deletedBits.getOrNull(index) == "1")
    }
}

/** 记录表单提交的关联选择；只传 id，不传展示名。 */
data class RecordLinkSelection(
    val partnerIds: List<String> = emptyList(),
    val sexTypeIds: List<String> = emptyList(),
    val positionIds: List<String> = emptyList(),
    val toyIds: List<String> = emptyList(),
    val locationIds: List<String> = emptyList(),
) {
    fun idsFor(kind: DictionaryKind): List<String> = when (kind) {
        DictionaryKind.SEX_TYPE -> sexTypeIds
        DictionaryKind.POSITION -> positionIds
        DictionaryKind.TOY -> toyIds
        DictionaryKind.LOCATION -> locationIds
    }
}

/** 一条已确定展示名的关联。 */
data class ResolvedLink(val id: String, val label: String)

/** 写入前解析出的全部规范关联。 */
data class ResolvedLinks(
    val partners: List<ResolvedLink>,
    val dictionary: Map<DictionaryKind, List<ResolvedLink>>,
) {
    fun of(kind: DictionaryKind): List<ResolvedLink> = dictionary[kind].orEmpty()
}

/** 详情页 / 编辑表单读取到的已解析历史展示值。 */
data class RecordHistoryLinks(
    val partners: List<String>,
    val types: List<String>,
    val locations: List<String>,
    val positions: List<String>,
    val toys: List<String>,
)

/**
 * 写入时的规范 label 选择规则：
 * - 父行在当前（含软删）→ 用父行当前名；
 * - 父行已彻底删除 / 不存在 → 沿用这条记录原来的 label（幽灵项）；
 * - 两者都没有 → 丢弃这个悬空 id。
 */
fun resolveLinkLabels(
    selectedIds: List<String>,
    currentNames: Map<String, String?>,
    previousLabels: Map<String, String>,
): List<ResolvedLink> = selectedIds.distinct().mapNotNull { id ->
    val label = currentNames[id]?.takeIf { it.isNotBlank() }
        ?: previousLabels[id]?.takeIf { it.isNotBlank() }
    label?.let { ResolvedLink(id, it) }
}

package com.mysecret.intimatetracker.domain

/**
 * 色板容量，也是「和谁」筛选的上限：5 色 ⇒ 最多同时选 5 项。
 *
 * 「一个人」也占一个槽位。日历的环色、筛选 chip 的色条都按这里的槽位取色；
 * 色板本身留在 UI 层（[com.mysecret.intimatetracker.ui.theme.PartnerColors]）。
 */
const val WHO_SELECTION_LIMIT = 5

/**
 * 日历 / 历史 / 统计共用的「和谁」多选模型。
 *
 * - 选项 = 一个人 + 所有可筛选伴侣（含已删 / 已归档）；彻底删除的伴侣由调用方用
 *   [retainAvailable] 从已选中剔除；
 * - 无选择 = 全部；多选 = OR；「一个人」可与伴侣同选；
 * - 每个已选项占一个色板槽位（0..4），按勾选顺序分配：取消只释放自己那一格，
 *   其它已选项的槽位与颜色不变，重新勾选拿当前最小空闲槽；
 * - 是否命中只由「记录有没有伴侣关联」与已选集合决定，与类型名无关（见 [matchesWho]）。
 */
data class WhoSelection(
    /** 伴侣 id → 色板槽位（0..4）。 */
    val partnerSlots: Map<String, Int> = emptyMap(),
    /** 「一个人」占的槽位；null 表示未选。 */
    val soloSlot: Int? = null,
) {
    /** 已选伴侣（筛选口径用，顺序不参与判断）。 */
    val partnerIds: Set<String> get() = partnerSlots.keys
    val onlySolo: Boolean get() = soloSlot != null
    val activeCount: Int get() = partnerSlots.size + (if (onlySolo) 1 else 0)
    val isActive: Boolean get() = activeCount > 0

    /** 色板用满，未选中的选项要置灰。 */
    val isFull: Boolean get() = activeCount >= WHO_SELECTION_LIMIT

    /** 这条记录的伴侣关联 id 是否命中当前选择；无选择命中全部记录。 */
    fun matches(recordPartnerIds: List<String>): Boolean =
        matchesWho(partnerIds, onlySolo, recordPartnerIds)

    /** 勾选 / 取消一个伴侣：拿当前最小空闲槽；取消只释放自己这一格。 */
    fun togglePartner(partnerId: String): WhoSelection = when {
        partnerId in partnerSlots -> copy(partnerSlots = partnerSlots - partnerId)
        isFull -> this
        else -> copy(partnerSlots = partnerSlots + (partnerId to nextFreeSlot()))
    }

    /** 勾选 / 取消「一个人」：同样占一个槽位。 */
    fun toggleSolo(): WhoSelection = when {
        soloSlot != null -> copy(soloSlot = null)
        isFull -> this
        else -> copy(soloSlot = nextFreeSlot())
    }

    /**
     * 剔除已不在可筛选列表里的伴侣（被彻底删除）；软删 / 已归档仍由选项来源保留。
     * 其它已选项的槽位不变，「一个人」不受影响。
     */
    fun retainAvailable(availablePartnerIds: Set<String>): WhoSelection {
        val kept = partnerSlots.filterKeys { it in availablePartnerIds }
        return if (kept.size == partnerSlots.size) this else copy(partnerSlots = kept)
    }

    /** 最小的空闲槽位；[isFull] 为 true 时调用方不会走到这里。 */
    private fun nextFreeSlot(): Int {
        val used = partnerSlots.values + listOfNotNull(soloSlot)
        return (0 until WHO_SELECTION_LIMIT).first { it !in used }
    }
}

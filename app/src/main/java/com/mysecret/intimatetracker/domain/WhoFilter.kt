package com.mysecret.intimatetracker.domain

/**
 * 「和谁」筛选的唯一口径。
 *
 * 一个人 = 没有任何伴侣关联，与字典里那条叫「自慰」的类型无关：
 * 没选伴侣就是一个人，一个人就是自慰，哪怕类型里什么都没选。
 * 类型名可以被改名、也可以被删除，所以不能拿来当筛选条件。
 *
 * 组间 OR：选中「一个人」或任一伴侣，命中任意一项都算。日历 / 历史 / 统计都经
 * [WhoSelection.matches] 走这一个函数，避免各页各写一套、行为又慢慢分叉。
 *
 * @param partnerIds 筛选面板里选中的伴侣 id
 * @param onlySolo 是否选中「一个人」
 * @param recordPartnerIds 这条记录关联的伴侣 id（已彻底删除的伴侣也算，关联行会保留）
 */
fun matchesWho(
    partnerIds: Set<String>,
    onlySolo: Boolean,
    recordPartnerIds: List<String>,
): Boolean {
    if (partnerIds.isEmpty() && !onlySolo) return true
    if (onlySolo && recordPartnerIds.isEmpty()) return true
    return partnerIds.isNotEmpty() && recordPartnerIds.any { it in partnerIds }
}

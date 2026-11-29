package com.mysecret.intimatetracker.ui.calendar

import androidx.compose.ui.graphics.Color
import com.mysecret.intimatetracker.ui.theme.PartnerColors

/**
 * 命中日期的环色：取「命中项里最早被选中的那个」的槽位颜色。
 *
 * 颜色按勾选顺序分配，所以环色也按槽位（= 勾选顺序）取，而不是伴侣在列表里的位置：
 * 先选的项不会因为后选谁而换色，筛选面板里的色块、选项左缘色条与月历环三处始终同色。
 * 同一天同时命中「一个人」和伴侣时，同样是先选的那个赢。
 */
fun CalendarFilter.ringColorFor(day: DayStyle, lightTheme: Boolean): Color? {
    if (!isActive) return null
    val hitSlots = buildList {
        if (day.solo) soloSlot?.let { add(it) }
        day.partnerIds.forEach { id -> partnerSlots[id]?.let { add(it) } }
    }
    val slot = hitSlots.minOrNull() ?: return null
    return PartnerColors.paletteFor(lightTheme)[slot]
}

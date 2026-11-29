package com.mysecret.intimatetracker.ui.calendar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.CalendarEntry
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.RhythmCalculator
import com.mysecret.intimatetracker.data.repo.SettingsRepository
import com.mysecret.intimatetracker.data.repo.RhythmStats
import com.mysecret.intimatetracker.domain.RecordIcons
import com.mysecret.intimatetracker.domain.RhythmSettings
import com.mysecret.intimatetracker.domain.matchesWho
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/**
 * 日历筛选：和谁（「一个人」+ 伴侣，可多选），组内 OR。
 *
 * 「一个人」只看有没有伴侣关联（[matchesWho]），不看类型名——没选伴侣就是一个人，
 * 一个人就是自慰，即使类型里什么都没选。
 *
 * 颜色按「勾选顺序」分配：勾选时占一个色板槽位，取消只释放自己那一格，
 * 其它已选条件的颜色永远不动（重新勾选拿当前空闲的槽，不会恢复旧颜色）。
 * 色板只有 5 色 ⇒ 最多同时选 5 项（「一个人」也占一格），选满后其余选项置灰。
 */
data class CalendarFilter(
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
    val isFull: Boolean get() = activeCount >= PartnerColors.palette.size

    fun matches(entry: CalendarEntry): Boolean =
        matchesWho(partnerIds, onlySolo, entry.partnerIdList)

    /** 勾选：拿当前最小空闲槽位；取消：只释放自己这一格。 */
    fun togglePartner(partnerId: String): CalendarFilter = when {
        partnerId in partnerSlots -> copy(partnerSlots = partnerSlots - partnerId)
        isFull -> this
        else -> copy(partnerSlots = partnerSlots + (partnerId to nextFreeSlot()))
    }

    fun toggleSolo(): CalendarFilter = when {
        soloSlot != null -> copy(soloSlot = null)
        isFull -> this
        else -> copy(soloSlot = nextFreeSlot())
    }

    /** 最小的空闲槽位；[isFull] 为 true 时调用方不会走到这里。 */
    private fun nextFreeSlot(): Int {
        val used = partnerSlots.values + listOfNotNull(soloSlot)
        return (0 until PartnerColors.palette.size).first { it !in used }
    }
}

data class DayStyle(
    val icons: List<String>,
    /** 当天有命中的「一个人」记录。 */
    val solo: Boolean,
    /** 当天命中的伴侣 id（去重），用于按槽位（= 勾选顺序）取环色。 */
    val partnerIds: List<String>,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val records: RecordRepository,
    private val settingsRepo: SettingsRepository,
    partnerRepository: PartnerRepository,
) : ViewModel() {

    private val zone: ZoneId = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now()

    var month by mutableStateOf(YearMonth.from(today))
        private set

    var selectedDate by mutableStateOf(today)
        private set

    var rhythm by mutableStateOf<RhythmStats?>(null)
        private set

    var rhythmSettings by mutableStateOf(RhythmSettings())
        private set

    var filter by mutableStateOf(CalendarFilter())
        private set

    val partners: StateFlow<List<PartnerEntity>> = partnerRepository.observeFilterable()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val monthFlow = MutableStateFlow(YearMonth.from(today))
    private val dayFlow = MutableStateFlow(today)
    private val filterFlow = MutableStateFlow(CalendarFilter())
    private val rhythmSettingsFlow = MutableStateFlow(RhythmSettings())

    val dayStyles: StateFlow<Map<LocalDate, DayStyle>> = combine(
        monthFlow.flatMapLatest { ym -> records.observeCalendar(startOfMonth(ym), endOfMonth(ym)) },
        filterFlow,
    ) { entries, activeFilter ->
        entries
            .filter { activeFilter.matches(it) }
            .sortedBy { it.timestamp }
            .groupBy { toDate(it.timestamp) }
            .mapValues { (_, list) ->
                DayStyle(
                    icons = RecordIcons.forDay(list.map { it.icons }),
                    solo = list.any { it.partnerIdList.isEmpty() },
                    partnerIds = list.flatMap { it.partnerIdList }.distinct(),
                )
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 选中日的记录列表跟随筛选：开启筛选时只显示命中的记录。 */
    val dayRecords: StateFlow<List<RecordListRow>> = combine(
        dayFlow.flatMapLatest { date ->
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            records.observeBetween(start, start + DAY_MILLIS - 1)
        },
        filterFlow,
    ) { rows, activeFilter ->
        if (!activeFilter.isActive) {
            rows
        } else {
            rows.filter {
                matchesWho(activeFilter.partnerIds, activeFilter.onlySolo, it.partnerIdList)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // 彻底删除（物理删行）的伴侣从筛选里剔除；软删 / 归档保留，否则他们名下的记录筛不到
        viewModelScope.launch {
            partners.collect { list ->
                val availableIds = list.mapTo(HashSet()) { it.id }
                val keptSlots = filter.partnerSlots.filterKeys { it in availableIds }
                if (keptSlots.size != filter.partnerSlots.size) {
                    applyFilter(filter.copy(partnerSlots = keptSlots))
                }
            }
        }
        viewModelScope.launch {
            rhythmSettings = settingsRepo.rhythmSettings()
            rhythmSettingsFlow.value = rhythmSettings
        }
        // 记录或设置变化时自动重算，避免返回日历还显示旧数字
        viewModelScope.launch {
            combine(
                records.observeCalendar(0L, Long.MAX_VALUE),
                rhythmSettingsFlow,
                filterFlow,
            ) { entries, settings, filter ->
                // 节奏卡跟随日历筛选：只统计被筛选的记录
                RhythmCalculator.compute(entries.filter { filter.matches(it) }, settings)
            }
                .collect { rhythm = it }
        }
    }

    /** 用户点击日历上的某一天：唯一会改变选中日期的入口。 */
    fun select(date: LocalDate) {
        selectedDate = date
        dayFlow.value = date
    }

    /**
     * 切换日历面板显示的月份。
     *
     * 仅更新视图月份（用于加载该月的日期角标），绝不修改 [selectedDate]：
     * 选中日期与记录列表只由用户点击日期驱动，滑动/跳转月份时保持不变。
     */
    fun selectMonth(target: YearMonth) {
        if (target == month) return
        month = target
        monthFlow.value = target
    }

    fun applyFilter(value: CalendarFilter) {
        filter = value
        filterFlow.value = value
    }

    fun clearFilter() = applyFilter(CalendarFilter())

    fun togglePartner(id: String) = applyFilter(filter.togglePartner(id))

    fun toggleOnlySolo() = applyFilter(filter.toggleSolo())

    fun saveRhythmSettings(next: RhythmSettings) {
        rhythmSettings = next
        rhythmSettingsFlow.value = next
        viewModelScope.launch {
            settingsRepo.saveRhythmSettings(next)
            rhythm = records.rhythm(next)
        }
    }

    fun isToday(date: LocalDate): Boolean = date == today

    private fun toDate(timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    private fun startOfMonth(ym: YearMonth): Long =
        ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun endOfMonth(ym: YearMonth): Long =
        ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1

    companion object {
        const val DAY_MILLIS = 86_400_000L
    }
}

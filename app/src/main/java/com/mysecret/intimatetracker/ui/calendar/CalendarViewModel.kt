package com.mysecret.intimatetracker.ui.calendar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.RhythmCalculator
import com.mysecret.intimatetracker.data.repo.SettingsRepository
import com.mysecret.intimatetracker.data.repo.RhythmStats
import com.mysecret.intimatetracker.domain.RecordIcons
import com.mysecret.intimatetracker.domain.RhythmSettings
import com.mysecret.intimatetracker.domain.WhoSelection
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

    /** 当前「和谁」选择；纯规则（槽位 / 5 项上限 / 裁剪 / 匹配）见 [WhoSelection]。 */
    var filter by mutableStateOf(WhoSelection())
        private set

    private val partnerList = MutableStateFlow<List<PartnerEntity>>(emptyList())
    val partners: StateFlow<List<PartnerEntity>> = partnerList

    private val monthFlow = MutableStateFlow(YearMonth.from(today))
    private val dayFlow = MutableStateFlow(today)
    private val filterFlow = MutableStateFlow(WhoSelection())
    private val rhythmSettingsFlow = MutableStateFlow(RhythmSettings())

    val dayStyles: StateFlow<Map<LocalDate, DayStyle>> = combine(
        monthFlow.flatMapLatest { ym -> records.observeCalendar(startOfMonth(ym), endOfMonth(ym)) },
        filterFlow,
    ) { entries, activeFilter ->
        entries
            .filter { activeFilter.matches(it.partnerIdList) }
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
        // 无选择时 matches 命中全部记录；有选择时只显示命中的记录
        rows.filter { activeFilter.matches(it.partnerIdList) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // 彻底删除（物理删行）的伴侣从筛选里剔除；软删 / 归档保留，否则他们名下的记录筛不到。
        // 直接收集 observeFilterable，不经过 StateFlow 的初始空列表，避免列表首帧出来前误清已选。
        viewModelScope.launch {
            partnerRepository.observeFilterable().collect { list ->
                partnerList.value = list
                val availableIds = list.mapTo(HashSet()) { it.id }
                val retained = filter.retainAvailable(availableIds)
                if (retained != filter) applyFilter(retained)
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
                RhythmCalculator.compute(entries.filter { filter.matches(it.partnerIdList) }, settings)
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

    fun applyFilter(value: WhoSelection) {
        filter = value
        filterFlow.value = value
    }

    fun clearFilter() = applyFilter(WhoSelection())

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

package com.mysecret.intimatetracker.ui.stats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.repo.StatsSnapshot
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.StatsPeriod
import com.mysecret.intimatetracker.domain.TimeWindow
import com.mysecret.intimatetracker.domain.WhoSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** 一次统计查询：期间（自订起止为本地日期） + 共用的「和谁」多选；无选择 = 全部，多选 = OR。 */
data class StatsQuery(
    val period: StatsPeriod,
    val who: WhoSelection = WhoSelection(),
    val customStart: LocalDate? = null,
    val customEnd: LocalDate? = null,
)

/** 当前区间 + 用于对比的上一个区间。 */
data class StatsData(
    val current: StatsSnapshot = StatsSnapshot(),
    val previous: StatsSnapshot? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatisticsViewModel @Inject constructor(
    private val stats: StatsRepository,
    partnerRepository: PartnerRepository,
    private val time: LocalTime = LocalTime.system(),
) : ViewModel() {

    var period by mutableStateOf(StatsPeriod.ALL)
        private set

    /** 当前「和谁」选择；空 = 全部。纯规则见 [WhoSelection]。 */
    var who by mutableStateOf(WhoSelection())
        private set

    private val query = MutableStateFlow(StatsQuery(StatsPeriod.ALL, WhoSelection()))

    private val partnerList = MutableStateFlow<List<PartnerEntity>>(emptyList())
    val partners: StateFlow<List<PartnerEntity>> = partnerList

    init {
        // 选项与日历 / 历史一致：含已删除 / 已归档；彻底删除（物理删行）的伴侣从「和谁」里剔除，
        // 否则会留下一个列表里看不见的筛选条件。直接收集 observeFilterable，不经过 StateFlow
        // 的初始空列表，避免列表首帧出来前误清已选。
        viewModelScope.launch {
            partnerRepository.observeFilterable().collect { list ->
                partnerList.value = list
                val availableIds = list.mapTo(HashSet()) { it.id }
                val retained = who.retainAvailable(availableIds)
                if (retained != who) applyWho(retained)
            }
        }
    }

    val data: StateFlow<StatsData> = query
        .flatMapLatest { q ->
            flow {
                // 期间 / 上一区间统一由本地时间 module 计算；时钟经注入的 LocalTime seam 进入。
                val window = time.statsWindow(q.period, q.customStart, q.customEnd)
                val current = load(q, window.current)
                val previous = window.previous?.let { load(q, it) }
                emit(StatsData(current, previous))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsData())

    fun selectPeriod(value: StatsPeriod) {
        period = value
        query.value = query.value.copy(period = value)
    }

    fun applyWho(value: WhoSelection) {
        who = value
        query.value = query.value.copy(who = value)
    }

    fun togglePartner(id: String) = applyWho(who.togglePartner(id))

    fun toggleOnlySolo() = applyWho(who.toggleSolo())

    /** 只清「和谁」，期间与自订起止保持不变。 */
    fun clearWho() = applyWho(WhoSelection())

    fun setCustomRange(start: LocalDate, end: LocalDate) {
        period = StatsPeriod.CUSTOM
        query.value = query.value.copy(
            period = StatsPeriod.CUSTOM,
            customStart = start,
            customEnd = end,
        )
    }

    private suspend fun load(q: StatsQuery, window: TimeWindow): StatsSnapshot {
        return stats.load(window.from, window.to, q.who, time)
    }
}

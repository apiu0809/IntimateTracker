package com.mysecret.intimatetracker.ui.history

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.domain.AlbumZoomLevel
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.WhoSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class HistoryDay(
    val date: LocalDate,
    val rows: List<RecordListRow>,
)

data class HistoryMonth(
    val month: YearMonth,
    val days: List<HistoryDay>,
)

/** 历史筛选：日期范围 + 和谁（共用 [WhoSelection] 多选模型，组内 OR）。 */
data class HistoryFilter(
    val who: WhoSelection = WhoSelection(),
    val start: LocalDate? = null,
    val end: LocalDate? = null,
) {
    val activeCount: Int
        get() = (if (start != null || end != null) 1 else 0) + who.activeCount

    val isActive: Boolean get() = activeCount > 0

    fun matches(row: RecordListRow, date: LocalDate): Boolean {
        if (start != null && date.isBefore(start)) return false
        if (end != null && date.isAfter(end)) return false
        // 与日历 / 统计同一口径：一个人 = 没有伴侣关联，组内 OR
        return who.matches(row.partnerIdList)
    }

    /** 选开始日：晚于结束日时自动清掉结束日，保证区间始终有效。 */
    fun withStart(date: LocalDate?): HistoryFilter =
        if (date != null && end != null && date.isAfter(end)) copy(start = date, end = null)
        else copy(start = date)

    /** 选结束日：早于开始日时自动清掉开始日，与 [withStart] 对称。 */
    fun withEnd(date: LocalDate?): HistoryFilter =
        if (date != null && start != null && date.isBefore(start)) copy(end = date, start = null)
        else copy(end = date)
}

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: RecordRepository,
    private val photoRepository: PhotoRepository,
    partnerRepository: PartnerRepository,
    private val time: LocalTime = LocalTime.system(),
) : ViewModel() {

    var filter by mutableStateOf(HistoryFilter())
        private set

    /**
     * 相册四档缩放：默认日视图 4 列。
     *
     * 放在 ViewModel 里 = 「本次运行内保持」：切到别的 tab / 进详情再回来还是这一档；
     * App 被杀或重启后 ViewModel 重建，回到默认档。
     */
    var albumZoomLevel by mutableStateOf(AlbumZoomLevel.DEFAULT)
        private set

    fun updateAlbumZoomLevel(level: AlbumZoomLevel) {
        albumZoomLevel = level
    }

    private val filterFlow = MutableStateFlow(HistoryFilter())

    private val partnerList = MutableStateFlow<List<PartnerEntity>>(emptyList())
    val partners: StateFlow<List<PartnerEntity>> = partnerList

    val months = combine(
        repository.observeBetween(0L, Long.MAX_VALUE),
        filterFlow,
    ) { rows, active ->
        rows
            .filter { active.matches(it, time.localDate(it.record.timestamp)) }
            .groupBy { time.localDate(it.record.timestamp) }
            .toSortedMap(compareByDescending { it })
            .map { (date, dayRows) ->
                HistoryDay(date, dayRows.sortedByDescending { it.record.timestamp })
            }
            .groupBy { YearMonth.from(it.date) }
            .toSortedMap(compareByDescending { it })
            .map { (month, days) -> HistoryMonth(month, days) }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // 彻底删除的伴侣从筛选里剔除；软删 / 归档保留，否则他们名下的记录筛不到。
        // 直接收集 observeFilterable，不经过 StateFlow 的初始空列表，避免列表首帧出来前误清已选。
        viewModelScope.launch {
            partnerRepository.observeFilterable().collect { list ->
                partnerList.value = list
                val availableIds = list.mapTo(HashSet()) { it.id }
                val retained = filter.who.retainAvailable(availableIds)
                if (retained != filter.who) applyFilter(filter.copy(who = retained))
            }
        }
    }

    val photos = combine(
        photoRepository.observeAlbum(),
        months,
    ) { album, filteredMonths ->
        // 相册与活动列表共用同一份筛选结果：日期 + 一个人/伴侣。
        val visibleRecordIds = filteredMonths
            .asSequence()
            .flatMap { it.days.asSequence() }
            .flatMap { it.rows.asSequence() }
            .mapTo(HashSet()) { it.record.id }
        album.filter { it.photo.recordId in visibleRecordIds }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun applyFilter(next: HistoryFilter) {
        filter = next
        filterFlow.value = next
    }

    fun clearFilter() = applyFilter(HistoryFilter())

    fun togglePartner(id: String) {
        applyFilter(filter.copy(who = filter.who.togglePartner(id)))
    }

    fun toggleOnlySolo() = applyFilter(filter.copy(who = filter.who.toggleSolo()))

    fun setStart(date: LocalDate?) = applyFilter(filter.withStart(date))

    fun setEnd(date: LocalDate?) = applyFilter(filter.withEnd(date))
}

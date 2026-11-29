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
import com.mysecret.intimatetracker.domain.matchesWho
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

data class HistoryDay(
    val date: LocalDate,
    val rows: List<RecordListRow>,
)

data class HistoryMonth(
    val month: YearMonth,
    val days: List<HistoryDay>,
)

/** 历史筛选：日期范围 + 和谁（一个人 + 伴侣，组内 OR）。 */
data class HistoryFilter(
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val partnerIds: Set<String> = emptySet(),
    val onlySolo: Boolean = false,
) {
    val activeCount: Int
        get() = (if (start != null || end != null) 1 else 0) +
            partnerIds.size +
            (if (onlySolo) 1 else 0)

    val isActive: Boolean get() = activeCount > 0

    fun matches(row: RecordListRow, date: LocalDate): Boolean {
        if (start != null && date.isBefore(start)) return false
        if (end != null && date.isAfter(end)) return false
        // 与日历同一口径：一个人 = 没有伴侣关联，组内 OR
        return matchesWho(partnerIds, onlySolo, row.partnerIdList)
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
) : ViewModel() {

    private val zone: ZoneId = ZoneId.systemDefault()

    var filter by mutableStateOf(HistoryFilter())
        private set

    private val filterFlow = MutableStateFlow(HistoryFilter())

    val partners = partnerRepository.observeFilterable()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val months = combine(
        repository.observeBetween(0L, Long.MAX_VALUE),
        filterFlow,
    ) { rows, active ->
        rows
            .filter { active.matches(it, toDate(it.record.timestamp)) }
            .groupBy { toDate(it.record.timestamp) }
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
        // 彻底删除的伴侣从筛选里剔除；软删 / 归档保留，否则他们名下的记录筛不到
        viewModelScope.launch {
            partners.collect { list ->
                val availableIds = list.mapTo(HashSet()) { it.id }
                val kept = filter.partnerIds.filterTo(LinkedHashSet()) { it in availableIds }
                if (kept.size != filter.partnerIds.size) applyFilter(filter.copy(partnerIds = kept))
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
        val next = if (id in filter.partnerIds) filter.partnerIds - id else filter.partnerIds + id
        applyFilter(filter.copy(partnerIds = next))
    }

    fun toggleOnlySolo() = applyFilter(filter.copy(onlySolo = !filter.onlySolo))

    fun setStart(date: LocalDate?) = applyFilter(filter.withStart(date))

    fun setEnd(date: LocalDate?) = applyFilter(filter.withEnd(date))

    private fun toDate(timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
}

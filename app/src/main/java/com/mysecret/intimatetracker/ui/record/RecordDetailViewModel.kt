package com.mysecret.intimatetracker.ui.record

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.history.HistoryTruth
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.repo.RecordRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RecordDetail(
    val record: RecordEntity,
    val types: List<String>,
    val partners: List<String>,
    val locations: List<String>,
    val positions: List<String>,
    val toys: List<String>,
    val photos: List<PhotoEntity>,
)

@HiltViewModel
class RecordDetailViewModel @Inject constructor(
    @ApplicationContext private val context: android.content.Context,
    private val records: RecordRepository,
    private val photos: PhotoRepository,
    private val history: HistoryTruth,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val recordId: String = savedStateHandle.get<String>("recordId").orEmpty()

    var detail by mutableStateOf<RecordDetail?>(null)
        private set

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            val record = records.find(recordId) ?: return@launch
            // 详情走历史真相 module：字典项只显示 label；伴侣按父行状态补「（已删除）」。
            val links = history.linksFor(recordId)
            detail = RecordDetail(
                record = record,
                types = links.types,
                partners = links.partners,
                locations = links.locations,
                positions = links.positions,
                toys = links.toys,
                photos = photos.photosFor(recordId),
            )
        }
    }

    /** 删除单张照片：软删数据库行 + 删除本地文件 + 触发备份，然后刷新详情。 */
    fun deletePhoto(photo: PhotoEntity) {
        viewModelScope.launch {
            photos.delete(photo)
            load()
        }
    }

    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            records.delete(recordId, context.filesDir)
            onDone()
        }
    }
}

package com.mysecret.intimatetracker.ui.record

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.domain.withDeletedMarker
import com.mysecret.intimatetracker.domain.model.DictionaryKind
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
    private val db: AppDatabase,
    @ApplicationContext private val context: android.content.Context,
    private val records: RecordRepository,
    private val photos: PhotoRepository,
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
            val record = db.recordDao().find(recordId) ?: return@launch
            // 详情按「历史真相」：字典项父行还在就用当前名字，父行被彻底删除就用关联快照，
            // 但都不加「（已删除）」后缀；伴侣仍按父行不可用标「（已删除）」。
            val dao = db.recordDao()
            val dictionaryNames = dao.dictionaryLinkNames(recordId)
            fun names(kind: DictionaryKind): List<String> =
                dictionaryNames.filter { it.kind == kind.key }.mapNotNull { it.name }
            detail = RecordDetail(
                record = record,
                types = names(DictionaryKind.SEX_TYPE),
                partners = dao.partnerLinkNames(recordId).mapNotNull { it.name?.withDeletedMarker(it.deleted) },
                locations = names(DictionaryKind.LOCATION),
                positions = names(DictionaryKind.POSITION),
                toys = names(DictionaryKind.TOY),
                photos = db.photoDao().byRecord(recordId),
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

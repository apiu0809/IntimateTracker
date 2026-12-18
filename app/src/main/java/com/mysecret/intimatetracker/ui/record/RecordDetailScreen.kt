package com.mysecret.intimatetracker.ui.record

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.domain.FormField
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import com.mysecret.intimatetracker.ui.component.EmptyState
import com.mysecret.intimatetracker.ui.component.PhotoViewerRequest
import com.mysecret.intimatetracker.ui.component.ScreenScaffold
import com.mysecret.intimatetracker.ui.component.ViewerPhoto
import com.mysecret.intimatetracker.ui.component.formatRecordClock
import com.mysecret.intimatetracker.ui.component.pressScale
import com.mysecret.intimatetracker.ui.component.rememberAnimationsEnabled
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val titleFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

@Composable
fun RecordDetailScreen(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenViewer: (PhotoViewerRequest) -> Unit,
    viewModel: RecordDetailViewModel = hiltViewModel(),
) {
    val detail = viewModel.detail

    // 从编辑页返回时详情页会重新 RESUMED，此时重新读取，避免显示编辑前的旧内容
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.load()
    }

    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeletePhoto by remember { mutableStateOf<com.mysecret.intimatetracker.data.db.PhotoEntity?>(null) }
    val photoBounds = remember { mutableStateMapOf<String, Rect>() }
    val photoRowState = rememberLazyListState()
    var viewerFocusPhotoId by remember { mutableStateOf<String?>(null) }
    val density = LocalDensity.current
    val photoCornerPx = with(density) { 26.dp.toPx() }
    // 本地时间 module：标题日期与副标题时刻都按同一个注入时区 / 时钟换算。
    val time = remember { LocalTime.system() }

    // 查看器翻页落定后，把当前照片的缩略图滚到可见（最多 3 张，通常不需要滚）。
    LaunchedEffect(viewerFocusPhotoId) {
        val id = viewerFocusPhotoId ?: return@LaunchedEffect
        val index = detail?.photos?.indexOfFirst { it.id == id } ?: return@LaunchedEffect
        if (index < 0) return@LaunchedEffect
        val visible = photoRowState.layoutInfo.visibleItemsInfo.any { it.key == id }
        if (!visible) photoRowState.scrollToItem(index)
    }

    ScreenScaffold(
        title = detail?.record?.let {
            titleFormatter.format(time.localDate(it.timestamp))
        } ?: "",
        // 与记录行同一口径：日期在标题、具体时刻在副标题。
        subtitle = detail?.record?.let { formatRecordClock(it.timestamp, time) },
        onBack = onBack,
        actions = {
            detail?.record?.let { record ->
                IconButton(onClick = { onEdit(record.id) }) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = stringResource(R.string.record_detail_edit),
                    )
                }
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.record_detail_delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        },
    ) { modifier ->
        val current = detail
        if (current == null) {
            EmptyState(text = stringResource(R.string.history_empty), modifier = modifier)
        } else {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 顺序跟随字段目录（RecordEditor.kt 的 FormField）：图标不是详情内容，跳过。
                val record = current.record
                FormField.entries.forEach { field ->
                    when (field) {
                        FormField.ICON -> Unit
                        FormField.PHOTO -> if (current.photos.isNotEmpty()) item(key = field.key) {
                            EntranceCard {
                                PhotoCard(
                                    field = field,
                                    photos = current.photos,
                                    rowState = photoRowState,
                                    boundsById = photoBounds,
                                    onDelete = { photo -> confirmDeletePhoto = photo },
                                    onClick = { index ->
                                        val record = current.record
                                        val snapshot = current.photos.map {
                                            ViewerPhoto(
                                                id = it.id,
                                                relPath = it.relPath,
                                                recordId = it.recordId,
                                                // 底部日期统一用记录日期（与相册入口、分组口径一致）。
                                                timestamp = record.timestamp,
                                                width = it.width,
                                                height = it.height,
                                            )
                                        }
                                        if (index in snapshot.indices) {
                                            viewerFocusPhotoId = snapshot[index].id
                                            onOpenViewer(
                                                PhotoViewerRequest(
                                                    photos = snapshot,
                                                    startIndex = index,
                                                    showRecordButton = false,
                                                    sourceCornerPx = photoCornerPx,
                                                    sourceBounds = { id -> photoBounds[id] },
                                                    onPageSettled = { settled ->
                                                        snapshot.getOrNull(settled)?.let { viewerFocusPhotoId = it.id }
                                                    },
                                                    onDismissed = { viewerFocusPhotoId = null },
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        FormField.PARTNER -> current.partners.takeIf { it.isNotEmpty() }?.let { values ->
                            item(key = field.key) {
                                EntranceCard { ChipCard(field, values) }
                            }
                        }
                        FormField.INITIATOR -> record.initiator?.let { initiator ->
                            item(key = field.key) {
                                EntranceCard {
                                    ValueCard(
                                        field = field,
                                        value = when (initiator) {
                                            Initiator.ME -> stringResource(R.string.initiator_me)
                                            Initiator.PARTNER -> stringResource(R.string.initiator_partner)
                                            Initiator.BOTH -> stringResource(R.string.initiator_both)
                                            Initiator.NATURAL -> stringResource(R.string.initiator_natural)
                                        },
                                    )
                                }
                            }
                        }
                        FormField.DURATION -> record.durationMinutes?.let { minutes ->
                            item(key = field.key) {
                                EntranceCard { ValueCard(field, "$minutes 分钟") }
                            }
                        }
                        FormField.SATISFACTION -> record.satisfaction?.let { stars ->
                            item(key = field.key) {
                                EntranceCard { StarsCard(field, stars) }
                            }
                        }
                        FormField.SEX_TYPE -> current.types.takeIf { it.isNotEmpty() }?.let { values ->
                            item(key = field.key) {
                                EntranceCard { ChipCard(field, values) }
                            }
                        }
                        FormField.TOY -> current.toys.takeIf { it.isNotEmpty() }?.let { values ->
                            item(key = field.key) {
                                EntranceCard { ChipCard(field, values) }
                            }
                        }
                        FormField.LOCATION -> current.locations.takeIf { it.isNotEmpty() }?.let { values ->
                            item(key = field.key) {
                                EntranceCard { ChipCard(field, values) }
                            }
                        }
                        FormField.POSITION -> current.positions.takeIf { it.isNotEmpty() }?.let { values ->
                            item(key = field.key) {
                                EntranceCard { ChipCard(field, values) }
                            }
                        }
                        FormField.PROTECTION -> record.protectionUsed?.let { protection ->
                            item(key = field.key) {
                                EntranceCard {
                                    ValueCard(
                                        field = field,
                                        value = when (protection) {
                                            Protection.YES -> stringResource(R.string.protection_yes)
                                            Protection.NO -> stringResource(R.string.protection_no)
                                            Protection.UNKNOWN -> stringResource(R.string.protection_unknown)
                                        },
                                    )
                                }
                            }
                        }
                        FormField.MY_ORGASM -> if (record.myOrgasmCount > 0) item(key = field.key) {
                            EntranceCard { ValueCard(field, record.myOrgasmCount.toString()) }
                        }
                        FormField.PARTNER_ORGASM -> if (record.partnerOrgasmCount > 0) item(key = field.key) {
                            EntranceCard { ValueCard(field, record.partnerOrgasmCount.toString()) }
                        }
                        FormField.NOTES -> record.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                            item(key = field.key) {
                                EntranceCard { ValueCard(field, notes) }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDeletePhoto?.let { photo ->
        AlertDialog(
            onDismissRequest = { confirmDeletePhoto = null },
            title = { Text(stringResource(R.string.record_detail_delete)) },
            text = { Text("确定删除这张照片？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePhoto(photo)
                    confirmDeletePhoto = null
                }) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeletePhoto = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.record_detail_delete)) },
            text = { Text(stringResource(R.string.record_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete(onBack)
                }) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/**
 * 卡片入场：淡入 + 轻微上移。时长与曲线全部取自主题的 motionScheme，
 * 系统关掉动画时直接到位（避免变成「闪一下」）。
 */
@Composable
private fun EntranceCard(content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val animations = rememberAnimationsEnabled()
    val alpha = remember { Animatable(if (animations) 0f else 1f) }
    val shift = remember { Animatable(if (animations) 24f else 0f) }
    LaunchedEffect(Unit) {
        if (!animations) return@LaunchedEffect
        launch { alpha.animateTo(1f, motion.defaultEffectsSpec()) }
        shift.animateTo(0f, motion.defaultSpatialSpec())
    }
    Box(
        modifier = Modifier.graphicsLayer {
            this.alpha = alpha.value
            translationY = shift.value
        },
    ) {
        content()
    }
}

/** 详情页统一卡片外壳：expressive 大圆角 + surfaceContainer 容器 + 强调标题；标签与图标来自字段目录。 */
@Composable
private fun DetailCard(field: FormField, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = field.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    text = field.title(),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ValueCard(field: FormField, value: String) {
    DetailCard(field) {
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ChipCard(field: FormField, values: List<String>) {
    DetailCard(field) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.take(3).forEach { value ->
                AssistChip(onClick = {}, label = { Text(value) })
            }
        }
    }
}

@Composable
private fun StarsCard(field: FormField, stars: Int) {
    DetailCard(field) {
        Row {
            repeat(5) { index ->
                Icon(
                    imageVector = if (index < stars) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = null,
                    tint = if (index < stars) {
                        PartnerColors.starColor()
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun PhotoCard(
    field: FormField,
    photos: List<com.mysecret.intimatetracker.data.db.PhotoEntity>,
    rowState: androidx.compose.foundation.lazy.LazyListState,
    boundsById: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Rect>,
    onDelete: (com.mysecret.intimatetracker.data.db.PhotoEntity) -> Unit,
    onClick: (Int) -> Unit,
) {
    val context = LocalContext.current
    DetailCard(field) {
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
                val interactionSource = remember { MutableInteractionSource() }
                DisposableEffect(photo.id) {
                    onDispose { boundsById.remove(photo.id) }
                }
                Box(
                    Modifier
                        .size(96.dp)
                        .onGloballyPositioned { coordinates ->
                            boundsById[photo.id] = coordinates.boundsInWindow()
                        },
                ) {
                    AsyncImage(
                        model = File(context.filesDir, photo.relPath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(MaterialTheme.shapes.large)
                            .pressScale(interactionSource)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                                onClick = { onClick(index) },
                            ),
                    )
                    androidx.compose.material3.IconButton(
                        onClick = { onDelete(photo) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.38f)),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.record_detail_delete),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

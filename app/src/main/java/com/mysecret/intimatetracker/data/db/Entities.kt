package com.mysecret.intimatetracker.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mysecret.intimatetracker.domain.model.Gender
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import com.mysecret.intimatetracker.domain.model.RelationshipType

// ---------------------------------------------------------------------------
// 3.1 主表
// ---------------------------------------------------------------------------

@Entity(tableName = "partner")
data class PartnerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val gender: Gender = Gender.UNKNOWN,
    @ColumnInfo(name = "relationship_type") val relationshipType: RelationshipType = RelationshipType.OTHER,
    @ColumnInfo(name = "avatar_path") val avatarPath: String? = null,
    val notes: String? = null,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

/**
 * 四类字典（性爱类型 / 姿势 / 情趣用品 / 地点）共用一张表。
 *
 * - `kind` 存 [com.mysecret.intimatetracker.domain.model.DictionaryKind.key]；
 * - 名称在**同类**内唯一，且软删行也占名：唯一索引 `(kind, name_key)`；
 *   彻底删除物理删行后名称才释放；
 * - 没有 `is_builtin` / `emoji`：默认项只在首次建库时写入，之后与自建项完全等价。
 */
@Entity(
    tableName = "dictionary_item",
    primaryKeys = ["kind", "id"],
    indices = [
        Index(value = ["kind", "name_key"], unique = true),
        Index(value = ["kind", "deleted_at", "sort_order"]),
    ],
)
data class DictionaryEntity(
    val kind: String,
    val id: String,
    val name: String,
    /** 归一化名称：trim + lowercase，只用于查重与唯一约束。 */
    @ColumnInfo(name = "name_key") val nameKey: String,
    val notes: String? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

// ---------------------------------------------------------------------------
// 3.2 记录表
// ---------------------------------------------------------------------------

@Entity(
    tableName = "record",
    indices = [Index(value = ["timestamp"]), Index(value = ["updated_at"])],
)
data class RecordEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val icon: String? = null,
    @ColumnInfo(name = "duration_minutes") val durationMinutes: Int? = null,
    val satisfaction: Int? = null,
    val initiator: Initiator? = null,
    @ColumnInfo(name = "protection_used") val protectionUsed: Protection? = null,
    @ColumnInfo(name = "my_orgasm_count") val myOrgasmCount: Int = 0,
    @ColumnInfo(name = "partner_orgasm_count") val partnerOrgasmCount: Int = 0,
    @ColumnInfo(name = "is_solo") val isSolo: Boolean = false,
    val notes: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

// ---------------------------------------------------------------------------
// 3.3 关联表
// ---------------------------------------------------------------------------

@Entity(
    tableName = "record_partner_cross_ref",
    primaryKeys = ["record_id", "partner_id"],
    foreignKeys = [
        ForeignKey(entity = RecordEntity::class, parentColumns = ["id"], childColumns = ["record_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("record_id"), Index("partner_id")],
)
data class RecordPartnerCrossRef(
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "partner_id") val partnerId: String,
    /**
     * 历史展示名（历史真相）。
     *
     * 写入 / 改名时由 HistoryTruth module 维护；展示时直接读它，
     * 不再回查伴侣当前名。伴侣被彻底删除后关联与 label 仍保留。
     */
    val label: String,
)

/**
 * 记录与四类字典项的关联共用一张表。
 *
 * 只对 `record` 挂外键（删记录才级联）；字典项被彻底删除后关联与 [label]
 * 仍然保留，历史记录/统计照常显示最后已知名字，只是不再加「（已删除）」后缀。
 * [kind] 与 [itemId] 一起定位字典行，避免不同类字典 id 相互串。
 */
@Entity(
    tableName = "record_dictionary_ref",
    primaryKeys = ["record_id", "kind", "item_id"],
    foreignKeys = [
        ForeignKey(entity = RecordEntity::class, parentColumns = ["id"], childColumns = ["record_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("record_id"), Index("kind", "item_id")],
)
data class RecordDictionaryRef(
    @ColumnInfo(name = "record_id") val recordId: String,
    val kind: String,
    @ColumnInfo(name = "item_id") val itemId: String,
    /** 历史展示名（历史真相）；写入 / 改名时维护，读取时直接使用。 */
    val label: String,
)

// ---------------------------------------------------------------------------
// 3.4 照片 / 设置
// ---------------------------------------------------------------------------

@Entity(
    tableName = "photo",
    foreignKeys = [
        ForeignKey(entity = RecordEntity::class, parentColumns = ["id"], childColumns = ["record_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("record_id")],
)
data class PhotoEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "rel_path") val relPath: String,
    val width: Int? = null,
    val height: Int? = null,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = createdAt,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

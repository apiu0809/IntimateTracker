package com.mysecret.intimatetracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.mysecret.intimatetracker.domain.partnerNamesFromCsv
import kotlinx.coroutines.flow.Flow

@Dao
interface PartnerDao {
    @Query("SELECT * FROM partner WHERE deleted_at IS NULL AND is_archived = 0 ORDER BY sort_order, name")
    fun observeActive(): Flow<List<PartnerEntity>>

    @Query("SELECT * FROM partner WHERE deleted_at IS NULL AND is_archived = 1 ORDER BY sort_order, name")
    fun observeArchived(): Flow<List<PartnerEntity>>

    /** 已软删，管理页「已删除」区用来恢复。 */
    @Query("SELECT * FROM partner WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeDeleted(): Flow<List<PartnerEntity>>

    /** 含软删与归档，仅编辑记录时展示历史选项用。 */
    @Query("SELECT * FROM partner ORDER BY sort_order, name")
    fun observeAllHistory(): Flow<List<PartnerEntity>>

    @Query("SELECT * FROM partner WHERE id = :id AND deleted_at IS NULL")
    suspend fun find(id: String): PartnerEntity?

    /**
     * 必须是 @Upsert（冲突时 UPDATE），不能用 INSERT OR REPLACE：
     * REPLACE 会先物理删掉旧行，触发 `record_partner_cross_ref` 的 ON DELETE CASCADE，
     * 等于「改个名字就把该伴侣的历史记录关联全删了」。
     */
    @Upsert
    suspend fun upsert(partner: PartnerEntity)

    @Query("UPDATE partner SET deleted_at = :now, updated_at = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("DELETE FROM partner WHERE id = :id")
    suspend fun hardDelete(id: String)

    @Query("UPDATE partner SET is_archived = :archived, updated_at = :now WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean, now: Long)

    @Query("SELECT COUNT(*) FROM partner WHERE deleted_at IS NULL")
    suspend fun countActive(): Int

    @Query("SELECT * FROM partner WHERE deleted_at IS NULL")
    suspend fun all(): List<PartnerEntity>

    @Query("SELECT * FROM partner")
    suspend fun allForSync(): List<PartnerEntity>

    @Query("SELECT * FROM partner WHERE id = :id")
    suspend fun findIncludingDeleted(id: String): PartnerEntity?
}

@Dao
interface DictionaryDao {
    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND deleted_at IS NULL ORDER BY sort_order, name")
    fun observeActive(kind: String): Flow<List<DictionaryEntity>>

    /** 含软删，仅编辑记录时展示历史选项用。 */
    @Query("SELECT * FROM dictionary_item WHERE kind = :kind ORDER BY sort_order, name")
    fun observeAllIncludingDeleted(kind: String): Flow<List<DictionaryEntity>>

    /** 管理页「已删除」区：只列软删项，用于恢复。 */
    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND deleted_at IS NOT NULL ORDER BY sort_order, name")
    fun observeDeleted(kind: String): Flow<List<DictionaryEntity>>

    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND deleted_at IS NULL ORDER BY sort_order, name")
    suspend fun allActive(kind: String): List<DictionaryEntity>

    @Query("SELECT * FROM dictionary_item WHERE kind = :kind ORDER BY sort_order, name")
    suspend fun allIncludingDeleted(kind: String): List<DictionaryEntity>

    /** 含软删的全表；统计与「恢复默认项」用。 */
    @Query("SELECT * FROM dictionary_item ORDER BY kind, sort_order, name")
    suspend fun all(): List<DictionaryEntity>

    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND id = :id AND deleted_at IS NULL")
    suspend fun byId(kind: String, id: String): DictionaryEntity?

    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND id = :id")
    suspend fun byIdIncludingDeleted(kind: String, id: String): DictionaryEntity?

    /** 名称唯一覆盖在用 + 已删除，所以最多命中一行。 */
    @Query("SELECT * FROM dictionary_item WHERE kind = :kind AND name_key = :nameKey LIMIT 1")
    suspend fun byNameKey(kind: String, nameKey: String): DictionaryEntity?

    /** @Upsert 而非 REPLACE：REPLACE 会先删旧行。 */
    @Upsert
    suspend fun upsert(item: DictionaryEntity)

    /**
     * 新增走 ABORT：不能让 Room 的 @Upsert 把唯一名称冲突当成「按主键 UPDATE」吞掉
     * （新主键 UPDATE 0 行不会抛异常，调用方会误以为写入成功）。
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: DictionaryEntity)

    @Update
    suspend fun update(item: DictionaryEntity): Int

    @Query("UPDATE dictionary_item SET deleted_at = :now, updated_at = :now WHERE kind = :kind AND id = :id AND deleted_at IS NULL")
    suspend fun softDelete(kind: String, id: String, now: Long): Int

    /** 恢复：清软删并把序号追加到末尾，保证恢复后的位置可预期。 */
    @Query("UPDATE dictionary_item SET deleted_at = NULL, sort_order = :order, updated_at = :now WHERE kind = :kind AND id = :id AND deleted_at IS NOT NULL")
    suspend fun restore(kind: String, id: String, order: Int, now: Long): Int

    @Query("DELETE FROM dictionary_item WHERE kind = :kind AND id = :id")
    suspend fun hardDelete(kind: String, id: String): Int

    @Query("SELECT COUNT(*) FROM dictionary_item WHERE kind = :kind AND deleted_at IS NULL")
    suspend fun countActive(kind: String): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM dictionary_item WHERE kind = :kind")
    suspend fun maxSortOrder(kind: String): Int

    @Query("UPDATE dictionary_item SET sort_order = :order, updated_at = :now WHERE kind = :kind AND id = :id AND deleted_at IS NULL")
    suspend fun setSortOrder(kind: String, id: String, order: Int, now: Long): Int
}

@Dao
interface RecordDao {
    @Query("SELECT * FROM record WHERE id = :id AND deleted_at IS NULL")
    suspend fun find(id: String): RecordEntity?

    /**
     * @Upsert 而非 REPLACE：REPLACE 删除旧记录行时会级联清空 photo 与关联表，
     * 表现就是「编辑一次记录，照片全没了」。
     */
    @Upsert
    suspend fun upsert(record: RecordEntity)

    @Query("SELECT MAX(timestamp) FROM record WHERE deleted_at IS NULL")
    suspend fun lastTimestamp(): Long?

    @Query("SELECT * FROM record")
    suspend fun allForSync(): List<RecordEntity>

    @Query("SELECT * FROM record WHERE id = :id")
    suspend fun findIncludingDeleted(id: String): RecordEntity?

    @Query("SELECT COUNT(*) FROM record WHERE deleted_at IS NULL")
    suspend fun countActive(): Int

    @Query("UPDATE record SET deleted_at = :now, updated_at = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun linkPartner(ref: RecordPartnerCrossRef)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun linkDictionary(ref: RecordDictionaryRef)

    @Query("SELECT COUNT(*) FROM record_partner_cross_ref WHERE partner_id = :partnerId")
    suspend fun partnerLinkCount(partnerId: String): Int

    @Query(
        """
        SELECT r.*,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_dictionary_ref x WHERE x.record_id = r.id AND x.kind = 'sex_type') AS typeNames,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_dictionary_ref x WHERE x.record_id = r.id AND x.kind = 'location') AS locationNames,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_dictionary_ref x WHERE x.record_id = r.id AND x.kind = 'position') AS positionNames,
          (SELECT COUNT(*) FROM record_dictionary_ref t WHERE t.record_id = r.id AND t.kind = 'toy') AS toyCount,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_partner_cross_ref x WHERE x.record_id = r.id) AS partnerLabels,
          (SELECT GROUP_CONCAT(CASE WHEN p.id IS NULL OR p.deleted_at IS NOT NULL THEN '1' ELSE '0' END, '|') FROM record_partner_cross_ref x LEFT JOIN partner p ON p.id = x.partner_id WHERE x.record_id = r.id) AS partnerDeleted,
          (SELECT p.avatar_path FROM record_partner_cross_ref x LEFT JOIN partner p ON p.id = x.partner_id WHERE x.record_id = r.id ORDER BY p.sort_order LIMIT 1) AS partnerAvatarPath,
          (SELECT GROUP_CONCAT(p.partner_id, '|') FROM record_partner_cross_ref p WHERE p.record_id = r.id) AS partnerIds
        FROM record r
        WHERE r.deleted_at IS NULL AND r.timestamp BETWEEN :from AND :to
        ORDER BY r.timestamp DESC
        """,
    )
    fun observeListBetween(from: Long, to: Long): Flow<List<RecordListRow>>

    @Query(
        """
        SELECT r.id AS recordId, r.timestamp AS timestamp, r.icon AS icon,
          r.satisfaction AS satisfaction, r.protection_used AS protection,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_dictionary_ref x WHERE x.record_id = r.id AND x.kind = 'sex_type') AS typeNames,
          (SELECT COUNT(*) FROM record_dictionary_ref t WHERE t.record_id = r.id AND t.kind = 'toy') AS toyCount,
          (SELECT GROUP_CONCAT(x.label, '|') FROM record_partner_cross_ref x WHERE x.record_id = r.id) AS partnerLabels,
          (SELECT GROUP_CONCAT(CASE WHEN p.id IS NULL OR p.deleted_at IS NOT NULL THEN '1' ELSE '0' END, '|') FROM record_partner_cross_ref x LEFT JOIN partner p ON p.id = x.partner_id WHERE x.record_id = r.id) AS partnerDeleted,
          (SELECT p.avatar_path FROM record_partner_cross_ref x LEFT JOIN partner p ON p.id = x.partner_id WHERE x.record_id = r.id ORDER BY p.sort_order LIMIT 1) AS partnerAvatarPath,
          (SELECT GROUP_CONCAT(p.partner_id, '|') FROM record_partner_cross_ref p WHERE p.record_id = r.id) AS partnerIds
        FROM record r
        WHERE r.deleted_at IS NULL AND r.timestamp BETWEEN :from AND :to
        ORDER BY r.timestamp
        """,
    )
    fun observeCalendar(from: Long, to: Long): Flow<List<CalendarEntry>>

    @Query("DELETE FROM record_partner_cross_ref WHERE record_id = :recordId")
    suspend fun clearPartners(recordId: String)

    @Query("SELECT partner_id FROM record_partner_cross_ref WHERE record_id = :recordId")
    suspend fun partnerIds(recordId: String): List<String>

    @Query("DELETE FROM record_dictionary_ref WHERE record_id = :recordId")
    suspend fun clearDictionaryLinks(recordId: String)

    @Query("SELECT item_id FROM record_dictionary_ref WHERE record_id = :recordId AND kind = :kind")
    suspend fun dictionaryIds(recordId: String, kind: String): List<String>

    @Query("SELECT * FROM record_dictionary_ref WHERE record_id = :recordId ORDER BY rowid")
    suspend fun dictionaryLinkRows(recordId: String): List<RecordDictionaryRef>

    // ---- 历史真相：label 即真相 ---------------------------------------------
    // 关联行自带 label，写入 / 改名时由 HistoryTruth module 维护；读取不再回查父行名。
    // 只有伴侣的「已删除」标记需要看父行状态（缺失或软删）；字典项只显示 label。

    @Query("SELECT * FROM record_partner_cross_ref WHERE record_id = :recordId")
    suspend fun partnerLinkRows(recordId: String): List<RecordPartnerCrossRef>

    @Query(
        "SELECT x.label AS name, (p.id IS NULL OR p.deleted_at IS NOT NULL) AS deleted " +
            "FROM record_partner_cross_ref x LEFT JOIN partner p ON p.id = x.partner_id " +
            "WHERE x.record_id = :recordId ORDER BY x.rowid",
    )
    suspend fun partnerLinkNames(recordId: String): List<LinkName>

    @Query(
        "SELECT x.kind AS kind, x.label AS name " +
            "FROM record_dictionary_ref x WHERE x.record_id = :recordId ORDER BY x.rowid",
    )
    suspend fun dictionaryLinkNames(recordId: String): List<DictionaryLinkName>

    /** 编辑记录时用来补齐「已被本记录选中、但父行已经彻底删除」的幽灵选项。 */
    @Query(
        """
        SELECT 'partner' AS kind, x.partner_id AS linkId, x.label AS label FROM record_partner_cross_ref x WHERE x.record_id = :recordId
        UNION ALL
        SELECT x.kind AS kind, x.item_id AS linkId, x.label AS label FROM record_dictionary_ref x WHERE x.record_id = :recordId
        """,
    )
    fun observeLinkRows(recordId: String): Flow<List<RecordLinkRow>>

    /** 改名时把历史关联的 label 一起刷新，保证 label 始终是当前展示名。 */
    @Query("UPDATE record_partner_cross_ref SET label = :name WHERE partner_id = :id")
    suspend fun relabelPartner(id: String, name: String)

    @Query("UPDATE record_dictionary_ref SET label = :name WHERE kind = :kind AND item_id = :id")
    suspend fun relabelDictionary(kind: String, id: String, name: String)

}

/** 关联的展示信息：伴侣 label + 是否需要「（已删除）」标记。 */
data class LinkName(val name: String?, val deleted: Boolean)

/** 记录的字典关联展示名：kind 用于分组，name 就是关联 label。 */
data class DictionaryLinkName(val kind: String, val name: String?)

/** 一条记录的全部关联（编辑表单用）：`kind` 取 partner / sex_type / position / toy / location。 */
data class RecordLinkRow(val kind: String, val linkId: String, val label: String?)

data class RecordListRow(
    @androidx.room.Embedded val record: RecordEntity,
    val typeNames: String? = null,
    val locationNames: String? = null,
    val positionNames: String? = null,
    val toyCount: Int = 0,
    val partnerIds: String? = null,
    val partnerLabels: String? = null,
    val partnerDeleted: String? = null,
    val partnerAvatarPath: String? = null,
) {
    val partnerList: List<String>
        get() = partnerNamesFromCsv(partnerLabels, partnerDeleted)
    val typeList: List<String> get() = typeNames?.split('|')?.filter { it.isNotBlank() } ?: emptyList()

    val partnerIdList: List<String> get() = partnerIds?.split('|')?.filter { it.isNotBlank() } ?: emptyList()
    val locationList: List<String> get() = locationNames?.split('|')?.filter { it.isNotBlank() } ?: emptyList()
    val positionList: List<String> get() = positionNames?.split('|')?.filter { it.isNotBlank() } ?: emptyList()

    /** 一个人：没有任何伴侣关联。筛选与图标共用这一个判定，不看类型名。 */
    val solo: Boolean get() = partnerIdList.isEmpty()

    val icons: List<String>
        get() = com.mysecret.intimatetracker.domain.RecordIcons.derive(
            customIcon = record.icon,
            typeNames = typeList,
            hasToy = toyCount > 0,
            protection = record.protectionUsed,
            satisfaction = record.satisfaction,
            solo = solo,
        )

    val emoji: String get() = icons.firstOrNull().orEmpty()
}

data class CalendarEntry(
    val recordId: String,
    val timestamp: Long,
    val icon: String? = null,
    val satisfaction: Int? = null,
    val protection: com.mysecret.intimatetracker.domain.model.Protection? = null,
    val typeNames: String? = null,
    val toyCount: Int = 0,
    val partnerIds: String? = null,
    val partnerLabels: String? = null,
    val partnerDeleted: String? = null,
    val partnerAvatarPath: String? = null,
) {
    val partnerList: List<String>
        get() = partnerNamesFromCsv(partnerLabels, partnerDeleted)
    val typeList: List<String> get() = typeNames?.split('|')?.filter { it.isNotBlank() } ?: emptyList()

    val partnerIdList: List<String> get() = partnerIds?.split('|')?.filter { it.isNotBlank() } ?: emptyList()

    /** 一个人：没有任何伴侣关联。筛选与图标共用这一个判定，不看类型名。 */
    val solo: Boolean get() = partnerIdList.isEmpty()

    val icons: List<String>
        get() = com.mysecret.intimatetracker.domain.RecordIcons.derive(
            customIcon = icon,
            typeNames = typeList,
            hasToy = toyCount > 0,
            protection = protection,
            satisfaction = satisfaction,
            solo = solo,
        )
}

@Dao
interface SettingsDao {
    @Query("DELETE FROM settings WHERE key = :key")
    suspend fun delete(key: String)

    @Query("SELECT value FROM settings WHERE key = :key")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(setting: SettingEntity)

    @Query("SELECT * FROM settings")
    fun observeAll(): Flow<List<SettingEntity>>

    @Query("SELECT * FROM settings")
    suspend fun all(): List<SettingEntity>
}

data class PhotoWithRecord(
    @androidx.room.Embedded val photo: PhotoEntity,
    val recordTimestamp: Long,
)

@Dao
interface PhotoDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(photo: PhotoEntity)

    @Query("SELECT * FROM photo WHERE record_id = :recordId AND deleted_at IS NULL ORDER BY created_at")
    suspend fun byRecord(recordId: String): List<PhotoEntity>

    @Query("SELECT * FROM photo WHERE deleted_at IS NULL ORDER BY created_at DESC")
    fun observeAll(): Flow<List<PhotoEntity>>

    @Query(
        "SELECT p.*, r.timestamp AS recordTimestamp FROM photo p " +
            "JOIN record r ON r.id = p.record_id " +
            "WHERE p.deleted_at IS NULL AND r.deleted_at IS NULL " +
            "ORDER BY r.timestamp DESC, p.created_at",
    )
    fun observeAllWithRecord(): Flow<List<PhotoWithRecord>>

    @Query("UPDATE photo SET deleted_at = :now, updated_at = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM photo")
    suspend fun allForSync(): List<PhotoEntity>
}

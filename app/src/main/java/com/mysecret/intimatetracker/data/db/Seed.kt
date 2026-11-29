package com.mysecret.intimatetracker.data.db

/** 内置字典：10 个类型 / 16 个地点 / 12 个姿势（与 docs/ARCHITECTURE.md §3 种子数据一致） */
object SeedData {

    data class SexTypeSeed(val id: String, val name: String, val emoji: String, val sort: Int)

    data class SimpleSeed(val id: String, val name: String, val sort: Int)

    data class PositionSeed(val id: String, val name: String, val sort: Int)

    val sexTypes: List<SexTypeSeed> = listOf(
        SexTypeSeed("st_001", "阴道性交", "", 1),
        SexTypeSeed("st_002", "口交", "", 2),
        SexTypeSeed("st_003", "手交", "", 3),
        SexTypeSeed("st_004", "自慰", "", 4),
        SexTypeSeed("st_005", "指交", "", 5),
        SexTypeSeed("st_006", "情趣用品", "", 6),
        SexTypeSeed("st_007", "肛交", "", 7),
        SexTypeSeed("st_008", "多人性爱", "", 8),
        SexTypeSeed("st_011", "BDSM", "", 9),
        SexTypeSeed("st_012", "乳交", "", 10),
    )

    /**
     * 内置地点：16 项，保留常见场景，补上「沙发 / 浴室 / 阳台 / 书房 / 酒店 / 办公室」。
     *
     * id 沿用旧列表的稳定值（loc_001…loc_023 里保留的项不改号，新增项从 loc_024 起），
     * 避免把已有记录的语气关联到别的地点；旧列表里不常见的地点由 Seeder 软删，历史记录仍按
     * label 快照显示「（已删除）」。
     */
    val locations: List<SimpleSeed> = listOf(
        SimpleSeed("loc_001", "卧室", 1),
        SimpleSeed("loc_005", "客厅", 2),
        SimpleSeed("loc_024", "沙发", 3),
        SimpleSeed("loc_002", "厨房", 4),
        SimpleSeed("loc_025", "浴室", 5),
        SimpleSeed("loc_004", "厕所", 6),
        SimpleSeed("loc_026", "阳台", 7),
        SimpleSeed("loc_027", "书房", 8),
        SimpleSeed("loc_028", "酒店", 9),
        SimpleSeed("loc_019", "车上", 10),
        SimpleSeed("loc_029", "办公室", 11),
        SimpleSeed("loc_015", "电影院", 12),
        SimpleSeed("loc_014", "酒吧", 13),
        SimpleSeed("loc_011", "海滩", 14),
        SimpleSeed("loc_010", "泳池", 15),
        SimpleSeed("loc_023", "公共场所", 16),
    )

    /**
     * 内置姿势：12 项，覆盖基础、骑乘、后入、侧卧、站立与辅助类。
     * 姿势强度已移除，字典与表单只展示名称。
     */
    val positions: List<PositionSeed> = listOf(
        PositionSeed("pos_101", "传教士", 1),
        PositionSeed("pos_102", "正面女上位", 2),
        PositionSeed("pos_103", "背身女上位", 3),
        PositionSeed("pos_104", "跪姿后入", 4),
        PositionSeed("pos_105", "侧卧后入", 5),
        PositionSeed("pos_106", "面对面侧卧", 6),
        PositionSeed("pos_107", "坐姿面对面", 7),
        PositionSeed("pos_108", "站立面对面", 8),
        PositionSeed("pos_109", "站立后入", 9),
        PositionSeed("pos_110", "双腿抬高", 10),
        PositionSeed("pos_111", "69式", 11),
        PositionSeed("pos_112", "推车式", 12),
    )
}

object Seeder {
    /**
     * 内置项以当前种子列表为准：软删不在列表里的旧内置姿势 / 地点，并清理「主动 / 被动」类型与旧关系枚举。
     * 均为幂等操作，可重复执行。
     *
     * 只删 `id NOT IN (当前内置 id)`：新版内置项带新 id，不会被这条清理误删；旧库里残留的
     * `pos_001…` / `loc_003…` 仍会被软删（可在字典「已删除」区恢复）。
     */
    private suspend fun cleanupLegacyBuiltins(db: AppDatabase, now: Long) {
        db.positionDao().softDeleteLegacyBuiltins(SeedData.positions.map { it.id }, now)
        db.locationDao().softDeleteLegacyBuiltins(SeedData.locations.map { it.id }, now)
        db.openHelper.writableDatabase.execSQL(
            "UPDATE sex_type SET deleted_at = ? WHERE is_builtin = 1 AND name IN ('主动', '被动') AND deleted_at IS NULL",
            arrayOf(now),
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE partner SET relationship_type = 'CASUAL' WHERE relationship_type = 'SERIOUS'",
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE partner SET relationship_type = 'SPOUSE' WHERE relationship_type = 'MARRIED'",
        )
    }

    /**
     * 幂等：类型仅在整表为空时写入；地点 / 姿势按 id 补齐缺失项——
     * 不覆盖用户排序、不复活已删 / 墓碑项、不与已有同名（未删除）的自建项重复。
     */
    suspend fun seed(db: AppDatabase, now: Long = System.currentTimeMillis()) {
        cleanupLegacyBuiltins(db, now)

        // 「彻底删除」写下的墓碑是用户「不要再回来」的最终信号：即使整表被删空也不重种，
        // 否则重启后内置项复活，而墓碑又让同步永久忽略它，多端状态会彻底分叉。
        val purged = db.tombstoneDao().all()
            .groupBy({ it.tableName }, { it.rowId })
            .mapValues { (_, ids) -> ids.toHashSet() }
        fun isPurged(table: String, id: String): Boolean = id in purged[table].orEmpty()

        // 用「含软删的全表为空」判断，保证用户删掉的内置项不会被再种回来
        if (db.sexTypeDao().all().isEmpty()) {
            SeedData.sexTypes.filterNot { isPurged("sex_type", it.id) }.forEach { seed ->
                db.sexTypeDao().upsert(
                    SexTypeEntity(
                        id = seed.id,
                        name = seed.name,
                        emoji = seed.emoji,
                        isBuiltin = true,
                        sortOrder = seed.sort,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        }
        // 幂等补齐后加的内置类型：只插缺失且没被彻底删除的 id，不覆盖用户的排序
        val existingIds = db.sexTypeDao().all().map { it.id }.toSet()
        SeedData.sexTypes
            .filter { it.id !in existingIds && !isPurged("sex_type", it.id) }
            .forEach { seed ->
                db.sexTypeDao().upsert(
                    SexTypeEntity(
                        id = seed.id,
                        name = seed.name,
                        emoji = seed.emoji,
                        isBuiltin = true,
                        sortOrder = seed.sort,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        // 地点：新库写入全部内置项；老库补齐新增的常见地点，不覆盖用户排序、不复活已删 / 墓碑项。
        // 已有同名（未删除）的自建地点时跳过，避免同一个名字在列表里出现两条。
        val existingLocations = db.locationDao().all()
        val existingLocationIds = existingLocations.mapTo(HashSet()) { it.id }
        val activeLocationNames = existingLocations
            .filter { it.deletedAt == null }
            .mapTo(HashSet()) { it.name }
        val locationSortBase = db.locationDao().maxSortOrder()
        SeedData.locations
            .filter {
                it.id !in existingLocationIds &&
                    it.name !in activeLocationNames &&
                    !isPurged("location", it.id)
            }
            .forEach { seed ->
                db.locationDao().upsert(
                    LocationEntity(
                        id = seed.id,
                        name = seed.name,
                        isBuiltin = true,
                        sortOrder = locationSortBase + seed.sort,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        // 姿势：新库写入全部内置项；老库只补缺失的 id，不覆盖用户排序、不复活已删 / 墓碑项。
        // 已有同名（未删除）的自建姿势时跳过，避免同一个名字在列表里出现两条。
        val existingPositions = db.positionDao().all()
        val existingPositionIds = existingPositions.mapTo(HashSet()) { it.id }
        val activePositionNames = existingPositions
            .filter { it.deletedAt == null }
            .mapTo(HashSet()) { it.name }
        val sortBase = db.positionDao().maxSortOrder()
        SeedData.positions
            .filter {
                it.id !in existingPositionIds &&
                    it.name !in activePositionNames &&
                    !isPurged("position", it.id)
            }
            .forEach { seed ->
                db.positionDao().upsert(
                    PositionEntity(
                        id = seed.id,
                        name = seed.name,
                        isBuiltin = true,
                        sortOrder = sortBase + seed.sort,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
    }
}

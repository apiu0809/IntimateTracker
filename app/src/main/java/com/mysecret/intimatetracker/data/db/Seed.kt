package com.mysecret.intimatetracker.data.db

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import java.util.UUID

/**
 * 首次安装时写入的默认字典项。
 *
 * 默认项只在建库时写一次；之后升级不增删，用户删掉的默认项也不会被自动补回。
 * 字典页的「恢复默认项」由用户手动触发，只补当前缺失且名称未被占用的默认名称。
 */
object DefaultDictionaries {

    val byKind: Map<DictionaryKind, List<String>> = mapOf(
        DictionaryKind.SEX_TYPE to listOf(
            "阴道性交",
            "口交",
            "手交",
            "自慰",
            "指交",
            "情趣用品",
            "肛交",
            "多人性爱",
            "BDSM",
            "乳交",
        ),
        DictionaryKind.LOCATION to listOf(
            "卧室",
            "客厅",
            "沙发",
            "厨房",
            "浴室",
            "厕所",
            "阳台",
            "书房",
            "酒店",
            "车上",
            "办公室",
            "电影院",
            "酒吧",
            "海滩",
            "泳池",
            "公共场所",
        ),
        DictionaryKind.POSITION to listOf(
            "传教士",
            "正面女上位",
            "背身女上位",
            "跪姿后入",
            "侧卧后入",
            "面对面侧卧",
            "坐姿面对面",
            "站立面对面",
            "站立后入",
            "双腿抬高",
            "69式",
            "推车式",
        ),
        DictionaryKind.TOY to emptyList(),
    )

    fun names(kind: DictionaryKind): List<String> = byKind[kind].orEmpty()

    fun hasDefaults(kind: DictionaryKind): Boolean = names(kind).isNotEmpty()
}

/**
 * 建库时的一次性默认项写入。
 *
 * 必须在 Room 的 `onCreate` 回调里执行：只有数据库文件第一次创建时才跑，
 * 之后升级/重启/恢复备份都不会再触发。默认项不写 `is_builtin`，id 用新 UUID。
 */
object DefaultDictionarySeeder {
    fun seed(db: SupportSQLiteDatabase) {
        val now = System.currentTimeMillis()
        DefaultDictionaries.byKind.forEach { (kind, names) ->
            names.forEachIndexed { index, name ->
                db.execSQL(
                    "INSERT INTO dictionary_item " +
                        "(kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                        "VALUES (?, ?, ?, ?, NULL, ?, ?, ?, NULL)",
                    arrayOf<Any?>(
                        kind.key,
                        UUID.randomUUID().toString(),
                        name,
                        dictionaryNameKey(name),
                        index + 1,
                        now,
                        now,
                    ),
                )
            }
        }
    }
}

object DefaultDictionaryCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        DefaultDictionarySeeder.seed(db)
    }
}

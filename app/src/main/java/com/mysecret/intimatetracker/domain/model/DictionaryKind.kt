package com.mysecret.intimatetracker.domain.model

/**
 * 四类字典。
 *
 * [route] 是导航参数；[key] 是数据库 `dictionary_item.kind` 与
 * `record_dictionary_ref.kind` 共用的值，改名会牵动关联与历史数据，不要随意改。
 */
enum class DictionaryKind(val route: String, val key: String) {
    SEX_TYPE("sexType", "sex_type"),
    POSITION("position", "position"),
    TOY("toy", "toy"),
    LOCATION("location", "location"),
    ;

    companion object {
        fun fromRoute(route: String?): DictionaryKind =
            entries.firstOrNull { it.route == route } ?: SEX_TYPE

        fun fromKey(key: String?): DictionaryKind? =
            entries.firstOrNull { it.key == key }
    }
}

package com.mysecret.intimatetracker.domain

/**
 * 已删除内容的统一标记。
 *
 * 仅伴侣沿用「已删除」/「已归档」标记；四类字典项在历史记录、详情和统计里只显示原名。
 * 注意：`RecordDao` 的伴侣名字 SQL 里硬编码了同一串（无法跨语言共享常量），
 * 改这里时必须同步改 SQL。
 */
const val DELETED_SUFFIX = "（已删除）"

fun String.withDeletedMarker(deleted: Boolean): String = if (deleted) this + DELETED_SUFFIX else this

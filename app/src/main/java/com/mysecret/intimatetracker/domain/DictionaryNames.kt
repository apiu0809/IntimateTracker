package com.mysecret.intimatetracker.domain

import java.util.Locale

/**
 * 字典名称归一化：显示名保留用户输入的大小写，数据库与查重只认 [dictionaryNameKey]。
 *
 * 名称唯一约束在 `(kind, name_key)` 上；软删行也占用名称，彻底删除后才会释放。
 * 默认项、写入查重与统计合并必须共用这一个函数，避免「界面认为同名、数据库认为不同名」。
 */
fun dictionaryNameKey(name: String): String = name.trim().lowercase(Locale.ROOT)

package com.mysecret.intimatetracker.di

import com.mysecret.intimatetracker.domain.LocalTime
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * 本地时间 module 的生产 adapter：系统时钟 + 当前系统时区。
 *
 * 不缓存为单例：每次注入都取当时的系统时区，避免进程存活期间修改时区后新页面仍用旧时区。
 * 测试可直接构造固定时钟 / 固定时区的 `LocalTime`，不经过 Hilt。
 */
@Module
@InstallIn(SingletonComponent::class)
object TimeModule {

    @Provides
    fun provideLocalTime(): LocalTime = LocalTime.system()
}

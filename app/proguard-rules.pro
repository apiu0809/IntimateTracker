# 开源项目：保留可读的崩溃堆栈，只做裁剪 / 优化 / 资源压缩。
-dontobfuscate

# WorkManager instantiates workers by class name at runtime.
-keep class * extends androidx.work.ListenableWorker {
    <init>(...);
}

# Keep the two concrete workers if R8 full mode rewrites names.
-keepnames class com.mysecret.intimatetracker.data.sync.SyncWorker
-keepnames class com.mysecret.intimatetracker.data.sync.MediaFillWorker

# OkHttp/Conscrypt optional providers.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Tink (androidx.security-crypto) only references Error Prone annotations.
-dontwarn com.google.errorprone.annotations.**

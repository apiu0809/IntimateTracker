package com.mysecret.intimatetracker.data.sync

/** WebDAV 配置在 settings 表中的键。 */
object WebDavKeys {
    const val URL = "webdav.url"
    const val USER = "webdav.user"

    /** 仅用于清理旧版本明文残留；真实密码在 SecureStore。 */
    const val PASSWORD = "webdav.password"
}

package org.viosonlee.piweb

/** 保存済み認証の失敗を、入力済みの Cookie と混同しない。 */
internal class ServerCredential private constructor(
    val cookie: String,
    private val unreadable: String?,
) {
    val canConnect: Boolean get() = unreadable == null && cookie.isNotBlank()

    fun storedValue(encrypt: (String) -> String): String = unreadable ?: encrypt(cookie)

    companion object {
        fun entered(cookie: String): ServerCredential = ServerCredential(cookie, null)

        fun load(stored: String, decrypt: (String) -> String): ServerCredential =
            try {
                entered(decrypt(stored))
            } catch (_: Exception) {
                ServerCredential("", stored)
            }
    }
}

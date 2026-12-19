package org.viosonlee.piweb.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.machineWorkspacePath
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class UpdateInfo(
    val tag: String,
    val versionCode: Int,
    val target: String,
    val notes: String,
    val digest: String?,
)

internal sealed interface UpdateResult {
    data class Available(val info: UpdateInfo) : UpdateResult
    data object UpToDate : UpdateResult
    data object Disabled : UpdateResult
    data class Failed(val reason: String, val actionable: Boolean = false) : UpdateResult
}

internal fun validUpdateUrl(value: String): Boolean {
    if (!value.startsWith("https://", ignoreCase = true)) return false
    val url = value.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null && value.none { it.isWhitespace() }
}

internal data class ApkIdentity(val name: String, val code: Long, val signers: Set<String>)

internal fun verifyUpgrade(installed: ApkIdentity, apk: ApkIdentity, expectedCode: Int) {
    check(apk.name == installed.name) { "安装包与当前应用包名不符" }
    check(apk.code == expectedCode.toLong() && apk.code > installed.code) { "安装包版本与更新信息不符或版本过低" }
    check(installed.signers.isNotEmpty() && installed.signers == apk.signers) {
        "签名与已安装版本不一致。请保留现有应用，联系构建者核对签名"
    }
}

private const val MAX_APK_BYTES = 256L * 1024 * 1024
private const val MAX_FEED_BYTES = 1024L * 1024

/** Only this fixed directory can be accessed with the user's gateway cookie. */
internal data class UpdateWorkspace(
    val server: String,
    val machine: String,
    val project: String,
    val workspace: String,
) {

    fun url(name: String): String {
        require(validUpdateUrl(server) && Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*").matches(name))
        val prefix = machineWorkspacePath(machine, project, workspace)
        return "${server.trimEnd('/')}/$prefix/file/preview?path=pi-web-updates%2F$name&download=1"
    }

    fun encode(): String = JSONObject().put("server", server).put("machine", machine)
        .put("project", project).put("workspace", workspace).toString()

    companion object {
        fun decode(value: String): UpdateWorkspace = JSONObject(value).let {
            UpdateWorkspace(it.getString("server"), it.getString("machine"), it.getString("project"), it.getString("workspace"))
        }
    }
}

internal class UpdateFeed(
    private val workspace: UpdateWorkspace? = null,
    private val profile: ServerProfile? = null,
    client: OkHttpClient = OkHttpClient(),
) {
    // External feeds never get a cookie. Private downloads cannot redirect or select a URL.
    private val http = client.newBuilder().followSslRedirects(false)
        .followRedirects(workspace == null).callTimeout(3, TimeUnit.MINUTES).build()

    private fun request(target: String): Request {
        val url = workspace?.url(target) ?: target.also { require(validUpdateUrl(it)) }
        val builder = Request.Builder().url(url).header("Cache-Control", "no-cache")
        if (workspace != null) {
            check(profile != null && profile.baseUrl == workspace.server && profile.cookie.isNotBlank()) {
                "请先连接设置更新源时使用的服务器"
            }
            builder.header("Cookie", profile.cookie)
        }
        return builder.build()
    }

    suspend fun checkForUpdateResult(feed: String, currentCode: Int): UpdateResult = withContext(Dispatchers.IO) {
        if (workspace == null && feed.isBlank()) return@withContext UpdateResult.Disabled
        if (workspace == null && !validUpdateUrl(feed)) return@withContext UpdateResult.Failed("请填写不含凭据、查询参数或片段的 HTTPS 更新源", true)
        if (workspace != null && (profile?.baseUrl != workspace.server || profile.cookie.isBlank())) {
            return@withContext UpdateResult.Failed("请先连接设置更新源时使用的服务器")
        }
        try {
            val request = request(if (workspace != null) "latest.json" else feed)
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateResult.Failed("更新源不可访问，HTTP ${response.code}")
                }
                val bytes = response.peekBody(MAX_FEED_BYTES + 1).bytes()
                if (bytes.size > MAX_FEED_BYTES) return@withContext UpdateResult.Failed("更新清单过大", true)
                parse(JSONObject(bytes.decodeToString()), currentCode)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: org.json.JSONException) {
            UpdateResult.Failed("更新清单不是有效的 JSON", true)
        } catch (_: Exception) {
            UpdateResult.Failed("更新源连接失败，请检查网络和地址")
        }
    }

    private fun parse(root: JSONObject, currentCode: Int): UpdateResult {
        val tag = root.optString("tag_name")
        if (tag.length > 100) return UpdateResult.Failed("更新标签过长", true)
        val code = Regex("""v[0-9]+(?:\.[0-9]+)+(?:-[A-Za-z0-9.]+)*-([1-9][0-9]*)""")
            .matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()
            ?: return UpdateResult.Failed("无法解析版本标签，示例 v0.3.2-9", true)
        if (code <= currentCode) return UpdateResult.UpToDate
        val assets = root.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
            .singleOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
            ?: return UpdateResult.Failed("更新清单需提供一个 APK 安装包", true)
        val target = if (workspace == null) {
            apk.optString("browser_download_url").also {
                if (!validUpdateUrl(it)) return UpdateResult.Failed("安装包地址必须是无凭据的 HTTPS 地址", true)
            }
        } else {
            val name = apk.getString("name")
            if (name != "pi-web-android-$code.apk") return UpdateResult.Failed("工作区安装包文件名不匹配", true)
            name
        }
        val digest = if (apk.isNull("digest")) null else apk.getString("digest")
        if (workspace != null && digest == null) return UpdateResult.Failed("工作区清单缺少安装包摘要", true)
        if (digest != null && !Regex("sha256:[0-9a-f]{64}").matches(digest)) {
            return UpdateResult.Failed("安装包摘要格式错误", true)
        }
        return UpdateResult.Available(UpdateInfo(tag, code, target, root.optString("body").take(500), digest))
    }

    suspend fun downloadApk(
        cacheDir: File,
        info: UpdateInfo,
        verify: (File) -> Unit,
        onProgress: suspend (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val request = request(info.target)
        val directory = File(cacheDir, "updates").apply { mkdirs() }
        // Leave recently handed-off files available to the system installer.
        val staleBefore = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        directory.listFiles()?.filter { it.lastModified() < staleBefore && it.extension == "apk" }
            ?.forEach { it.delete() }
        val file = File.createTempFile("update-", ".apk", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "下载失败，HTTP ${response.code}" }
                val body = checkNotNull(response.body) { "空响应" }
                val total = body.contentLength()
                check(total <= MAX_APK_BYTES) { "安装包超过 256 MB" }
                var done = 0L
                var percent = 0
                file.outputStream().use { output ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        check(done <= MAX_APK_BYTES) { "安装包超过 256 MB" }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        if (total > 0 && done * 100 / total > percent) {
                            percent = (done * 100 / total).toInt()
                            onProgress(done.toFloat() / total)
                        }
                    }
                }
                check(done > 0 && (total < 0 || total == done)) { "安装包下载不完整" }
            }
            if (info.digest != null) {
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                check(info.digest == "sha256:$hex") { "安装包摘要不匹配" }
            }
            currentCoroutineContext().ensureActive()
            verify(file)
            file
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }
}

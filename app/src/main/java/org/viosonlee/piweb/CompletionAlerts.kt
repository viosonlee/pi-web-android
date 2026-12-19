package org.viosonlee.piweb

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.viosonlee.piweb.api.*

private const val CHANNEL = "session-completion"
private const val WATCH = "pi-web-completion"
private const val ENABLED = "enabled"
private fun Context.alerts() = getSharedPreferences(WATCH, Context.MODE_PRIVATE)
private fun Context.manager() = requireNotNull(getSystemService(NotificationManager::class.java))

private fun Context.allowed(): Boolean =
    (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        manager().areNotificationsEnabled() && manager().getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

@Composable
internal fun CompletionSetting() {
    val context = LocalContext.current
    val prefs = remember { context.alerts() }
    var enabled by remember { mutableStateOf(prefs.getBoolean(ENABLED, false) && context.allowed()) }
    var blocked by remember { mutableStateOf(!enabled && prefs.getBoolean(ENABLED, false)) }
    fun setEnabled(value: Boolean) {
        enabled = value && context.allowed()
        blocked = !enabled
        if (enabled) prefs.edit().putBoolean(ENABLED, true).apply()
        else prefs.edit().remove(ENABLED).apply()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { setEnabled(it) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { setEnabled(true) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("任务完成通知", style = MaterialTheme.typography.titleMedium)
                Text("在通知栏提醒本机参与的会话。后台检查可能延迟。", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = enabled, onCheckedChange = { value ->
                if (!value) {
                    enabled = false
                    blocked = false
                    prefs.edit().clear().apply()
                    WorkManager.getInstance(context).cancelAllWorkByTag(WATCH)
                    context.manager().cancelAll()
                } else if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else setEnabled(true)
            })
        }
        if (blocked) TextButton(onClick = {
            settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("前往系统设置允许通知") }
    }
}

/** Keep credentials and chat content out of WorkManager, intents and notifications. */
internal data class CompletionTarget(
    val server: String, val machine: String, val project: String, val workspace: String,
    val cwd: String, val session: String,
) {
    fun encode(): String = JSONObject().put("server", server).put("machine", machine).put("project", project)
        .put("workspace", workspace).put("cwd", cwd).put("session", session).toString()
    fun ref() = SessionInfo(session, cwd, null, "", "", 0, "", false)

    companion object {
        fun decode(value: String) = JSONObject(value).let {
            CompletionTarget(it.getString("server"), it.getString("machine"), it.getString("project"),
                it.getString("workspace"), it.getString("cwd"), it.getString("session"))
        }
    }
}

internal fun consumeCompletion(context: Context, intent: Intent): CompletionTarget? {
    val token = intent.getStringExtra(WATCH) ?: return null
    val key = "open:$token"
    val saved = context.alerts().getString(key, null) ?: return null
    context.alerts().edit().remove(key).apply()
    return CompletionTarget.decode(saved)
}

/** A swipe removes the one-use destination just like a tap. */
class DismissCompletionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = intent.getStringExtra(WATCH) ?: return
        context.alerts().edit().remove("open:$token").apply()
    }
}

internal class CompletionWatch(context: Context, private val target: CompletionTarget) {
    private val app = context.applicationContext
    private val prefs = app.alerts()
    private val key = "watch:${target.encode()}"

    fun start() {
        if (!prefs.getBoolean(ENABLED, false) || !app.allowed() || prefs.contains(key)) return
        val token = UUID.randomUUID().toString()
        prefs.edit().putString(key, token).apply()
        schedule(token, 20)
    }

    fun ended() {
        prefs.getString(key, null)?.let { schedule(it, 1) }
    }

    fun cancel() {
        val token = prefs.getString(key, null) ?: return
        prefs.edit().remove(key).remove(token).apply()
        WorkManager.getInstance(app).cancelUniqueWork(token)
    }

    private fun schedule(token: String, delay: Long) {
        prefs.edit().putString(token, target.encode()).apply()
        val work = OneTimeWorkRequestBuilder<CompletionWorker>()
            .setInputData(workDataOf(WATCH to token))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delay, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .addTag(WATCH).build()
        WorkManager.getInstance(app).enqueueUniqueWork(token, ExistingWorkPolicy.REPLACE, work)
    }
}

internal fun SessionStatusDetail.isIdleFor(id: String): Boolean =
    sessionId == id && !interventionRequired && !isStreaming && !isCompacting && !isBashRunning && pendingMessageCount == 0 &&
        queuedMessages.isEmpty() && pendingDialogs.isEmpty()

class CompletionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val token = inputData.getString(WATCH) ?: return Result.failure()
        val app = applicationContext
        val prefs = app.alerts()
        val saved = prefs.getString(token, null) ?: return Result.success()
        val target = CompletionTarget.decode(saved)
        val servers = app.getSharedPreferences("servers", Context.MODE_PRIVATE)
        fun current() = !isStopped && prefs.getBoolean(ENABLED, false) &&
            prefs.getString("watch:$saved", null) == token && app.allowed() &&
            servers.getString("baseUrl", null) == target.server
        fun forget(): Result {
            if (prefs.getString("watch:$saved", null) == token) prefs.edit().remove(token).remove("watch:$saved").apply()
            return Result.success()
        }
        if (isStopped) return Result.success()
        if (!current() || runAttemptCount >= 120) return forget()
        try {
            // Read the gateway and its credential together, even during a profile switch.
            val stored = servers.all
            if (stored["baseUrl"] != target.server) return forget()
            val cookie = SecureStore.decrypt((stored["cookie"] as? String).orEmpty())
            if (cookie.isBlank()) return forget()
            val client = PiWebClient(ServerProfile("", target.server, cookie)).forMachine(target.machine)
            val status = client.chatStatus(target.ref())
            if (!status.isIdleFor(target.session)) return Result.retry()
            if (!current()) return if (isStopped) Result.success() else forget()
            prefs.edit().putString("open:$token", saved).apply()
            app.showCompletion(token)
            return forget()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is PiWebException && (e.message?.startsWith("认证错误") == true ||
                    e.message?.startsWith("HTTP 404") == true)) return forget()
            return Result.retry()
        }
    }
}

internal fun Context.showCompletion(token: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    manager().createNotificationChannel(NotificationChannel(CHANNEL, "任务完成", NotificationManager.IMPORTANCE_DEFAULT))
    val launch = Intent(this, MainActivity::class.java).setData(Uri.parse("piweb-notice://task/$token"))
        .putExtra(WATCH, token).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val pending = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val dismiss = Intent(this, DismissCompletionReceiver::class.java).setData(launch.data).putExtra(WATCH, token)
    val delete = PendingIntent.getBroadcast(this, 0, dismiss, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_completion).setContentTitle("会话任务已结束")
        .setContentText("点按查看会话结果").setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(pending).setDeleteIntent(delete).setAutoCancel(true).build()
    manager().notify(token, 1, notification)
}

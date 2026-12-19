package org.viosonlee.piweb

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CompletionAlertsTest {
    @Test fun switchingGatewaysDiscardsOldWatchWithoutSendingCredentials() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        MockWebServer().use { server ->
            val target = CompletionTarget(server.url("/").toString(), "far", "p", "w", "/repo", "s")
            val prefs = app.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            app.getSharedPreferences("servers", Context.MODE_PRIVATE).edit()
                .putString("baseUrl", "https://different.test").putString("cookie", "pi_auth=other").commit()
            prefs.edit().putBoolean("enabled", true).putString("watch:${target.encode()}", "old")
                .putString("old", target.encode()).commit()
            server.enqueue(MockResponse().setResponseCode(403))
            val worker = TestListenableWorkerBuilder<CompletionWorker>(
                context = app, inputData = workDataOf("pi-web-completion" to "old"),
            ).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals(0, server.requestCount)
            assertFalse(prefs.contains("old"))
            assertEquals(0, manager.activeNotifications.size)
        }
    }

    @Test fun workerWaitsForQueueThenPostsExactlyOnceAndRoutesTap() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        MockWebServer().use { server ->
            val target = CompletionTarget(server.url("/").toString(), "far", "project", "work", "/repo x", "s")
            val prefs = app.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            val servers = app.getSharedPreferences("servers", Context.MODE_PRIVATE)
            servers.edit().putString("baseUrl", target.server).putString("cookie", "pi_auth=fixture").commit()
            val task = "task-1"
            prefs.edit().putBoolean("enabled", true).putString("watch:${target.encode()}", task)
                .putString(task, target.encode()).commit()
            fun worker() = TestListenableWorkerBuilder<CompletionWorker>(
                context = app, inputData = workDataOf("pi-web-completion" to task),
            ).build()
            server.enqueue(MockResponse().setBody("""{"sessionId":"s"}"""))
            server.enqueue(MockResponse().setBody("""{"sessionId":"s","isStreaming":false,"interventionRequired":true}"""))
            server.enqueue(MockResponse().setBody("""{"sessionId":"s","isStreaming":true}"""))
            server.enqueue(MockResponse().setBody("""{"sessionId":"s","isStreaming":false,"pendingMessageCount":1}"""))
            server.enqueue(MockResponse().setBody("""{"sessionId":"s","isStreaming":false,"pendingMessageCount":0}"""))
            repeat(4) {
                assertEquals(ListenableWorker.Result.retry(), worker().doWork())
                assertEquals(0, manager.activeNotifications.size)
            }
            assertEquals(ListenableWorker.Result.success(), worker().doWork())
            assertEquals(ListenableWorker.Result.success(), worker().doWork())
            val notice = manager.activeNotifications.single().notification
            assertEquals("session-completion", notice.channelId)
            val intent = shadowOf(notice.contentIntent).savedIntent
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            assertEquals(target, consumeCompletion(app, intent))
            assertNull(consumeCompletion(app, intent))
            assertEquals(5, server.requestCount)
            val request = server.takeRequest()
            assertEquals("/api/machines/far/sessions/s/status?cwd=%2Frepo+x", request.path)
            assertEquals("pi_auth=fixture", request.getHeader("Cookie"))
        }
    }
}

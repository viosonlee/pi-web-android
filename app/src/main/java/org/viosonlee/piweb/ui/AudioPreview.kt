package org.viosonlee.piweb.ui

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.viosonlee.piweb.api.WorkspaceAudioSource

internal data class AudioPreviewState(
    val prepared: Boolean = false,
    val failed: Boolean = false,
    val playing: Boolean = false,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
)

internal interface AudioPreviewPlayer : Closeable {
    val state: StateFlow<AudioPreviewState>
    fun playOrPause()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setForeground(foreground: Boolean)
}

/** Every MediaPlayer access is on its owning looper; close can unblock a pending read from any thread. */
internal class AndroidAudioPreviewPlayer(private val source: WorkspaceAudioSource) : AudioPreviewPlayer {
    private val closed = AtomicBoolean()
    private val foreground = AtomicBoolean(false)
    private val thread = HandlerThread("pi-web-audio").apply { start() }
    private val handler = Handler(thread.looper)
    private val mutable = MutableStateFlow(AudioPreviewState())
    override val state: StateFlow<AudioPreviewState> = mutable
    private var player: MediaPlayer? = null
    private var seeking: Long? = null
    private var queuedSeek: Long? = null
    private val progress = object : Runnable {
        override fun run() {
            if (closed.get() || !mutable.value.playing) return
            runCatching { publishPosition() }.onFailure { fail() }
            if (!closed.get() && mutable.value.playing) handler.postDelayed(this, 250)
        }
    }

    init {
        handler.post {
            if (closed.get()) return@post
            try {
                val mp = MediaPlayer()
                player = mp
                mp.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                mp.setOnPreparedListener {
                    if (!closed.get() && player === it) {
                        runCatching {
                            mutable.value = AudioPreviewState(prepared = true,
                                durationMs = it.duration.toLong().coerceAtLeast(0))
                        }.onFailure { fail() }
                    }
                }
                mp.setOnErrorListener { failed, _, _ ->
                    if (!closed.get() && player === failed) fail()
                    true
                }
                mp.setOnCompletionListener {
                    if (!closed.get() && player === it && mutable.value.prepared) {
                        handler.removeCallbacks(progress)
                        mutable.value = mutable.value.copy(playing = false,
                            positionMs = seeking ?: mutable.value.durationMs)
                    }
                }
                mp.setOnSeekCompleteListener {
                    if (!closed.get() && player === it && mutable.value.prepared) {
                        val latest = queuedSeek
                        queuedSeek = null
                        seeking = null
                        runCatching {
                            if (latest != null) beginSeek(latest) else publishPosition()
                        }.onFailure { fail() }
                    }
                }
                mp.setDataSource(object : MediaDataSource() {
                    override fun getSize() = source.size()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) =
                        source.readAt(position, buffer, offset, size)
                    override fun close() = source.close()
                })
                if (!closed.get()) mp.prepareAsync()
            } catch (_: Exception) {
                if (!closed.get()) fail()
            }
        }
    }

    override fun playOrPause() = command { mp ->
        if (mutable.value.playing) pause(mp)
        else if (foreground.get()) {
            mp.start()
            mutable.value = mutable.value.copy(playing = true)
            handler.removeCallbacks(progress)
            handler.post(progress)
        }
    }

    override fun pause() = command { mp -> if (mutable.value.playing) pause(mp) }

    override fun seekTo(positionMs: Long) = command {
        val duration = mutable.value.durationMs
        if (duration <= 0L) return@command
        val target = positionMs.coerceIn(0, duration)
        if (seeking != null) {
            queuedSeek = target
            mutable.value = mutable.value.copy(positionMs = target)
        } else beginSeek(target)
    }

    override fun setForeground(foreground: Boolean) {
        this.foreground.set(foreground)
        if (!foreground) pause()
    }

    private fun command(action: (MediaPlayer) -> Unit) {
        if (!closed.get()) handler.post {
            val mp = player
            if (!closed.get() && mp != null && mutable.value.prepared) {
                runCatching { action(mp) }.onFailure { fail() }
            }
        }
    }

    private fun beginSeek(target: Long) {
        val mp = player ?: return
        seeking = target
        mutable.value = mutable.value.copy(positionMs = target)
        mp.seekTo(target, MediaPlayer.SEEK_CLOSEST)
    }

    private fun pause(mp: MediaPlayer) {
        mp.pause()
        handler.removeCallbacks(progress)
        mutable.value = mutable.value.copy(playing = false)
        publishPosition()
    }

    private fun publishPosition() {
        val mp = player ?: return
        val now = mutable.value
        val position = queuedSeek ?: seeking ?: mp.currentPosition.toLong()
        mutable.value = now.copy(positionMs = position.coerceIn(0, now.durationMs))
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progress)
        val old = player
        player = null
        seeking = null
        queuedSeek = null
        runCatching { old?.release() }
    }

    private fun fail() {
        source.close()
        releasePlayer()
        if (!closed.get()) mutable.value = AudioPreviewState(failed = true)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        source.close()
        handler.post {
            releasePlayer()
            thread.quitSafely()
        }
    }
}

private class PreviewLease(val player: AudioPreviewPlayer) {
    private val closed = AtomicBoolean()
    fun close() {
        if (closed.compareAndSet(false, true)) player.close()
    }
}

@Composable
internal fun WorkspaceAudioPreview(
    openPlayer: suspend () -> AudioPreviewPlayer,
    downloadEnabled: Boolean,
    onDownload: () -> Unit,
) {
    var lease by remember { mutableStateOf<PreviewLease?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var retry by remember { mutableStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(retry) {
        loadFailed = false
        scrub = null
        var created: PreviewLease? = null
        try {
            created = PreviewLease(openPlayer())
            ensureActive()
            created.player.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            lease = created
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        } finally {
            created?.close()
            if (lease === created) lease = null
        }
    }
    val owned = lease
    DisposableEffect(owned) { onDispose { owned?.close() } }
    val current = owned?.player
    DisposableEffect(lifecycle, current) {
        val observer = LifecycleEventObserver { _, _ ->
            current?.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val state = current?.state?.collectAsState()?.value ?: AudioPreviewState()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("音频预览", style = MaterialTheme.typography.titleMedium)
        when {
            loadFailed || state.failed -> {
                Text("无法预览音频，可下载到设备后播放。", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { retry++ }) { Text("重试预览") }
            }
            !state.prepared -> Text("正在读取音频…")
            else -> {
                val duration = state.durationMs
                val seekable = duration > 0
                Slider(
                    value = (scrub ?: state.positionMs.toFloat()).coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                    onValueChange = { scrub = it },
                    onValueChangeFinished = {
                        scrub?.let { current?.seekTo(it.toLong()) }
                        scrub = null
                    },
                    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                    enabled = seekable,
                    modifier = Modifier.semantics { contentDescription = "音频播放进度" },
                )
                Text("${audioClock((scrub?.toLong() ?: state.positionMs))} / ${audioClock(duration)}")
                Row {
                    TextButton(onClick = { current?.playOrPause() }) {
                        Text(if (state.playing) "暂停" else "播放")
                    }
                }
            }
        }
        TextButton(enabled = downloadEnabled, onClick = {
            current?.pause()
            onDownload()
        }) { Text("下载到设备") }
    }
}

private fun audioClock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

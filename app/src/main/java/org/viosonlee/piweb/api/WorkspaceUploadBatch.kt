package org.viosonlee.piweb.api

import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class WorkspaceUploadSource(val name: String, val size: Long?, val open: () -> InputStream)

internal enum class WorkspaceUploadState { QUEUED, SENDING, SAVED, REJECTED, UNCONFIRMED, NOT_STARTED }

internal data class WorkspaceUploadRow(
    val name: String,
    val state: WorkspaceUploadState,
    val progress: WorkspaceUploadProgress,
    val detail: String? = null,
    val savedPath: String? = null,
)

internal fun uploadBatchDestinations(directory: String, names: List<String>): List<String> {
    require(names.isNotEmpty()) { "请选择文件" }
    val paths = names.map { uploadDestination(directory, it) }
    require(paths.distinct().size == paths.size) { "这批文件的目标名称重复，请改名" }
    return paths
}

internal class WorkspaceUploadBatch(
    private val client: PiWebClient,
    private val projectId: String,
    private val workspaceId: String,
    private val directory: String,
    sources: List<WorkspaceUploadSource>,
    private val createDirs: Boolean = false,
    private val overwrite: Boolean = false,
) {
    init { uploadBatchDestinations(directory, sources.map { it.name }) }
    private val selected = sources.toList()
    private val mutableRows = MutableStateFlow(selected.map {
        WorkspaceUploadRow(it.name, WorkspaceUploadState.QUEUED, WorkspaceUploadProgress(0, it.size))
    })
    val rows: kotlinx.coroutines.flow.StateFlow<List<WorkspaceUploadRow>> get() = mutableRows

    private fun change(index: Int, transform: (WorkspaceUploadRow) -> WorkspaceUploadRow) {
        mutableRows.update { list -> list.toMutableList().also { it[index] = transform(list[index]) } }
    }

    suspend fun run() {
        check(started.compareAndSet(false, true)) { "A batch cannot be replayed" }
        var current: Int? = null
        try {
            for ((index, source) in selected.withIndex()) {
                currentCoroutineContext().ensureActive()
                current = index
                change(index) { it.copy(state = WorkspaceUploadState.SENDING) }
                try {
                    val savedPath = client.uploadWorkspaceFile(
                        projectId, workspaceId, directory, source.name, source.size, createDirs, overwrite, source.open,
                    ) { progress ->
                        change(index) { row ->
                            if (row.state == WorkspaceUploadState.SENDING) row.copy(progress = progress) else row
                        }
                    }
                    change(index) { it.copy(state = WorkspaceUploadState.SAVED, savedPath = savedPath) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PiWebException) {
                    change(index) { it.copy(state = WorkspaceUploadState.REJECTED, detail = e.message) }
                } catch (_: Exception) {
                    change(index) { it.copy(state = WorkspaceUploadState.UNCONFIRMED, detail = "请刷新原目录核对") }
                }
                current = null
            }
        } catch (e: CancellationException) {
            current?.let { index ->
                change(index) { row ->
                    if (row.state == WorkspaceUploadState.SENDING) row.copy(
                        state = WorkspaceUploadState.UNCONFIRMED, detail = "已取消请求，请刷新原目录核对",
                    ) else row
                }
            }
            mutableRows.update { list ->
                list.map { if (it.state == WorkspaceUploadState.QUEUED) it.copy(state = WorkspaceUploadState.NOT_STARTED) else it }
            }
            throw e
        }
    }

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)
}

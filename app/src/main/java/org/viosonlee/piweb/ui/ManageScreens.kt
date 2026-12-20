package org.viosonlee.piweb.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.viosonlee.piweb.api.AuthProviderInfo
import org.viosonlee.piweb.api.ConfigInfo
import org.viosonlee.piweb.api.MachineInfo
import org.viosonlee.piweb.api.NoticesInfo
import org.viosonlee.piweb.api.OAuthFlowInfo
import org.viosonlee.piweb.api.PackagesInfo
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.PluginsInfo
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerStatusInfo
import org.viosonlee.piweb.api.addMachine
import org.viosonlee.piweb.api.addProject
import org.viosonlee.piweb.api.authProviders
import org.viosonlee.piweb.api.cancelOAuthFlow
import org.viosonlee.piweb.api.closeProject
import org.viosonlee.piweb.api.config
import org.viosonlee.piweb.api.deleteMachine
import org.viosonlee.piweb.api.dismissNotice
import org.viosonlee.piweb.api.installPackage
import org.viosonlee.piweb.api.logoutProvider
import org.viosonlee.piweb.api.machineHealth
import org.viosonlee.piweb.api.machineRuntimeRaw
import org.viosonlee.piweb.api.machineStatusRaw
import org.viosonlee.piweb.api.machines
import org.viosonlee.piweb.api.notices
import org.viosonlee.piweb.api.oauthFlow
import org.viosonlee.piweb.api.packages
import org.viosonlee.piweb.api.plugins
import org.viosonlee.piweb.api.projectDirectories
import org.viosonlee.piweb.api.removePackage
import org.viosonlee.piweb.api.renameMachine
import org.viosonlee.piweb.api.respondOAuthFlow
import org.viosonlee.piweb.api.serverRuntimeRaw
import org.viosonlee.piweb.api.serverStatus
import org.viosonlee.piweb.api.startApiKeyLogin
import org.viosonlee.piweb.api.startOAuthLogin
import org.viosonlee.piweb.api.updateConfig
import org.viosonlee.piweb.api.updatePackage

// 管理画面。サーバー状態・マシン・プロジェクト・プラグイン・パッケージ・
// 設定・プロバイダ認証・通知をサブページで切り替える。

private enum class ManagePage(val title: String) {
    MENU("管理"),
    STATUS("服务器状态"),
    MACHINES("远程机器"),
    PROJECTS("项目管理"),
    PLUGINS("插件"),
    PACKAGES("Pi 包"),
    CONFIG("设置"),
    AUTH("模型供应商认证"),
    NOTICES("服务器通知"),
}

@Composable
fun ManageScreen(client: PiWebClient, projectClient: PiWebClient = client, onBack: () -> Unit) {
    var page by remember(client, projectClient) { mutableStateOf(ManagePage.MENU) }
    var gateway by remember(client, projectClient) { mutableStateOf(false) }
    val target = if (gateway) client else projectClient
    androidx.activity.compose.BackHandler(enabled = page != ManagePage.MENU) { page = ManagePage.MENU }
    when (page) {
        ManagePage.MENU -> Column(
            modifier = Modifier.fillMaxSize().padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MobileHeader("管理", back = onBack)
            if (projectClient.defaultMachineId != client.defaultMachineId) {
                Text("管理目标 · ${target.defaultMachineId}", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { gateway = !gateway }) {
                    Text(if (gateway) "管理当前机器" else "管理网关本机")
                }
                Text("远程机器列表由网关管理。其他操作应用于所选目标。", fontSize = 12.sp)
            }
            for (entry in ManagePage.entries) {
                if (entry == ManagePage.MENU) continue
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { page = entry },
                ) {
                    Text(entry.title, modifier = Modifier.padding(16.dp), fontSize = 16.sp)
                }
            }
        }
        ManagePage.STATUS -> StatusPage(target) { page = ManagePage.MENU }
        ManagePage.MACHINES -> MachinesPage(client) { page = ManagePage.MENU }
        ManagePage.PROJECTS -> ProjectsManagePage(target) { page = ManagePage.MENU }
        ManagePage.PLUGINS -> PluginsPage(target) { page = ManagePage.MENU }
        ManagePage.PACKAGES -> PackagesPage(target) { page = ManagePage.MENU }
        ManagePage.CONFIG -> ConfigPage(target) { page = ManagePage.MENU }
        ManagePage.AUTH -> AuthPage(target) { page = ManagePage.MENU }
        ManagePage.NOTICES -> NoticesPage(target) { page = ManagePage.MENU }
    }
}

@Composable
private fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    onReload: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        MobileHeader(title, back = onBack) {
            if (onReload != null) ReloadButton(reload = onReload)
        }
        content()
    }
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun ErrorText(error: String?) {
    if (error != null) {
        Text("错误：$error", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("执行") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun KeyValueRow(key: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(key, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

// ---- サーバー状態 ----

@Composable
private fun StatusPage(client: PiWebClient, onBack: () -> Unit) {
    var reload by remember(client) { mutableStateOf(0) }
    var loading by remember(client) { mutableStateOf(true) }
    var error by remember(client) { mutableStateOf<String?>(null) }
    var status by remember(client) { mutableStateOf<ServerStatusInfo?>(null) }
    var runtimeRaw by remember(client) { mutableStateOf<String?>(null) }
    var machineRaw by remember(client) { mutableStateOf<String?>(null) }

    val request = reload
    LaunchedEffect(client, request) {
        if (reload != request) return@LaunchedEffect
        loading = true
        error = null
        status = null
        runtimeRaw = null
        machineRaw = null
        try {
            val current = client.serverStatus(refresh = request > 0)
            ensureActive()
            if (reload != request) return@LaunchedEffect
            status = current
            loading = false
            val runtime = readOptionalDiagnostics {
                if (client.defaultMachineId == "local") client.serverRuntimeRaw().toString(2)
                else client.machineRuntimeRaw(client.defaultMachineId, request > 0).toString(2)
            }
            ensureActive()
            if (reload != request) return@LaunchedEffect
            runtimeRaw = runtime
            val machine = readOptionalDiagnostics { client.machineStatusRaw().toString(2) }
            ensureActive()
            if (reload != request) return@LaunchedEffect
            machineRaw = machine
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            if (reload != request) return@LaunchedEffect
            error = e.message ?: "无法读取服务器状态"
        }
        if (reload == request) loading = false
    }

    PageScaffold("服务器状态", onBack, onReload = {
        reload++
        loading = true
        error = null
    }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val current = status
                item {
                    RawSourceClipboardAction(
                        runtimeDiagnosticsSummary(current, client.defaultMachineId != "local"),
                        "复制诊断摘要",
                        "诊断摘要过长，无法复制",
                    )
                }
                if (current != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                KeyValueRow("包", current.packageName)
                                KeyValueRow("生成时间", current.generatedAt)
                                KeyValueRow("最新版本", current.latestVersion)
                                KeyValueRow("更新状态", serverReleaseLabel(current))
                                KeyValueRow("检查时间", current.releaseCheckedAt.takeUnless { current.releaseSkipped })
                                if (hasKnownPiVersionDrift(current)) Text("Web 和 Session daemon 使用不同的 Pi 版本")
                                KeyValueRow("版本检查错误", current.releaseError)
                            }
                        }
                    }
                    for (component in listOfNotNull(current.web, current.sessiond)) {
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    SingleTitle(component.label)
                                    KeyValueRow("组件", component.component)
                                    KeyValueRow("运行版本", component.runtimeVersion)
                                    KeyValueRow("已安装版本", component.installedVersion)
                                    KeyValueRow("Pi 版本", component.piVersion)
                                    KeyValueRow("状态", serverComponentHealth(component))
                                    KeyValueRow("安装方式", serverInstallLabel(component.installation))
                                    KeyValueRow("错误", component.error)
                                }
                            }
                        }
                    }
                    items(current.messages) { (severity, title, body) ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                SingleTitle("[$severity] $title")
                                Text(body, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (runtimeRaw != null) {
                    item {
                        Text("runtime", fontWeight = FontWeight.Bold)
                        Text(runtimeRaw ?: "", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                if (machineRaw != null) {
                    item {
                        Text("machine status", fontWeight = FontWeight.Bold)
                        Text(machineRaw ?: "", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

private suspend fun readOptionalDiagnostics(read: suspend () -> String): String? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

// ---- リモートマシン ----

@Composable
private fun MachinesPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val machines = remember { mutableStateListOf<MachineInfo>() }
    val healthResults = remember { mutableStateListOf<String>() }
    var newName by remember { mutableStateOf("") }
    var newBaseUrl by remember { mutableStateOf("") }
    var newToken by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MachineInfo?>(null) }
    var renameTarget by remember { mutableStateOf<MachineInfo?>(null) }
    var renameText by remember { mutableStateOf("") }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            machines.clear()
            machines += client.machines()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    fun runAction(action: suspend () -> Unit) {
        scope.launch {
            runCatching { action() }
                .onSuccess { reload++ }
                .onFailure { error = it.message }
        }
    }

    PageScaffold("远程机器", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(machines) { machine ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            SingleTitle(machine.name)
                            KeyValueRow("ID", machine.id)
                            KeyValueRow("種別", machine.kind)
                            KeyValueRow("URL", machine.baseUrl)
                            KeyValueRow("状态", machine.status)
                            KeyValueRow("状态消息", machine.statusMessage)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { client.machineHealth(machine.id) }
                                            .onSuccess {
                                                healthResults.add(
                                                    0,
                                                    "${machine.name}: ok=${it.ok} " +
                                                        "status=${it.status ?: "-"} " +
                                                        (it.error ?: ""),
                                                )
                                            }
                                            .onFailure { error = it.message }
                                    }
                                }) { Text("健康检查") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { client.machineRuntimeRaw(machine.id, true) }
                                            .onSuccess {
                                                healthResults.add(0, "${machine.name} runtime: $it")
                                            }
                                            .onFailure { error = it.message }
                                    }
                                }) { Text("runtime") }
                                if (machine.id != "local") {
                                    OutlinedButton(onClick = {
                                        renameTarget = machine
                                        renameText = machine.name
                                    }) { Text("改名") }
                                    OutlinedButton(onClick = { deleteTarget = machine }) {
                                        Text("删除")
                                    }
                                }
                            }
                        }
                    }
                }
                items(healthResults) { result ->
                    Text(result, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("添加机器", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("名称") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newBaseUrl, onValueChange = { newBaseUrl = it },
                        label = { Text("基础 URL") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newToken, onValueChange = { newToken = it },
                        label = { Text("令牌（可选）") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Button(
                        enabled = newName.isNotBlank() && newBaseUrl.isNotBlank(),
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = {
                            runAction {
                                client.addMachine(newName.trim(), newBaseUrl.trim(), newToken)
                                newName = ""
                                newBaseUrl = ""
                                newToken = ""
                            }
                        },
                    ) { Text("添加") }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "删除机器",
            body = "删除 ${target.name}？",
            onConfirm = {
                deleteTarget = null
                runAction { client.deleteMachine(target.id) }
            },
            onDismiss = { deleteTarget = null },
        )
    }
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("机器改名") },
            text = {
                OutlinedTextField(
                    value = renameText, onValueChange = { renameText = it },
                    label = { Text("新名称") }, singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renameTarget = null
                    runAction { client.renameMachine(target.id, renameText.trim()) }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            },
        )
    }
}

// ---- プロジェクト管理 ----

@Composable
private fun ProjectsManagePage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val projects = remember { mutableStateListOf<Project>() }
    val suggestions = remember { mutableStateListOf<String>() }
    var newPath by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var createDir by remember { mutableStateOf(false) }
    var closeTarget by remember { mutableStateOf<Project?>(null) }
    var settingsProject by remember(client) { mutableStateOf<Project?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            projects.clear()
            projects += client.projects()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    PageScaffold("项目管理", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(projects) { project ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            SingleTitle(project.name)
                            Text(project.path, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { settingsProject = project }) { Text("设置") }
                                OutlinedButton(onClick = { closeTarget = project }) {
                                    Text("关闭")
                                }
                            }
                        }
                    }
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("添加项目", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = newPath, onValueChange = { newPath = it },
                        label = { Text("路径") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                runCatching { client.projectDirectories(newPath, client.defaultMachineId) }
                                    .onSuccess {
                                        suggestions.clear()
                                        suggestions += it
                                    }
                                    .onFailure { error = it.message }
                            }
                        }) { Text("查询目录") }
                        Checkbox(checked = createDir, onCheckedChange = { createDir = it })
                        Text("不存在则创建", fontSize = 13.sp)
                    }
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("名称（可选）") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Button(
                        enabled = newPath.isNotBlank(),
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = {
                            scope.launch {
                                runCatching {
                                    client.addProject(newPath.trim(), newName, createDir)
                                }.onSuccess {
                                    newPath = ""
                                    newName = ""
                                    reload++
                                }.onFailure { error = it.message }
                            }
                        },
                    ) { Text("添加") }
                }
                items(suggestions) { suggestion ->
                    Text(
                        suggestion,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { newPath = suggestion }
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }

    settingsProject?.let { project ->
        androidx.compose.runtime.key(client, project.id) {
            ProjectSettingsDialog(client, project, onSaved = { reload++ }, onDismiss = { settingsProject = null })
        }
    }
    closeTarget?.let { target ->
        ConfirmDialog(
            title = "关闭项目",
            body = "关闭 ${target.name}？文件不会被删除。",
            onConfirm = {
                closeTarget = null
                scope.launch {
                    runCatching { client.closeProject(target.id) }
                        .onSuccess { reload++ }
                        .onFailure { error = it.message }
                }
            },
            onDismiss = { closeTarget = null },
        )
    }
}

// ---- プラグイン ----

@Composable
private fun PluginsPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<PluginsInfo?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            info = client.plugins()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    var pending by remember(client) { mutableStateOf(false) }
    fun togglePlugin(pluginId: String, enabled: Boolean) {
        if (pending) return
        pending = true
        error = null
        scope.launch {
            runCatching {
                val current = client.config()
                val pluginsObject = current.config.optJSONObject("plugins") ?: JSONObject()
                val entry = pluginsObject.optJSONObject(pluginId) ?: JSONObject()
                entry.put("enabled", enabled)
                pluginsObject.put(pluginId, entry)
                client.updateConfig(JSONObject().put("plugins", pluginsObject), emptyList())
            }.onSuccess { reload++ }
                .onFailure { error = it.message }
            pending = false
        }
    }

    PageScaffold("插件 · ${client.defaultMachineId}", onBack, onReload = { if (!pending) reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    item {
                        KeyValueRow("运行状态", current.runtimeStatus)
                        KeyValueRow("runtime 消息", current.runtimeMessage)
                        if (current.restartRequired) {
                            Text(
                                "需要重启",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    items(current.diagnostics) { diagnostic ->
                        Text(diagnostic, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    items(current.plugins) { plugin ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        SingleTitle(plugin.id)
                                        Text(
                                            "${plugin.scope} · ${plugin.source}",
                                            fontSize = 12.sp,
                                        )
                                    }
                                    Switch(
                                        checked = plugin.enabled,
                                        enabled = !pending && !plugin.required,
                                        onCheckedChange = { togglePlugin(plugin.id, it) },
                                    )
                                }
                                KeyValueRow("服务器状态", plugin.serverState)
                                KeyValueRow("消息", plugin.serverMessage)
                                if (plugin.conflict) {
                                    Text(
                                        "ID 冲突",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                if (!plugin.discovered) {
                                    Text("未发现（只有旧快照）", fontSize = 12.sp)
                                }
                                if (plugin.restartRequired) {
                                    Text("需要重启", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Pi パッケージ ----

@Composable
private fun PackagesPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<PackagesInfo?>(null) }
    var newSource by remember { mutableStateOf("") }
    var removeTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            info = client.packages()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    fun runAction(action: suspend () -> PackagesInfo) {
        scope.launch {
            busy = true
            runCatching { action() }
                .onSuccess { info = it }
                .onFailure { error = it.message }
            busy = false
        }
    }

    PageScaffold("Pi 包", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (busy) Text("运行中…", fontSize = 13.sp)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newSource, onValueChange = { newSource = it },
                            label = { Text("安装来源（npm: / git: / 路径）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = newSource.isNotBlank() && !busy,
                            onClick = {
                                val source = newSource.trim()
                                newSource = ""
                                runAction { client.installPackage(source) }
                            },
                        ) { Text("導入") }
                    }
                    OutlinedButton(
                        enabled = !busy,
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = { runAction { client.updatePackage(null) } },
                    ) { Text("全部更新") }
                }
                if (current != null) {
                    items(current.packages) { pkg ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                SingleTitle(pkg.source)
                                KeyValueRow("作用域", pkg.scope)
                                KeyValueRow("導入先", pkg.installedPath)
                                if (pkg.filtered) Text("有过滤", fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            runAction { client.updatePackage(pkg.source) }
                                        },
                                    ) { Text("刷新") }
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = { removeTarget = pkg.source to pkg.scope },
                                    ) { Text("删除") }
                                }
                            }
                        }
                    }
                    if (current.suggestions.isNotEmpty()) {
                        item {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text("已知包", fontWeight = FontWeight.Bold)
                        }
                        items(current.suggestions) { suggestion ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    SingleTitle(suggestion.label)
                                    Text(suggestion.description, fontSize = 13.sp)
                                    Text(
                                        suggestion.source,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            runAction { client.installPackage(suggestion.source) }
                                        },
                                    ) { Text("導入") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    removeTarget?.let { (source, scopeName) ->
        ConfirmDialog(
            title = "删除包",
            body = "删除 $source？",
            onConfirm = {
                removeTarget = null
                runAction { client.removePackage(source, scopeName) }
            },
            onDismiss = { removeTarget = null },
        )
    }
}

// ---- 設定 ----

/** 文字列入力を JSON 値として解釈する。解釈できなければ文字列のまま。 */
private fun parseConfigValue(text: String): Any {
    val trimmed = text.trim()
    return when {
        trimmed == "true" -> true
        trimmed == "false" -> false
        trimmed.startsWith("{") -> runCatching { JSONObject(trimmed) }.getOrElse { trimmed }
        trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrElse { trimmed }
        trimmed.toLongOrNull() != null -> trimmed.toLong()
        trimmed.toDoubleOrNull() != null -> trimmed.toDouble()
        else -> trimmed
    }
}

private fun configValueText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is String -> value
    else -> value.toString()
}

@Composable
private fun ConfigPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<ConfigInfo?>(null) }
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            info = client.config()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    fun saveEntry(key: String, text: String) {
        scope.launch {
            runCatching {
                client.updateConfig(
                    JSONObject().put(key, parseConfigValue(text)),
                    emptyList(),
                )
            }.onSuccess { info = it }
                .onFailure { error = it.message }
        }
    }

    fun unsetEntry(key: String) {
        scope.launch {
            runCatching { client.updateConfig(null, listOf("/" + key.replace("~", "~0").replace("/", "~1"))) }
                .onSuccess { info = it }
                .onFailure { error = it.message }
        }
    }

    PageScaffold("设置", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    item {
                        KeyValueRow("配置文件", current.path)
                        KeyValueRow("存在", if (current.exists) "有" else "无")
                        val overrides = current.envOverrides
                        if (overrides != null) {
                            val active = overrides.keys().asSequence()
                                .filter { overrides.optBoolean(it) }
                                .toList()
                            if (active.isNotEmpty()) {
                                Text(
                                    "环境变量覆盖中：${active.joinToString(", ")}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Text(
                            "值按 JSON 解析（字符串原样）。",
                            fontSize = 12.sp,
                        )
                    }
                    val keys = current.config.keys().asSequence().sorted().toList()
                    items(keys) { key ->
                        ConfigEntryRow(
                            keyName = key,
                            initialValue = configValueText(current.config.opt(key)),
                            effectiveValue = configValueText(current.effectiveConfig.opt(key)),
                            onSave = { saveEntry(key, it) },
                            onUnset = { unsetEntry(key) },
                        )
                    }
                    item {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("添加键", fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = newKey, onValueChange = { newKey = it },
                            label = { Text("键") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                        OutlinedTextField(
                            value = newValue, onValueChange = { newValue = it },
                            label = { Text("值") },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                        Button(
                            enabled = newKey.isNotBlank(),
                            modifier = Modifier.padding(top = 8.dp),
                            onClick = {
                                saveEntry(newKey.trim(), newValue)
                                newKey = ""
                                newValue = ""
                            },
                        ) { Text("添加") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigEntryRow(
    keyName: String,
    initialValue: String,
    effectiveValue: String,
    onSave: (String) -> Unit,
    onUnset: () -> Unit,
) {
    var text by remember(keyName, initialValue) { mutableStateOf(initialValue) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(keyName, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            if (effectiveValue != initialValue) {
                Text("有效值: $effectiveValue", fontSize = 12.sp)
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Button(onClick = { onSave(text) }) { Text("保存") }
                OutlinedButton(onClick = onUnset) { Text("删除") }
            }
        }
    }
}

// ---- モデルプロバイダ認証 ----

@Composable
private fun AuthPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val providers = remember { mutableStateListOf<AuthProviderInfo>() }
    var flow by remember(client) { mutableStateOf<OAuthFlowInfo?>(null) }
    var draft by remember(client) { mutableStateOf(AuthPromptDraft()) }
    var logoutTarget by remember { mutableStateOf<AuthProviderInfo?>(null) }
    val requests = remember(client) { AuthFlowRequests() }
    var pending by remember(client) { mutableStateOf<AuthFlowRequests.Operation?>(null) }
    var operationEpoch by remember(client) { mutableStateOf(0L) }

    LaunchedEffect(client, reload) {
        loading = true
        try {
            val nextProviders = client.authProviders()
            providers.clear()
            providers += nextProviders
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        } finally {
            loading = false
        }
    }

    fun publish(next: OAuthFlowInfo?) {
        val prompt = next?.takeIf { it.status == "running" }?.let { f ->
            f.promptRequestId?.let { AuthPromptIdentity(f.flowId, it) }
        }
        draft = draft.forPrompt(prompt)
        flow = next
        if (next != null && next.status != "running") reload++
    }

    fun runOperation(
        operation: AuthFlowRequests.Operation,
        expectedFlowId: String? = null,
        failedDraft: AuthPromptDraft? = null,
        request: suspend () -> OAuthFlowInfo,
    ) {
        val ticket = requests.begin(operation)
        operationEpoch = ticket
        pending = operation
        error = null
        scope.launch {
            try {
                val next = request()
                check(expectedFlowId == null || next.flowId == expectedFlowId) {
                    "服务器返回了不匹配的认证会话"
                }
                if (requests.finish(ticket)) {
                    pending = null
                    publish(next)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requests.finish(ticket)) {
                    pending = null
                    error = e.message
                    failedDraft?.let { submitted ->
                        submitted.identity?.let { identity -> draft = draft.restore(identity, submitted.text) }
                    }
                }
            }
        }
    }

    // 操作中はポーリングせず、切替直前の応答・エラーも世代で破棄する。
    val activeFlow = flow
    LaunchedEffect(client, activeFlow?.flowId, activeFlow?.status, pending, operationEpoch) {
        if (activeFlow != null && activeFlow.status == "running" && pending == null) {
            while (true) {
                delay(2000)
                val ticket = requests.pollTicket() ?: break
                try {
                    val next = client.oauthFlow(activeFlow.flowId)
                    if (!requests.acceptsPoll(ticket) || flow?.flowId != activeFlow.flowId) break
                    check(next.flowId == activeFlow.flowId) { "服务器返回了不匹配的认证会话" }
                    publish(next)
                    if (next.status != "running") break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!requests.acceptsPoll(ticket) || flow?.flowId != activeFlow.flowId) break
                    error = e.message
                }
            }
        }
    }

    fun startLogin(provider: AuthProviderInfo) {
        publish(null)
        runOperation(AuthFlowRequests.Operation.START) {
            if (provider.authType == "api_key" || provider.loginFlow == "interactive") {
                client.startApiKeyLogin(provider.id)
            } else {
                client.startOAuthLogin(provider.id)
            }
        }
    }

    PageScaffold("模型供应商认证", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val currentFlow = flow
                if (currentFlow != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "${currentFlow.providerName}: ${currentFlow.status}",
                                    fontWeight = FontWeight.Bold,
                                )
                                currentFlow.error?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                                }
                                currentFlow.authInstructions?.let { Text(it, fontSize = 13.sp) }
                                currentFlow.deviceUserCode?.let {
                                    Text(
                                        "设备代码：$it",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 16.sp,
                                    )
                                }
                                currentFlow.authUrl?.let { url ->
                                    Text(url, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    Button(
                                        modifier = Modifier.padding(top = 8.dp),
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                                                )
                                            }.onFailure { error = it.message }
                                        },
                                    ) { Text("在浏览器打开") }
                                }
                                for (line in currentFlow.progress) {
                                    Text(line, fontSize = 12.sp)
                                }
                                if (currentFlow.status == "running" && currentFlow.promptRequestId != null) {
                                    val identity = AuthPromptIdentity(currentFlow.flowId, currentFlow.promptRequestId)
                                    Text(currentFlow.promptMessage ?: "", fontSize = 13.sp)
                                    OutlinedTextField(
                                        value = draft.takeIf { it.identity == identity }?.text.orEmpty(),
                                        onValueChange = { draft = draft.edit(identity, it) },
                                        enabled = pending == null,
                                        label = {
                                            Text(currentFlow.promptPlaceholder ?: "输入")
                                        },
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    )
                                    Button(
                                        modifier = Modifier.padding(top = 8.dp),
                                        enabled = pending == null && draft.identity == identity && draft.text.isNotBlank(),
                                        onClick = {
                                            if (requests.pending == null && draft.identity == identity) {
                                                val submitted = draft
                                                draft = draft.edit(identity, "")
                                                runOperation(AuthFlowRequests.Operation.RESPOND, identity.flowId, submitted) {
                                                    client.respondOAuthFlow(identity.flowId, identity.requestId, submitted.text)
                                                }
                                            }
                                        },
                                    ) { Text("发送") }
                                }
                                if (currentFlow.status == "running" && currentFlow.selectRequestId != null) {
                                    Text(currentFlow.selectMessage ?: "", fontSize = 13.sp)
                                    for ((value, label) in currentFlow.selectOptions) {
                                        OutlinedButton(
                                            modifier = Modifier.padding(top = 4.dp),
                                            enabled = pending == null,
                                            onClick = {
                                                val requestId = currentFlow.selectRequestId
                                                if (requests.pending == null && flow?.flowId == currentFlow.flowId &&
                                                    flow?.selectRequestId == requestId && flow?.status == "running") {
                                                    runOperation(AuthFlowRequests.Operation.RESPOND, currentFlow.flowId) {
                                                        client.respondOAuthFlow(currentFlow.flowId, requestId, value)
                                                    }
                                                }
                                            },
                                        ) { Text(label.ifBlank { value }) }
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 8.dp),
                                ) {
                                    if (currentFlow.status == "running") {
                                        OutlinedButton(
                                            enabled = pending != AuthFlowRequests.Operation.CANCEL,
                                            onClick = {
                                                if (flow?.flowId == currentFlow.flowId && flow?.status == "running" &&
                                                    requests.pending != AuthFlowRequests.Operation.CANCEL) {
                                                    draft = draft.copy(text = "")
                                                    runOperation(AuthFlowRequests.Operation.CANCEL, currentFlow.flowId) {
                                                        client.cancelOAuthFlow(currentFlow.flowId)
                                                    }
                                                }
                                            },
                                        ) { Text("取消") }
                                    } else {
                                        OutlinedButton(onClick = {
                                            requests.invalidate()
                                            pending = null
                                            publish(null)
                                        }) {
                                            Text("关闭")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                items(providers) { provider ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    SingleTitle(provider.name)
                                    Text(
                                        "${provider.id} · ${provider.authType}",
                                        fontSize = 12.sp,
                                    )
                                }
                                Text(
                                    if (provider.configured) "已设置" else "未設定",
                                    fontSize = 13.sp,
                                    color = if (provider.configured) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                            KeyValueRow("取得元", provider.source)
                            KeyValueRow("标签", provider.label)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 8.dp),
                            ) {
                                Button(onClick = { startLogin(provider) }) { Text("登录") }
                                if (provider.configured) {
                                    OutlinedButton(onClick = { logoutTarget = provider }) {
                                        Text("登出")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    logoutTarget?.let { target ->
        ConfirmDialog(
            title = "登出",
            body = "删除 ${target.name} 的认证信息？",
            onConfirm = {
                logoutTarget = null
                scope.launch {
                    runCatching { client.logoutProvider(target.id) }
                        .onSuccess { reload++ }
                        .onFailure { error = it.message }
                }
            },
            onDismiss = { logoutTarget = null },
        )
    }
}

// ---- サーバー通知 ----

@Composable
private fun NoticesPage(client: PiWebClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<NoticesInfo?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            info = client.notices()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    PageScaffold("服务器通知", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            if (current == null || current.notices.isEmpty()) {
                Text("没有通知。")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(current.notices) { notice ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "[${notice.severity}] ${notice.message}",
                                    fontWeight = FontWeight.Bold,
                                )
                                KeyValueRow("発生源", notice.source)
                                KeyValueRow("時刻", notice.createdAt)
                                OutlinedButton(
                                    modifier = Modifier.padding(top = 8.dp),
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                client.dismissNotice(
                                                    current.daemonInstanceId,
                                                    notice.id,
                                                )
                                            }.onSuccess { info = it }
                                                .onFailure { error = it.message }
                                        }
                                    },
                                ) { Text("無視") }
                            }
                        }
                    }
                }
            }
        }
    }
}

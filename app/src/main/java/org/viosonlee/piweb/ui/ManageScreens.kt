package org.viosonlee.piweb.ui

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
import org.viosonlee.piweb.api.projectSettingsRaw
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
    STATUS("サーバー状態"),
    MACHINES("リモートマシン"),
    PROJECTS("プロジェクト管理"),
    PLUGINS("プラグイン"),
    PACKAGES("Pi パッケージ"),
    CONFIG("設定"),
    AUTH("モデルプロバイダ認証"),
    NOTICES("サーバー通知"),
}

@Composable
fun ManageScreen(client: PiWebClient, onBack: () -> Unit) {
    var page by remember { mutableStateOf(ManagePage.MENU) }
    when (page) {
        ManagePage.MENU -> Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 戻る") }
                Text("管理", fontSize = 22.sp, fontWeight = FontWeight.Bold)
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
        ManagePage.STATUS -> StatusPage(client) { page = ManagePage.MENU }
        ManagePage.MACHINES -> MachinesPage(client) { page = ManagePage.MENU }
        ManagePage.PROJECTS -> ProjectsManagePage(client) { page = ManagePage.MENU }
        ManagePage.PLUGINS -> PluginsPage(client) { page = ManagePage.MENU }
        ManagePage.PACKAGES -> PackagesPage(client) { page = ManagePage.MENU }
        ManagePage.CONFIG -> ConfigPage(client) { page = ManagePage.MENU }
        ManagePage.AUTH -> AuthPage(client) { page = ManagePage.MENU }
        ManagePage.NOTICES -> NoticesPage(client) { page = ManagePage.MENU }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 管理") }
            Text(
                title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (onReload != null) TextButton(onClick = onReload) { Text("更新") }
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
        Text("エラー: $error", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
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
        confirmButton = { TextButton(onClick = onConfirm) { Text("実行") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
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
    var reload by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<ServerStatusInfo?>(null) }
    var runtimeRaw by remember { mutableStateOf<String?>(null) }
    var machineRaw by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            status = client.serverStatus(refresh = reload > 0)
            runtimeRaw = runCatching { client.serverRuntimeRaw().toString(2) }.getOrNull()
            machineRaw = runCatching { client.machineStatusRaw().toString(2) }.getOrNull()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    PageScaffold("サーバー状態", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val current = status
                if (current != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                KeyValueRow("パッケージ", current.packageName)
                                KeyValueRow("生成時刻", current.generatedAt)
                                KeyValueRow("最新バージョン", current.latestVersion)
                                KeyValueRow(
                                    "更新",
                                    if (current.updateAvailable) "更新あり" else "最新",
                                )
                                KeyValueRow("リリース確認エラー", current.releaseError)
                            }
                        }
                    }
                    for (component in listOfNotNull(current.web, current.sessiond)) {
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(component.label, fontWeight = FontWeight.Bold)
                                    KeyValueRow("コンポーネント", component.component)
                                    KeyValueRow("実行バージョン", component.runtimeVersion)
                                    KeyValueRow("導入バージョン", component.installedVersion)
                                    KeyValueRow("Pi バージョン", component.piVersion)
                                    KeyValueRow(
                                        "状態",
                                        when {
                                            !component.available -> "利用不可"
                                            component.stale -> "古い（再起動が必要）"
                                            else -> "正常"
                                        },
                                    )
                                    KeyValueRow("エラー", component.error)
                                }
                            }
                        }
                    }
                    items(current.messages) { (severity, title, body) ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text("[$severity] $title", fontWeight = FontWeight.Bold)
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

    PageScaffold("リモートマシン", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(machines) { machine ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(machine.name, fontWeight = FontWeight.Bold)
                            KeyValueRow("ID", machine.id)
                            KeyValueRow("種別", machine.kind)
                            KeyValueRow("URL", machine.baseUrl)
                            KeyValueRow("状態", machine.status)
                            KeyValueRow("状態メッセージ", machine.statusMessage)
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
                                }) { Text("健康確認") }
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
                                        Text("削除")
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
                    Text("マシン追加", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("名前") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newBaseUrl, onValueChange = { newBaseUrl = it },
                        label = { Text("ベース URL") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newToken, onValueChange = { newToken = it },
                        label = { Text("トークン（任意）") }, singleLine = true,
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
                    ) { Text("追加") }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "マシン削除",
            body = "${target.name} を削除しますか？",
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
            title = { Text("マシン改名") },
            text = {
                OutlinedTextField(
                    value = renameText, onValueChange = { renameText = it },
                    label = { Text("新しい名前") }, singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renameTarget = null
                    runAction { client.renameMachine(target.id, renameText.trim()) }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("キャンセル") }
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
    var settingsText by remember { mutableStateOf<String?>(null) }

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

    PageScaffold("プロジェクト管理", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(projects) { project ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(project.name, fontWeight = FontWeight.Bold)
                            Text(project.path, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { client.projectSettingsRaw(project.id) }
                                            .onSuccess { settingsText = it.toString(2) }
                                            .onFailure { error = it.message }
                                    }
                                }) { Text("設定") }
                                OutlinedButton(onClick = { closeTarget = project }) {
                                    Text("閉じる")
                                }
                            }
                        }
                    }
                }
                if (settingsText != null) {
                    item {
                        Text(settingsText ?: "", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("プロジェクト追加", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = newPath, onValueChange = { newPath = it },
                        label = { Text("パス") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                runCatching { client.projectDirectories(newPath) }
                                    .onSuccess {
                                        suggestions.clear()
                                        suggestions += it
                                    }
                                    .onFailure { error = it.message }
                            }
                        }) { Text("候補検索") }
                        Checkbox(checked = createDir, onCheckedChange = { createDir = it })
                        Text("無ければ作成", fontSize = 13.sp)
                    }
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it },
                        label = { Text("名前（任意）") }, singleLine = true,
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
                    ) { Text("追加") }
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

    closeTarget?.let { target ->
        ConfirmDialog(
            title = "プロジェクトを閉じる",
            body = "${target.name} を閉じますか？ファイルは削除されません。",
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

    fun togglePlugin(pluginId: String, enabled: Boolean) {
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
        }
    }

    PageScaffold("プラグイン", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    item {
                        KeyValueRow("runtime 状態", current.runtimeStatus)
                        KeyValueRow("runtime メッセージ", current.runtimeMessage)
                        if (current.restartRequired) {
                            Text(
                                "再起動が必要です",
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
                                        Text(plugin.id, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${plugin.scope} · ${plugin.source}",
                                            fontSize = 12.sp,
                                        )
                                    }
                                    Switch(
                                        checked = plugin.enabled,
                                        enabled = !plugin.required,
                                        onCheckedChange = { togglePlugin(plugin.id, it) },
                                    )
                                }
                                KeyValueRow("サーバー状態", plugin.serverState)
                                KeyValueRow("メッセージ", plugin.serverMessage)
                                if (plugin.conflict) {
                                    Text(
                                        "ID 競合あり",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                if (!plugin.discovered) {
                                    Text("未発見（旧スナップショットのみ）", fontSize = 12.sp)
                                }
                                if (plugin.restartRequired) {
                                    Text("再起動が必要", fontSize = 12.sp)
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

    PageScaffold("Pi パッケージ", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (busy) Text("実行中…", fontSize = 13.sp)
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
                            label = { Text("インストール元（npm: / git: / パス）") },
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
                    ) { Text("全て更新") }
                }
                if (current != null) {
                    items(current.packages) { pkg ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text(pkg.source, fontWeight = FontWeight.Bold)
                                KeyValueRow("スコープ", pkg.scope)
                                KeyValueRow("導入先", pkg.installedPath)
                                if (pkg.filtered) Text("フィルタあり", fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            runAction { client.updatePackage(pkg.source) }
                                        },
                                    ) { Text("更新") }
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = { removeTarget = pkg.source to pkg.scope },
                                    ) { Text("削除") }
                                }
                            }
                        }
                    }
                    if (current.suggestions.isNotEmpty()) {
                        item {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text("既知パッケージ", fontWeight = FontWeight.Bold)
                        }
                        items(current.suggestions) { suggestion ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(suggestion.label, fontWeight = FontWeight.Bold)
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
            title = "パッケージ削除",
            body = "$source を削除しますか？",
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
            runCatching { client.updateConfig(null, listOf(key)) }
                .onSuccess { info = it }
                .onFailure { error = it.message }
        }
    }

    PageScaffold("設定", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    item {
                        KeyValueRow("設定ファイル", current.path)
                        KeyValueRow("存在", if (current.exists) "あり" else "なし")
                        val overrides = current.envOverrides
                        if (overrides != null) {
                            val active = overrides.keys().asSequence()
                                .filter { overrides.optBoolean(it) }
                                .toList()
                            if (active.isNotEmpty()) {
                                Text(
                                    "環境変数で上書き中: ${active.joinToString(", ")}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Text(
                            "値は JSON として解釈されます（文字列はそのまま）。",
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
                        Text("キー追加", fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = newKey, onValueChange = { newKey = it },
                            label = { Text("キー") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                        OutlinedTextField(
                            value = newValue, onValueChange = { newValue = it },
                            label = { Text("値") },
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
                        ) { Text("追加") }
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
                Text("有効値: $effectiveValue", fontSize = 12.sp)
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
                OutlinedButton(onClick = onUnset) { Text("削除") }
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
    var flow by remember { mutableStateOf<OAuthFlowInfo?>(null) }
    var promptText by remember { mutableStateOf("") }
    var logoutTarget by remember { mutableStateOf<AuthProviderInfo?>(null) }

    LaunchedEffect(client, reload) {
        loading = true
        error = null
        try {
            providers.clear()
            providers += client.authProviders()
        } catch (e: Exception) {
            error = e.message
        }
        loading = false
    }

    // フロー実行中は状態をポーリングする。
    val activeFlow = flow
    LaunchedEffect(activeFlow?.flowId, activeFlow?.status) {
        if (activeFlow != null && activeFlow.status == "running") {
            while (true) {
                delay(2000)
                val next = runCatching { client.oauthFlow(activeFlow.flowId) }.getOrNull()
                    ?: break
                flow = next
                if (next.status != "running") {
                    reload++
                    break
                }
            }
        }
    }

    fun startLogin(provider: AuthProviderInfo) {
        scope.launch {
            runCatching {
                if (provider.authType == "api_key" || provider.loginFlow == "interactive") {
                    client.startApiKeyLogin(provider.id)
                } else {
                    client.startOAuthLogin(provider.id)
                }
            }.onSuccess { flow = it }
                .onFailure { error = it.message }
        }
    }

    PageScaffold("モデルプロバイダ認証", onBack, onReload = { reload++ }) {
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
                                        "デバイスコード: $it",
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
                                    ) { Text("ブラウザで開く") }
                                }
                                for (line in currentFlow.progress) {
                                    Text(line, fontSize = 12.sp)
                                }
                                if (currentFlow.promptRequestId != null) {
                                    Text(currentFlow.promptMessage ?: "", fontSize = 13.sp)
                                    OutlinedTextField(
                                        value = promptText,
                                        onValueChange = { promptText = it },
                                        label = {
                                            Text(currentFlow.promptPlaceholder ?: "入力")
                                        },
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    )
                                    Button(
                                        modifier = Modifier.padding(top = 8.dp),
                                        onClick = {
                                            val requestId = currentFlow.promptRequestId
                                            val value = promptText
                                            promptText = ""
                                            scope.launch {
                                                runCatching {
                                                    client.respondOAuthFlow(
                                                        currentFlow.flowId,
                                                        requestId,
                                                        value,
                                                    )
                                                }.onSuccess { flow = it }
                                                    .onFailure { error = it.message }
                                            }
                                        },
                                    ) { Text("送信") }
                                }
                                if (currentFlow.selectRequestId != null) {
                                    Text(currentFlow.selectMessage ?: "", fontSize = 13.sp)
                                    for ((value, label) in currentFlow.selectOptions) {
                                        OutlinedButton(
                                            modifier = Modifier.padding(top = 4.dp),
                                            onClick = {
                                                val requestId = currentFlow.selectRequestId
                                                scope.launch {
                                                    runCatching {
                                                        client.respondOAuthFlow(
                                                            currentFlow.flowId,
                                                            requestId,
                                                            value,
                                                        )
                                                    }.onSuccess { flow = it }
                                                        .onFailure { error = it.message }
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
                                        OutlinedButton(onClick = {
                                            scope.launch {
                                                runCatching {
                                                    client.cancelOAuthFlow(currentFlow.flowId)
                                                }.onSuccess { flow = it }
                                                    .onFailure { error = it.message }
                                            }
                                        }) { Text("キャンセル") }
                                    } else {
                                        OutlinedButton(onClick = { flow = null }) {
                                            Text("閉じる")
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
                                    Text(provider.name, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${provider.id} · ${provider.authType}",
                                        fontSize = 12.sp,
                                    )
                                }
                                Text(
                                    if (provider.configured) "設定済み" else "未設定",
                                    fontSize = 13.sp,
                                    color = if (provider.configured) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                            KeyValueRow("取得元", provider.source)
                            KeyValueRow("ラベル", provider.label)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 8.dp),
                            ) {
                                Button(onClick = { startLogin(provider) }) { Text("ログイン") }
                                if (provider.configured) {
                                    OutlinedButton(onClick = { logoutTarget = provider }) {
                                        Text("ログアウト")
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
            title = "ログアウト",
            body = "${target.name} の認証情報を削除しますか？",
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

    PageScaffold("サーバー通知", onBack, onReload = { reload++ }) {
        ErrorText(error)
        if (loading) {
            LoadingBox()
        } else {
            val current = info
            if (current == null || current.notices.isEmpty()) {
                Text("通知はありません。")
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

package org.viosonlee.piweb.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.viosonlee.piweb.api.AskAnswerInfo
import org.viosonlee.piweb.api.AskRequestInfo
import org.viosonlee.piweb.api.ModelInfo
import org.viosonlee.piweb.api.PendingDialogInfo
import org.viosonlee.piweb.api.SlashCommandInfo

// ---------- 軽量 Markdown ----------

/**
 * 自研の軽量 Markdown レンダラ。見出し・太字・斜体・行内コード・コードブロック・
 * リスト・引用・リンク（装飾のみ）・区切り線に対応する。WebView は使わない。
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdownSourceBlocks(text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (block in blocks) MarkdownBlock(block)
    }
}

/** Virtualize full documents independently of the chat's parent scroll container. */
@Composable
internal fun MarkdownFilePreview(text: String, truncated: Boolean, modifier: Modifier = Modifier) {
    var loaded by remember(text) { mutableStateOf<List<MarkdownSourceBlock>?>(null) }
    LaunchedEffect(text) {
        loaded = withContext(Dispatchers.Default) { parseMarkdownSourceBlocks(text) }
    }
    val blocks = loaded ?: run {
        Text("正在生成 Markdown 预览…", modifier)
        return
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(blocks) { block ->
            MarkdownBlock(block, allowEnhancements = !truncated, omitInlineImages = true)
        }
    }
}

@Composable
private fun MarkdownBlock(
    block: MarkdownSourceBlock,
    allowEnhancements: Boolean = true,
    omitInlineImages: Boolean = false,
) {
    if (block is MarkdownSourceBlock.Fence) {
        MarkdownCodeSource(block, allowEnhancements)
        return
    }
    fun styled(content: String) = inlineMarkdown(content, omitInlineImages)
    val line = (block as MarkdownSourceBlock.Prose).line
    when {
        line.isBlank() -> Unit
        line.trim() == "---" || line.trim() == "***" || line.trim() == "___" -> {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        }
        line.startsWith("#") -> {
            val level = line.takeWhile { it == '#' }.length.coerceAtMost(6)
            val content = line.drop(level).trim()
            Text(
                styled(content),
                fontSize = when (level) {
                    1 -> 22.sp
                    2 -> 19.sp
                    3 -> 17.sp
                    else -> 15.sp
                },
                fontWeight = FontWeight.Bold,
            )
        }
        line.startsWith("> ") || line == ">" -> {
            Row {
                Box(
                    modifier = Modifier.padding(end = 8.dp)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 1.5.dp, vertical = 10.dp),
                )
                Text(
                    styled(line.removePrefix(">").trim()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                )
            }
        }
        isListItem(line) -> {
            val indent = line.takeWhile { it == ' ' }.length / 2
            val marker = listMarker(line)
            Row(modifier = Modifier.padding(start = (indent * 16).dp)) {
                Text(marker, fontSize = 15.sp, modifier = Modifier.padding(end = 6.dp))
                Text(styled(listContent(line)), fontSize = 15.sp)
            }
        }
        else -> {
            Text(styled(line), fontSize = 15.sp)
        }
    }
}

/** Native raw-source baseline. Only closed blocks may offer an enhanced view in future. */
@Composable
private fun MarkdownCodeSource(block: MarkdownSourceBlock.Fence, allowEnhancements: Boolean) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (block.language != null || block.source.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    block.language.orEmpty(),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                RawSourceClipboardAction(block.source, "复制代码", "代码太长，无法一键复制")
            }
        }
        MermaidPreviewPanel(block.source, marker = block.language, complete = block.closed && allowEnhancements) {
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp)) {
                Text(highlightedSource(block.source, block.language, enabled = block.closed && allowEnhancements),
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
        }
    }
}

/** Copy the actual source, not styled or displayed text or the snippet in a system preview. */
@Composable
internal fun RawSourceClipboardAction(source: String, label: String, tooLong: String) {
    if (source.isEmpty()) return
    if (source.length > MAX_CODE_CLIPBOARD_CHARS) {
        Text(tooLong, style = MaterialTheme.typography.labelSmall)
        return
    }
    val context = LocalContext.current
    TextButton(onClick = {
        val clip = ClipData.newPlainText(label, source)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    }) { Text(label) }
}

// Bound the clipboard transaction; rendering still shows complete raw text for larger blocks.
private const val MAX_CODE_CLIPBOARD_CHARS = 100_000

private fun isListItem(line: String): Boolean {
    val trimmed = line.trimStart()
    return trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") ||
        Regex("^\\d+[.)] ").containsMatchIn(trimmed)
}

private fun listMarker(line: String): String {
    val trimmed = line.trimStart()
    val numbered = Regex("^(\\d+)[.)] ").find(trimmed)
    return if (numbered != null) "${numbered.groupValues[1]}." else "•"
}

private fun listContent(line: String): String {
    val trimmed = line.trimStart()
    return trimmed.replace(Regex("^(-|\\*|\\+|\\d+[.)]) "), "")
}

/** 行内装飾: **太字** / *斜体* / _斜体_ / `コード` / [テキスト](URL) / ~~取り消し~~。 */
private fun inlineMarkdown(text: String, omitImages: Boolean = false): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(inlineMarkdown(text.substring(i + 2, end), omitImages))
                    }
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }
            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(inlineMarkdown(text.substring(i + 2, end), omitImages))
                    }
                    i = end + 2
                } else {
                    append("~~")
                    i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = Color(0x33808080),
                        ),
                    ) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else {
                    append('`')
                    i++
                }
            }
            omitImages && text.startsWith("![", i) -> {
                val separator = text.indexOf("](", i + 2)
                val end = if (separator < 0) -1 else text.indexOf(')', separator + 2)
                if (end >= 0) {
                    append("［已省略图片］")
                    i = end + 1
                } else { append('!'); i++ }
            }
            text[i] == '[' -> {
                val closeBracket = text.indexOf("](", i + 1)
                val closeParen = if (closeBracket > 0) text.indexOf(')', closeBracket + 2) else -1
                if (closeBracket > i + 1 && closeParen > closeBracket + 2) {
                    withStyle(
                        SpanStyle(
                            color = Color(0xFF4DA3FF),
                            textDecoration = TextDecoration.Underline,
                        ),
                    ) { append(text.substring(i + 1, closeBracket)) }
                    i = closeParen + 1
                } else {
                    append('[')
                    i++
                }
            }
            text[i] == '*' || text[i] == '_' -> {
                val marker = text[i]
                val end = text.indexOf(marker, i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(inlineMarkdown(text.substring(i + 1, end)))
                    }
                    i = end + 1
                } else {
                    append(marker)
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

// ---------- モデル / 思考レベル選択 ----------

/** モデル選択ダイアログ。現在のモデルに印を付ける。 */
@Composable
fun ModelPickerDialog(
    models: List<ModelInfo>,
    currentKey: String?,
    onDismiss: () -> Unit,
    onPick: (ModelInfo) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) { filterModels(models, query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择模型") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索模型或提供商") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空搜索")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text("没有匹配的模型", modifier = Modifier.padding(vertical = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(filtered) { model ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { onPick(model) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = model.key == currentKey,
                                    onClick = { onPick(model) },
                                )
                                Column {
                                    Text(model.label, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text(
                                        model.key + (model.contextWindow?.let { " · ${it / 1000}k ctx" } ?: ""),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

internal fun filterModels(models: List<ModelInfo>, query: String): List<ModelInfo> {
    val normalizedQuery = query.trim().lowercase(java.util.Locale.ROOT)
    if (normalizedQuery.isEmpty()) return models
    return models.filter { model ->
        listOfNotNull(model.label, model.id, model.provider, model.key)
            .any { normalizedQuery in it.lowercase(java.util.Locale.ROOT) }
    }
}

/** 思考レベル選択ダイアログ。 */
@Composable
fun ThinkingLevelPickerDialog(
    levels: List<String>,
    current: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("思考等级") },
        text = {
            Column {
                for (level in levels) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onPick(level) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = level == current, onClick = { onPick(level) })
                        Text(level, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

// ---------- ask_user カード ----------

/**
 * ask_user 質問カード。単選・複選・自由テキストに対応し、
 * 未回答の質問は answers に含めずに送信する（上流契約どおり）。
 */
@Composable
fun AskCard(
    request: AskRequestInfo,
    onSubmit: (List<AskAnswerInfo>) -> Unit,
    onCancel: () -> Unit,
) {
    val selected = remember(request.askId) { mutableStateMapOf<String, Set<String>>() }
    val freeText = remember(request.askId) { mutableStateMapOf<String, String>() }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp).heightIn(max = 520.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            request.context?.let { MarkdownText(it) }
            for (question in request.questions) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(question.question, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    question.detail?.let {
                        Text(
                            it,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    for (option in question.options) {
                        val isChecked = selected[question.id]?.contains(option.value) == true
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    val current = selected[question.id] ?: emptySet()
                                    selected[question.id] = when {
                                        question.multiple ->
                                            if (isChecked) current - option.value else current + option.value
                                        isChecked -> emptySet()
                                        else -> setOf(option.value)
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (question.multiple) {
                                Checkbox(checked = isChecked, onCheckedChange = null)
                            } else {
                                RadioButton(selected = isChecked, onClick = null)
                            }
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(option.label, fontSize = 15.sp)
                                option.detail?.let {
                                    Text(
                                        it,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = freeText[question.id] ?: "",
                        onValueChange = { freeText[question.id] = it },
                        label = { Text("自由填写（可选）") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onCancel) { Text("取消") }
                Button(
                    onClick = {
                        val answers = request.questions.mapNotNull { question ->
                            var values = selected[question.id]?.toList() ?: emptyList()
                            var other = freeText[question.id]?.trim()?.takeIf { it.isNotBlank() }
                            // 单选互斥：填了自由文本则不带选项值，避免服务端拒绝。
                            if (!question.multiple && other != null) values = emptyList()
                            if (values.isEmpty() && other == null) null
                            else AskAnswerInfo(id = question.id, values = values, otherText = other)
                        }
                        onSubmit(answers)
                    },
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("发送") }
            }
        }
    }
}

// ---------- 拡張ダイアログカード ----------

/**
 * 拡張ダイアログカード。confirm は Boolean、select / input は String で応答する。
 */
@Composable
fun DialogCard(
    dialog: PendingDialogInfo,
    onAnswer: (Any) -> Unit,
    onCancel: () -> Unit,
) {
    var input by remember(dialog.dialogId) { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SingleTitle(dialog.title)
            dialog.message?.let { Text(it, fontSize = 14.sp) }
            when (dialog.kind) {
                "select" -> {
                    for (option in dialog.options) {
                        OutlinedButton(
                            onClick = { onAnswer(option) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(option) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onCancel) { Text("取消") }
                    }
                }
                "input" -> {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(dialog.placeholder ?: "入力") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onCancel) { Text("取消") }
                        Button(
                            onClick = { onAnswer(input) },
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("发送") }
                    }
                }
                else -> {
                    // confirm（未知 kind も確認として扱う）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onCancel) { Text("取消") }
                        OutlinedButton(
                            onClick = { onAnswer(false) },
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("否") }
                        Button(
                            onClick = { onAnswer(true) },
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("是") }
                    }
                }
            }
        }
    }
}

// ---------- スラッシュコマンドヒント ----------

/**
 * 入力が "/" で始まるときのコマンド候補一覧。
 * query は入力全体（例: "/mo"）を受け取り、前方一致で絞り込む。
 */
@Composable
fun SlashCommandHints(
    query: String,
    commands: List<SlashCommandInfo>,
    onPick: (SlashCommandInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!query.startsWith("/") || query.contains(' ')) return
    val prefix = query.removePrefix("/").lowercase()
    val matched = commands.filter { it.name.lowercase().startsWith(prefix) }.take(8)
    if (matched.isEmpty()) return
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (command in matched) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable { onPick(command) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "/${command.name}",
                        maxLines = 1,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    command.argumentHint?.let {
                        Text(
                            " $it",
                            maxLines = 1,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    command.description?.let {
                        Text(
                            it,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 10.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

package com.comii.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.comii.app.data.ai.ChatMessage
import com.comii.app.data.ai.Conversation
import com.comii.app.ui.AppState
import com.comii.app.ui.components.BottomSheet
import com.comii.app.ui.components.EmptyState
import com.comii.app.ui.theme.ComiiTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil.compose.AsyncImage

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiChatScreen(state: AppState, personaId: String, nav: NavHostController) {
    val palette = ComiiTheme.palette
    val ai = state.ai
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var personaVersion by remember { mutableIntStateOf(0) }
    val persona = remember(personaId, personaVersion) { ai.persona(personaId) }
    val config = ai.config()

    var conversation by remember { mutableStateOf<Conversation?>(null) }
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var pendingRetract by remember { mutableStateOf<Int?>(null) }
    var attachPath by remember { mutableStateOf<String?>(null) }
    var cameraPath by remember { mutableStateOf<String?>(null) }
    var pendingText by remember { mutableStateOf("") }
    var pendingBatch by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var pendingConversationId by remember { mutableStateOf<String?>(null) }
    var activeConversationId by remember { mutableStateOf<String?>(null) }
    var batchJob by remember { mutableStateOf<Job?>(null) }
    var streaming by remember { mutableStateOf(false) }
    var streamText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showSessions by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    // 进入 AI 页：清未读；退出后仍允许后台把回复写完
    DisposableEffect(ai) {
        ai.chatVisible = true
        ai.markRead()
        onDispose { ai.chatVisible = false }
    }

    // 页面在前台时定期从本地会话同步（后台写完的回复、别处产生的消息都能补上）
    LaunchedEffect(personaId, conversation?.id) {
        while (true) {
            kotlinx.coroutines.delay(1200)
            val id = activeConversationId ?: continue
            val fresh = runCatching { ai.conversation(id) }.getOrNull() ?: continue
            if (fresh.messages.size != messages.size || fresh.messages.lastOrNull()?.content != messages.lastOrNull()?.content) {
                messages = fresh.messages
                conversation = fresh
                if (ai.chatVisible) ai.markRead()
            }
        }
    }
    val imeVisible = WindowInsets.isImeVisible

    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            delay(420)
            val total = messages.size + if (streaming) 1 else 0
            if (total > 0) runCatching { listState.scrollToItem(total - 1) }
        }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val directory = java.io.File(context.filesDir, "ai_media").apply { mkdirs() }
            val target = java.io.File(directory, "img-${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        }.onSuccess { attachPath = it.absolutePath }
            .onFailure { error = "图片读取失败：${it.message}" }
    }

    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) attachPath = cameraPath
    }

    fun launchCamera() {
        runCatching {
            val directory = java.io.File(context.filesDir, "ai_media").apply { mkdirs() }
            val file = java.io.File(directory, "cam-${System.currentTimeMillis()}.jpg").apply { createNewFile() }
            cameraPath = file.absolutePath
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            takePicture.launch(uri)
        }.onFailure { error = "无法打开相机：${it.message}" }
    }

    LaunchedEffect(Unit) {
        runCatching { state.syncAiState() }
        reloadKey += 1
    }

    LaunchedEffect(messages.size) {
        kotlinx.coroutines.delay(1500)
        runCatching { state.pushAiState() }
    }

    LaunchedEffect(personaId, reloadKey) {
        val conversations = ai.conversations(personaId)
        val current = conversations.firstOrNull() ?: ai.createConversation(personaId)
        conversation = current
        activeConversationId = current.id
        messages = current.messages
    }

    LaunchedEffect(personaId, conversation?.id) {
        // 后台生成完成后，即使页面曾经退出，也能在这里补上新回复
        while (true) {
            delay(1200)
            val id = conversation?.id ?: continue
            val fresh = ai.conversation(id) ?: continue
            if (fresh.messages.size > messages.size) {
                messages = fresh.messages
            }
        }
    }

    LaunchedEffect(messages.size, streaming) {
        val total = messages.size + if (streaming) 1 else 0
        if (total <= 0) return@LaunchedEffect
        runCatching { listState.scrollToItem(total - 1) }
    }

    fun scheduleBatch(delayMs: Long = 550) {
        if (pendingBatch.isEmpty()) return
        val targetId = pendingConversationId ?: return
        batchJob?.cancel()
        streaming = true
        streamText = ""
        batchJob = ai.scheduleBatchBackground(
            personaId = personaId,
            conversationId = targetId,
            delayMs = delayMs,
            batchProvider = {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    val batch = pendingBatch
                    pendingBatch = emptyList()
                    batch
                }
            },
            onMessage = { message ->
                scope.launch {
                    if (activeConversationId == targetId) {
                        messages = messages + message
                        streamText = ""
                    }
                }
            },
            onDelta = { delta ->
                scope.launch {
                    if (activeConversationId == targetId) streamText += delta
                }
            },
            onError = { failure ->
                scope.launch {
                    if (activeConversationId == targetId) {
                        error = failure.message ?: "请求失败"
                    }
                }
            },
            onFinished = {
                scope.launch {
                    if (activeConversationId == targetId) {
                        streaming = false
                        streamText = ""
                        messages = ai.conversation(targetId)?.messages ?: messages
                        if (pendingBatch.isNotEmpty()) scheduleBatch(200)
                    }
                }
            },
        )
    }

    fun retractFrom(index: Int) {
        if (streaming) return
        val current = conversation ?: return
        val list = ai.conversation(current.id)?.messages ?: messages
        if (index !in list.indices) return
        var start = index
        if (list[start].role != "user") {
            val prev = list.subList(0, start).indexOfLast { it.role == "user" }
            start = if (prev >= 0) prev else 0
        }
        val prompt = list.getOrNull(start)?.takeIf { it.role == "user" }?.content
        val kept = list.take(start)
        ai.replaceMessages(current.id, kept)
        messages = kept
        if (prompt != null) draft = prompt
        state.showToast("已撤回该条及之后的消息，可修改后重发")
    }

    fun submit() {
        val text = draft.trim()
        val image = attachPath
        if (text.isEmpty() && image == null) return
        val current = conversation ?: return
        if (text.lowercase() in setOf("/reset", "reset", "/zreset", "zreset")) {
            draft = ""
            attachPath = null
            batchJob?.cancel()
            pendingBatch = emptyList()
            pendingConversationId = null
            ai.resetContext(personaId, current.id)
            val refreshed = ai.conversation(current.id)
            conversation = refreshed
            messages = refreshed?.messages ?: emptyList()
            state.showToast("已忘记上下文")
            return
        }
        draft = ""
        attachPath = null
        val message = ChatMessage("user", text, System.currentTimeMillis(), image)
        // 先上屏 + 立刻写入会话，保证发出去就一直在
        messages = messages + message
        ai.appendMessageAsync(current.id, message)
        if (pendingBatch.isEmpty()) pendingConversationId = current.id
        pendingBatch = pendingBatch + message
        if (!streaming) scheduleBatch()
    }

    fun switchConversation(target: Conversation) {
        batchJob?.cancel()
        pendingBatch = emptyList()
        pendingConversationId = null
        streaming = false
        streamText = ""
        conversation = target
        activeConversationId = target.id
        messages = target.messages
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding().imePadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Rounded.ArrowBackIosNew, contentDescription = "返回", tint = palette.accent, modifier = Modifier.size(20.dp))
            }
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Color((persona?.color ?: 0xFF0A84FF).toInt()).copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                val avatar = persona?.avatarPath?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                if (avatar != null && avatar.isFile) {
                    AsyncImage(
                        model = avatar,
                        contentDescription = "头像",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(persona?.name?.take(1) ?: "?", color = Color((persona?.color ?: 0xFF0A84FF).toInt()), fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(persona?.name ?: "角色", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "${heartStateLabel(persona?.heart?.blame ?: 0.0)} · 好感 ${persona?.affection ?: 0} · 上下文 ${config.maxContextMessages} 条",
                    color = palette.textSecondary,
                    fontSize = 10.sp,
                )
            }
            IconButton(onClick = {
                switchConversation(ai.createConversation(personaId))
                scope.launch { runCatching { state.pushAiState() } }
            }) {
                Icon(Icons.Rounded.Add, contentDescription = "新对话", tint = palette.accent)
            }
            IconButton(onClick = { showSessions = true }) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "会话", tint = palette.accent)
            }
            IconButton(onClick = { nav.navigate("ai/persona?personaId=${personaId}") }) {
                Icon(Icons.Rounded.Edit, contentDescription = "编辑角色", tint = palette.accent)
            }
        }

        pendingRetract?.let { index ->
            AlertDialog(
                onDismissRequest = { pendingRetract = null },
                title = { Text("撤回消息") },
                text = { Text("撤回这条消息及其之后的内容？撤回后提问会放回输入框，可修改再发。") },
                confirmButton = {
                    TextButton(onClick = {
                        val target = pendingRetract
                        pendingRetract = null
                        if (target != null) retractFrom(target)
                    }) { Text("撤回", color = palette.danger) }
                },
                dismissButton = { TextButton(onClick = { pendingRetract = null }) { Text("取消") } },
            )
        }

        if (error != null) {
            Text(
                error ?: "",
                color = palette.danger,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        if (messages.isEmpty() && !streaming) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = Icons.Rounded.ChatBubbleOutline,
                    title = "和${persona?.name ?: "角色"}聊点什么",
                    subtitle = "它会记住这个人格设定和最近的对话",
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    messages,
                    key = { _, it -> it.timestamp.toString() + it.role + it.content.hashCode() },
                ) { index, message ->
                    MessageBubble(message, onLongPress = { pendingRetract = index })
                }
                if (streaming) {
                    item(key = "streaming") {
                        if (streamText.isEmpty()) {
                            TypingBubble()
                        } else {
                            MessageBubble(
                                ChatMessage("assistant", streamText.replace("|||", "\n"), 0),
                                streaming = true,
                            )
                        }
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().background(palette.elevated)) {
            attachPath?.let { path ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = java.io.File(path),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("将随下一条消息发送", color = palette.textSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { attachPath = null }) {
                        Icon(Icons.Rounded.Close, contentDescription = "移除图片", tint = palette.textTertiary)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (config.multimodal) {
                    IconButton(onClick = { pickImage.launch("image/*") }) {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "发送图片", tint = palette.accent)
                    }
                    IconButton(onClick = { launchCamera() }) {
                        Icon(Icons.Rounded.PhotoCamera, contentDescription = "拍照", tint = palette.accent)
                    }
                }
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focus ->
                            if (focus.isFocused) {
                                scope.launch {
                                    delay(320)
                                    val total = messages.size + if (streaming) 1 else 0
                                    if (total > 0) runCatching { listState.scrollToItem(total - 1) }
                                }
                            }
                        },
                    placeholder = { Text("说点什么…", color = palette.textTertiary) },
                    maxLines = 4,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                ),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = { submit() },
                enabled = draft.isNotBlank() || attachPath != null,
            ) {
                Icon(
                    Icons.Rounded.Send,
                    contentDescription = "发送",
                    tint = if (draft.isNotBlank() || attachPath != null) palette.accent else palette.textTertiary,
                )
            }
        }
        }
    }

    if (showSessions) {
        val sessions = ai.conversations(personaId)
        BottomSheet(onDismiss = { showSessions = false }) {
            Column(Modifier.padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("会话", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        switchConversation(ai.createConversation(personaId))
                        scope.launch { runCatching { state.pushAiState() } }
                        showSessions = false
                    }) { Text("新对话", color = palette.accent) }
                }
                sessions.forEach { session ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (session.id == conversation?.id) palette.accent.copy(alpha = 0.12f) else palette.card)
                            .clickable {
                                switchConversation(session)
                                showSessions = false
                            }
                            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(session.title, color = palette.textPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${session.messages.size} 条消息",
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        IconButton(onClick = {
                            ai.deleteConversation(session.id)
                            scope.launch { runCatching { state.pushAiState() } }
                            if (session.id == conversation?.id) {
                                val remaining = ai.conversations(personaId)
                                val next = remaining.firstOrNull() ?: ai.createConversation(personaId)
                                switchConversation(next)
                            }
                            reloadKey++
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "删除会话", tint = palette.danger, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

private fun heartStateLabel(blame: Double): String = when {
    blame >= 80 -> "回避"
    blame >= 70 -> "害怕"
    blame >= 55 -> "生气"
    blame >= 25 -> "委屈"
    else -> "日常"
}

@Composable
private fun TypingBubble() {
    val palette = ComiiTheme.palette
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "typing")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(600),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "alpha",
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Row(
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(palette.card)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("正在回复", color = palette.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            repeat(3) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = alpha)),
                )
                Spacer(Modifier.width(3.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessage,
    streaming: Boolean = false,
    onLongPress: (() -> Unit)? = null,
) {
    val palette = ComiiTheme.palette
    val isUser = message.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp,
                    )
                )
                .background(if (isUser) palette.accent else palette.card)
                .combinedClickable(onClick = {}, onLongClick = { onLongPress?.invoke() })
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column {
                val image = message.imagePath?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                if (image != null && image.isFile) {
                    AsyncImage(
                        model = image,
                        contentDescription = "图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                    Spacer(Modifier.height(6.dp))
                }
                SelectionContainer {
                    Text(
                        message.content + if (streaming) "▍" else "",
                        color = if (isUser) Color.White else palette.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }
    }
}

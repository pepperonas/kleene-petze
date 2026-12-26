package io.celox.notifvault.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import io.celox.notifvault.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.notifvault.data.CapturedMessage
import io.celox.notifvault.ui.theme.Motion
import io.celox.notifvault.ui.theme.rememberReducedMotion
import io.celox.notifvault.util.ExportNaming
import io.celox.notifvault.util.findMatches
import io.celox.notifvault.util.shareExport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import io.celox.notifvault.notif.IMAGE_PLACEHOLDER
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface ChatItem {
    data class DayHeader(val key: Long, val label: String) : ChatItem
    /** [showSender] is true only for the first bubble of a sender run (group chats). */
    data class Bubble(val msg: CapturedMessage, val showSender: Boolean) : ChatItem
}

/** Build date separators + sender-run grouping once, off the composition hot path. */
private fun buildChatItems(messages: List<CapturedMessage>): List<ChatItem> {
    val out = ArrayList<ChatItem>(messages.size + 8)
    var lastDay = Long.MIN_VALUE
    var lastSender: String? = null
    for (m in messages) {
        val day = dayKey(m.messageTime)
        if (day != lastDay) {
            out += ChatItem.DayHeader(day, formatDayHeader(m.messageTime))
            lastDay = day
            lastSender = null // re-show the sender after a date break
        }
        val showSender = m.isGroup && m.sender != lastSender
        out += ChatItem.Bubble(m, showSender)
        lastSender = m.sender
    }
    return out
}

/** How long a bubble stays outlined after a jump landed on it. */
private const val HIGHLIGHT_MS = 1800L

/** Bring [index] into view with some context above it, instead of glued to the top edge. */
private suspend fun LazyListState.showItem(index: Int, animate: Boolean) {
    val offset = -layoutInfo.viewportSize.height / 3
    if (animate) animateScrollToItem(index, offset) else scrollToItem(index, offset)
}

private fun indexOfMessage(items: List<ChatItem>, id: String?): Int? =
    if (id == null) null
    else items.indexOfFirst { it is ChatItem.Bubble && it.msg.id == id }.takeIf { it >= 0 }

/**
 * @param focusId message to open at (and outline) instead of the newest one.
 * @param initialQuery opens the in-chat search with this text (coming from a search result).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    vm: VaultViewModel,
    conversationKey: String,
    pkg: String,
    focusId: String? = null,
    initialQuery: String = "",
    onBack: () -> Unit
) {
    // remember keyed by chat so the Flow isn't rebuilt (and the collection reset) on every recomposition.
    val messages by remember(conversationKey, pkg) { vm.messagesFor(conversationKey, pkg) }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    // Which bubbles carry a picture. Ids only — the blobs are fetched per visible bubble.
    val imageIds by remember(conversationKey, pkg) { vm.attachmentIdsFor(conversationKey, pkg) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val withImage = remember(imageIds) { imageIds.toSet() }

    // The chat's display title is the latest title we captured for it (it can change over time).
    val title = messages.lastOrNull()?.conversation ?: ""
    val chatItems = remember(messages) { buildChatItems(messages) }
    val listState = rememberLazyListState()
    var confirmDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Open at the newest message (chat convention), but only once the data first arrives —
    // so we don't yank the user back to the bottom while they scroll through history.
    // Saveable, like the list position itself: a rotation must not throw the reader back either.
    var initialized by rememberSaveable(conversationKey, pkg) { mutableStateOf(false) }
    // The message the last jump landed on, and the one currently outlined because of it.
    var cursorId by rememberSaveable(conversationKey, pkg) { mutableStateOf<String?>(null) }
    var highlightId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(chatItems.size) {
        if (!initialized && chatItems.isNotEmpty()) {
            val focus = focusId?.let { indexOfMessage(chatItems, it) }
            if (focus != null) {
                listState.showItem(focus, animate = false)
                cursorId = focusId
                highlightId = focusId
            } else {
                listState.scrollToItem(chatItems.lastIndex)
            }
            initialized = true
        }
    }
    LaunchedEffect(highlightId) {
        if (highlightId != null) {
            delay(HIGHLIGHT_MS)
            highlightId = null
        }
    }

    // Deleted and edited messages: jump between them, or show only them.
    val deletedCount = remember(messages) { messages.count { it.deletionSuspected } }
    val editedCount = remember(messages) { messages.count { it.editSuperseded } }
    var pickedKind by rememberSaveable(conversationKey, pkg) { mutableStateOf(FlaggedKind.ALL) }
    // There is only something to pick while the chat has both kinds.
    val kind = if (deletedCount > 0 && editedCount > 0) pickedKind else FlaggedKind.ALL
    val flagged = remember(messages, kind) { FlaggedFilter.flagged(messages, kind) }
    var filterOn by rememberSaveable(conversationKey, pkg) { mutableStateOf(false) }
    val onlyFlagged = filterOn && flagged.isNotEmpty()
    val flaggedItems = remember(flagged) { buildChatItems(flagged) }
    // Its own state, so leaving the filter returns to the exact spot in the full chat.
    val filteredState = rememberLazyListState()
    LaunchedEffect(onlyFlagged, kind) {
        if (onlyFlagged) filteredState.scrollToItem(flaggedItems.lastIndex)
    }
    val shownItems = if (onlyFlagged) flaggedItems else chatItems
    val shownState = if (onlyFlagged) filteredState else listState

    // Search within this chat (or, with the filter on, within what it shows).
    var searchOpen by rememberSaveable(conversationKey, pkg) { mutableStateOf(initialQuery.isNotBlank()) }
    var query by rememberSaveable(conversationKey, pkg) { mutableStateOf(initialQuery) }
    var typed by remember { mutableIntStateOf(0) }
    val activeQuery = if (searchOpen) query.trim() else ""

    // What the arrows walk through: the hits while searching, otherwise the deleted/edited messages.
    val marks = remember(shownItems, searchOpen, activeQuery, kind) {
        shownItems.indices.filter { i ->
            val m = (shownItems[i] as? ChatItem.Bubble)?.msg
            when {
                m == null -> false
                searchOpen -> findMatches(m.text, activeQuery).isNotEmpty()
                else -> FlaggedFilter.matches(m, kind)
            }
        }
    }
    val reducedMotion = rememberReducedMotion()

    fun jumpTo(id: String, items: List<ChatItem>, state: LazyListState, animate: Boolean) {
        val index = indexOfMessage(items, id) ?: return
        cursorId = id
        highlightId = id
        scope.launch { state.showItem(index, animate && !reducedMotion) }
    }

    // While typing, show the newest hit right away. Not for a query handed in from outside:
    // that one comes with the message to open at.
    LaunchedEffect(typed) {
        if (typed == 0) return@LaunchedEffect
        delay(250)
        marks.lastOrNull()?.let {
            jumpTo((shownItems[it] as ChatItem.Bubble).msg.id, shownItems, shownState, animate = false)
        }
    }

    fun closeSearch() {
        searchOpen = false
        query = ""
    }
    BackHandler(enabled = onlyFlagged || searchOpen) {
        if (searchOpen) closeSearch() else filterOn = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searchOpen) SearchField(
                        query = query,
                        onQueryChange = { query = it; typed++ },
                        // Opened with a query: the reader came to read, keep the keyboard away.
                        autoFocus = query.isEmpty()
                    ) else Column {
                        Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            pluralStringResource(R.plurals.chat_message_count, messages.size, messages.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (searchOpen) closeSearch() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.chat_back))
                    }
                },
                actions = {
                    if (searchOpen) {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, stringResource(R.string.search_clear))
                        }
                        return@TopAppBar
                    }
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Default.Search, stringResource(R.string.chat_search))
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.DeleteOutline, stringResource(R.string.chat_delete))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, stringResource(R.string.chat_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_share_csv)) },
                                onClick = {
                                    menuOpen = false
                                    val snapshot = messages
                                    scope.launch {
                                        shareExport(context, snapshot, csv = true, fileBaseName = exportName(title))
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_share_json)) },
                                onClick = {
                                    menuOpen = false
                                    val snapshot = messages
                                    scope.launch {
                                        shareExport(context, snapshot, csv = false, fileBaseName = exportName(title))
                                    }
                                }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (flagged.isNotEmpty() || searchOpen) {
                val cursor = remember(shownItems, cursorId) { indexOfMessage(shownItems, cursorId) }
                val nav by remember(marks, cursor, shownState) {
                    derivedStateOf {
                        val visible = shownState.layoutInfo.visibleItemsInfo
                        val first = visible.firstOrNull()?.index ?: 0
                        val last = visible.lastOrNull()?.index ?: 0
                        Triple(
                            JumpNav.older(marks, cursor, first, last),
                            JumpNav.newer(marks, cursor, first, last),
                            JumpNav.position(marks, cursor, first, last)
                        )
                    }
                }
                val (older, newer, position) = nav
                fun jump(index: Int?): (() -> Unit)? = index?.let {
                    { jumpTo((shownItems[it] as ChatItem.Bubble).msg.id, shownItems, shownState, animate = true) }
                }
                JumpBar(
                    status = when {
                        searchOpen && activeQuery.isEmpty() -> ""
                        searchOpen && marks.isEmpty() -> stringResource(R.string.search_no_hits)
                        searchOpen && position != null ->
                            stringResource(R.string.search_position, position, marks.size)
                        searchOpen -> pluralStringResource(R.plurals.home_search_hits, marks.size, marks.size)
                        onlyFlagged -> stringResource(R.string.chat_tap_for_context)
                        // With both kinds present the chips already name and count them.
                        deletedCount > 0 && editedCount > 0 ->
                            position?.let { stringResource(R.string.search_position, it, marks.size) }.orEmpty()
                        position != null -> stringResource(
                            if (deletedCount > 0) R.string.chat_deleted_position else R.string.chat_edited_position,
                            position, marks.size
                        )
                        else -> pluralStringResource(
                            if (deletedCount > 0) R.plurals.chat_deleted_count else R.plurals.chat_edited_count,
                            marks.size, marks.size
                        )
                    },
                    deletedCount = deletedCount,
                    editedCount = editedCount,
                    kind = kind,
                    onPickKind = { pickedKind = if (kind == it) FlaggedKind.ALL else it },
                    onlyFlagged = onlyFlagged,
                    onToggleFilter = { filterOn = !onlyFlagged },
                    showArrows = searchOpen || !onlyFlagged,
                    olderLabel = stringResource(if (searchOpen) R.string.search_prev else R.string.chat_prev_flagged),
                    newerLabel = stringResource(if (searchOpen) R.string.search_next else R.string.chat_next_flagged),
                    onOlder = jump(older),
                    onNewer = jump(newer)
                )
            }
        }
    ) { pad ->
        key(onlyFlagged) {
            LazyColumn(
                state = shownState,
                modifier = Modifier.padding(pad).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(
                    items = shownItems,
                    key = {
                        when (it) {
                            is ChatItem.DayHeader -> "h${it.key}"
                            is ChatItem.Bubble -> it.msg.id
                        }
                    },
                    contentType = { it::class }
                ) { item ->
                    Box(
                        Modifier.animateItem(
                            fadeInSpec = Motion.effects(),
                            placementSpec = Motion.spatial(),
                            fadeOutSpec = Motion.effects()
                        )
                    ) {
                        when (item) {
                            is ChatItem.DayHeader -> DaySeparator(item.label)
                            is ChatItem.Bubble -> MessageBubble(
                                item.msg,
                                item.showSender,
                                hasImage = item.msg.id in withImage,
                                loadImage = vm::attachmentBytes,
                                query = activeQuery,
                                highlighted = item.msg.id == highlightId,
                                // In the filtered list a tap shows the message in its context.
                                onShowInChat = if (onlyFlagged) {
                                    {
                                        filterOn = false
                                        jumpTo(item.msg.id, chatItems, listState, animate = false)
                                    }
                                } else null
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.chat_delete_title)) },
            text = {
                Text(pluralStringResource(R.plurals.chat_delete_body, messages.size, messages.size, title))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteConversation(conversationKey, pkg)
                    onBack()
                }) { Text(stringResource(R.string.chat_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.chat_cancel)) }
            }
        )
    }
}

/** Bottom bar of a chat: what to step through, position, filter, previous/next. */
@Composable
private fun JumpBar(
    status: String,
    deletedCount: Int,
    editedCount: Int,
    kind: FlaggedKind,
    onPickKind: (FlaggedKind) -> Unit,
    onlyFlagged: Boolean,
    onToggleFilter: () -> Unit,
    showArrows: Boolean,
    olderLabel: String,
    newerLabel: String,
    onOlder: (() -> Unit)?,
    onNewer: (() -> Unit)?
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth()
                // Above the keyboard while searching, above the navigation bar otherwise.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (deletedCount > 0 && editedCount > 0) {
                KindChip(
                    Icons.Outlined.Block, deletedCount, stringResource(R.string.chat_label_deleted),
                    selected = kind == FlaggedKind.DELETED
                ) { onPickKind(FlaggedKind.DELETED) }
                Spacer(Modifier.width(8.dp))
                KindChip(
                    Icons.Outlined.Edit, editedCount, stringResource(R.string.chat_label_edited),
                    selected = kind == FlaggedKind.EDITED
                ) { onPickKind(FlaggedKind.EDITED) }
            }
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 16.dp)
            )
            if (deletedCount > 0 || editedCount > 0) {
                FilledIconToggleButton(
                    checked = onlyFlagged,
                    onCheckedChange = { onToggleFilter() },
                    colors = IconButtonDefaults.filledIconToggleButtonColors(containerColor = Color.Transparent)
                ) {
                    Icon(Icons.Default.FilterList, stringResource(R.string.chat_only_flagged))
                }
            }
            if (showArrows) {
                IconButton(onClick = { onOlder?.invoke() }, enabled = onOlder != null) {
                    Icon(Icons.Default.KeyboardArrowUp, olderLabel)
                }
                IconButton(onClick = { onNewer?.invoke() }, enabled = onNewer != null) {
                    Icon(Icons.Default.KeyboardArrowDown, newerLabel)
                }
            }
        }
    }
}

/** Icon + count; the wording goes to TalkBack only, both chips have to fit beside the arrows. */
@Composable
private fun KindChip(icon: ImageVector, count: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text("$count") },
        leadingIcon = { Icon(icon, label, Modifier.size(18.dp)) }
    )
}

/** Search input living in the top bar. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, autoFocus: Boolean) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (autoFocus) focus.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        placeholder = { Text(stringResource(R.string.chat_search)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        )
    )
}

/**
 * The picture stored with a message. Loaded and decoded off the main thread, and only for a
 * bubble that is actually composed — a chat full of images must not pull every blob out of the
 * database to draw a list.
 */
@Composable
private fun AttachmentImage(messageId: String, load: suspend (String) -> ByteArray?) {
    var image by remember(messageId) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(messageId) {
        image = withContext(Dispatchers.IO) {
            runCatching {
                load(messageId)?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }.getOrNull()
        }
    }
    image?.let {
        Image(
            bitmap = it,
            contentDescription = stringResource(R.string.chat_image_cd),
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        )
    }
}

@Composable
private fun DaySeparator(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = RoundedCornerShape(50)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    m: CapturedMessage,
    showSender: Boolean,
    hasImage: Boolean = false,
    loadImage: suspend (String) -> ByteArray? = { null },
    query: String = "",
    highlighted: Boolean = false,
    onShowInChat: (() -> Unit)? = null
) {
    val deleted = m.deletionSuspected
    val edited = m.editSuperseded
    // Deleted wins visually over edited (an edited-then-deleted message shows as deleted).
    val bubbleColor = when {
        deleted -> MaterialTheme.colorScheme.errorContainer
        edited -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val onBubble = when {
        deleted -> MaterialTheme.colorScheme.onErrorContainer
        edited -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val outline by animateColorAsState(
        if (highlighted) MaterialTheme.colorScheme.primary else Color.Transparent,
        Motion.effects(),
        label = "jumpHighlight"
    )

    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var menuOpen by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    // Resolved in composition: the menu's onClick lambdas below are not composable.
    val clipLabel = stringResource(R.string.chat_clip_label)
    val shareChooserTitle = stringResource(R.string.chat_share_chooser)

    Column(Modifier.fillMaxWidth().padding(top = if (showSender) 6.dp else 0.dp)) {
        Box {
            // Received bubbles are start-aligned with a small top-left "tail".
            Surface(
                color = bubbleColor,
                contentColor = onBubble,
                shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
                border = BorderStroke(2.dp, outline),
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .combinedClickable(
                        onClickLabel = onShowInChat?.let { stringResource(R.string.chat_show_in_chat) },
                        onClick = { onShowInChat?.invoke() },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuOpen = true
                        }
                    )
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (showSender) {
                        Text(
                            m.sender,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = identityColor(m.sender)
                        )
                    }
                    if (hasImage) {
                        AttachmentImage(m.id, loadImage)
                        Spacer(Modifier.height(6.dp))
                    }
                    // A caption is an ordinary message text; only a picture that arrived without
                    // one carries the placeholder, and repeating that under the image is noise.
                    if (!(hasImage && m.text == IMAGE_PLACEHOLDER)) {
                        // A filled marker, not just an accent color: it has to stay readable on all
                        // three bubble colors.
                        val hit = SpanStyle(
                            background = MaterialTheme.colorScheme.primary,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Text(
                            remember(m.text, query, hit) { highlight(m.text, query, hit) },
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (deleted || edited) {
                            Icon(
                                if (deleted) Icons.Outlined.Block else Icons.Outlined.Edit,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 4.dp).size(14.dp),
                                tint = onBubble.copy(alpha = 0.7f)
                            )
                            Text(
                                if (deleted) stringResource(R.string.chat_label_deleted)
                                else stringResource(R.string.chat_label_edited),
                                style = MaterialTheme.typography.labelSmall,
                                color = onBubble.copy(alpha = 0.7f),
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Start
                            )
                        }
                        Text(
                            formatClock(m.messageTime),
                            style = MaterialTheme.typography.labelSmall,
                            color = onBubble.copy(alpha = 0.7f)
                        )
                    }
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_copy)) },
                    onClick = { menuOpen = false; copySensitive(context, clipLabel, m.text) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_share)) },
                    onClick = {
                        menuOpen = false
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, m.text)
                        }
                        context.startActivity(Intent.createChooser(share, shareChooserTitle))
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_details)) },
                    onClick = { menuOpen = false; showDetails = true }
                )
            }
        }
    }

    if (showDetails) {
        MessageDetailsDialog(m) { showDetails = false }
    }
}

/** Copy to the clipboard, flagged sensitive (API 33+) so the OS suppresses the preview. */
private fun copySensitive(context: android.content.Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescriptionCompat.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}

// ClipDescription.EXTRA_IS_SENSITIVE is API 33; the string constant is stable, so reference
// it in a way that compiles against minSdk 26.
private object ClipDescriptionCompat {
    const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
}

@Composable
private fun MessageDetailsDialog(m: CapturedMessage, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_details_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DetailRow(stringResource(R.string.chat_detail_sender), m.sender)
                DetailRow(stringResource(R.string.chat_detail_app), m.appLabel)
                DetailRow(stringResource(R.string.chat_detail_sent), formatTimestamp(m.messageTime))
                // capturedAt is the forensic anchor: when *we* saved it, independent of the
                // sender-controlled message timestamp.
                DetailRow(stringResource(R.string.chat_detail_captured), formatTimestamp(m.capturedAt))
                if (m.deletionSuspected) {
                    DetailRow(stringResource(R.string.chat_detail_status), stringResource(R.string.chat_detail_status_deleted))
                } else if (m.editSuperseded) {
                    DetailRow(stringResource(R.string.chat_detail_status), stringResource(R.string.chat_detail_status_edited))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_close)) } }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Safe file base name for a per-chat export ("Anna & Ben 👨‍👩‍👧" → kleene-petze_Anna_Ben). */
private fun exportName(title: String): String = ExportNaming.chatExportBase(title)

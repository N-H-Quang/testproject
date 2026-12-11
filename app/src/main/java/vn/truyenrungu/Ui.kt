@file:OptIn(ExperimentalMaterial3Api::class)

package vn.truyenrungu

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ---------- Giao diện tối, dịu mắt khi đi ngủ ----------
private val Night = darkColorScheme(
    primary = Color(0xFFB8A6F0),
    onPrimary = Color(0xFF1C1640),
    primaryContainer = Color(0xFF2E2A55),
    onPrimaryContainer = Color(0xFFE5DEFF),
    secondary = Color(0xFF8FB3E0),
    background = Color(0xFF0C0D17),
    onBackground = Color(0xFFD9D7E8),
    surface = Color(0xFF12131F),
    onSurface = Color(0xFFD9D7E8),
    surfaceVariant = Color(0xFF1C1E2E),
    onSurfaceVariant = Color(0xFFA9A7BC),
    surfaceContainer = Color(0xFF161827),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Night, content = content)

sealed interface Screen {
    data object Home : Screen
    data class Audio(val book: AudioBook) : Screen
    data class Reader(val book: TextBook) : Screen
}

// ---------- Trạng thái trình phát sách nói ----------
data class PlayerUi(
    val bookId: String? = null,
    val index: Int = 0,
    val chapterTitle: String = "",
    val bookTitle: String = "",
    val playing: Boolean = false,
    val pos: Long = 0,
    val dur: Long = 0,
    val speed: Float = 1f,
)

@Composable
fun rememberPlayerUi(c: MediaController?): PlayerUi {
    var ui by remember { mutableStateOf(PlayerUi()) }
    LaunchedEffect(c) {
        while (true) {
            ui = if (c == null || !c.isConnected || c.mediaItemCount == 0) PlayerUi() else {
                val item = c.currentMediaItem
                PlayerUi(
                    bookId = item?.mediaId?.substringBefore('|')?.ifEmpty { null },
                    index = c.currentMediaItemIndex,
                    chapterTitle = item?.mediaMetadata?.title?.toString() ?: "",
                    bookTitle = item?.mediaMetadata?.albumTitle?.toString() ?: "",
                    playing = c.playWhenReady && c.playbackState != Player.STATE_ENDED && c.playbackState != Player.STATE_IDLE,
                    pos = c.currentPosition.coerceAtLeast(0),
                    dur = c.duration.coerceAtLeast(0),
                    speed = c.playbackParameters.speed,
                )
            }
            delay(500)
        }
    }
    return ui
}

fun playAudioBook(c: MediaController, book: AudioBook, chapter: Int, posMs: Long) {
    ReaderService.pauseIfActive()
    Store.upsertAudio(book)
    val items = book.chapters.mapIndexed { i, ch ->
        MediaItem.Builder()
            .setMediaId("${book.id}|$i")
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(ch.url)).build())
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(ch.title).setArtist(book.author).setAlbumTitle(book.title).build(),
            )
            .build()
    }
    c.setMediaItems(items, chapter.coerceIn(0, items.lastIndex), posMs)
    c.prepare()
    c.play()
}

fun fmt(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// ---------- Khung chính ----------
@Composable
fun AppRoot(controller: MediaController?) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var showTimer by remember { mutableStateOf(false) }
    val player = rememberPlayerUi(controller)
    val reader by ReaderService.state.collectAsState()

    BackHandler(enabled = screen !is Screen.Home) { screen = Screen.Home }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                MiniPlayer(
                    player = player,
                    reader = reader,
                    controller = controller,
                    onOpen = { isReader ->
                        val target: Screen? = if (isReader) {
                            Store.textBooks.value.firstOrNull { it.id == reader.bookId }?.let { Screen.Reader(it) }
                        } else {
                            Store.audioBooks.value.firstOrNull { it.id == player.bookId }?.let { Screen.Audio(it) }
                        }
                        if (target != null) screen = target
                    },
                    onTimer = { showTimer = true },
                )
                if (screen is Screen.Home) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        NavigationBarItem(
                            selected = tab == 0, onClick = { tab = 0 },
                            icon = { Icon(Icons.Filled.Bookmarks, null) }, label = { Text("Thư viện") },
                        )
                        NavigationBarItem(
                            selected = tab == 1, onClick = { tab = 1 },
                            icon = { Icon(Icons.Filled.Explore, null) }, label = { Text("Khám phá") },
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (val s = screen) {
                Screen.Home -> if (tab == 0) {
                    LibraryScreen(
                        onOpenAudio = { screen = Screen.Audio(it) },
                        onOpenText = { screen = Screen.Reader(it) },
                        onDiscover = { tab = 1 },
                    )
                } else {
                    DiscoverScreen(onOpen = { screen = Screen.Audio(it) })
                }
                is Screen.Audio -> AudioDetailScreen(s.book, controller, player, onTimer = { showTimer = true }) {
                    screen = Screen.Home
                }
                is Screen.Reader -> TextReaderScreen(s.book, onTimer = { showTimer = true }) { screen = Screen.Home }
            }
        }
    }
    if (showTimer) SleepTimerDialog { showTimer = false }
}

// ---------- Thanh phát nhỏ ----------
@Composable
fun MiniPlayer(
    player: PlayerUi,
    reader: ReaderState,
    controller: MediaController?,
    onOpen: (isReader: Boolean) -> Unit,
    onTimer: () -> Unit,
) {
    val showReader = reader.bookId != null && (reader.playing || player.bookId == null || !player.playing)
    val showAudio = !showReader && player.bookId != null
    if (!showReader && !showAudio) return
    val remaining by SleepTimer.remainingMs.collectAsState()
    val eoc by SleepTimer.endOfChapter.collectAsState()
    val playing = if (showReader) reader.playing else player.playing

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable { onOpen(showReader) },
    ) {
        Column {
            if (showAudio && player.dur > 0) {
                LinearProgressIndicator(
                    progress = { (player.pos.toFloat() / player.dur).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (showReader) Icons.Filled.RecordVoiceOver else Icons.Filled.Headphones, null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (showReader) reader.title else player.bookTitle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (showReader) "Đoạn ${reader.index + 1}/${reader.total}" else player.chapterTitle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onTimer) {
                    Icon(Icons.Filled.Bedtime, "Hẹn giờ", Modifier.size(20.dp))
                    when {
                        remaining > 0 -> Text(" ${(remaining + 59_999) / 60_000}'")
                        eoc -> Text(" Hết ch.")
                    }
                }
                IconButton(onClick = {
                    if (showReader) ReaderService.toggle()
                    else controller?.let { if (it.playWhenReady) it.pause() else it.play() }
                }) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Tạm dừng" else "Phát")
                }
            }
        }
    }
}

// ---------- Hẹn giờ ngủ ----------
@Composable
fun SleepTimerDialog(onDismiss: () -> Unit) {
    val remaining by SleepTimer.remainingMs.collectAsState()
    val eoc by SleepTimer.endOfChapter.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Bedtime, null) },
        title = { Text("Hẹn giờ tắt") },
        text = {
            Column {
                Text(
                    when {
                        remaining > 0 -> "Còn ${fmt(remaining)} sẽ tự tắt."
                        eoc -> "Sẽ tắt khi hết chương hiện tại."
                        else -> "Chưa hẹn giờ."
                    },
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(12.dp))
                listOf(10, 15, 20, 30, 45, 60, 90, 120).chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { m ->
                            OutlinedButton(
                                onClick = { SleepTimer.start(m); onDismiss() },
                                modifier = Modifier.weight(1f).padding(2.dp),
                                contentPadding = PaddingValues(0.dp),
                            ) { Text("$m'") }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { SleepTimer.startEndOfChapter(); onDismiss() },
                    modifier = Modifier.fillMaxWidth().padding(2.dp),
                ) { Text("Hết chương này") }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Âm lượng nhỏ dần trong 1 phút cuối rồi tự dừng.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
        dismissButton = {
            if (remaining > 0 || eoc) TextButton(onClick = { SleepTimer.cancel(); onDismiss() }) { Text("Huỷ hẹn giờ") }
        },
    )
}

// ---------- Thư viện ----------
@Composable
fun LibraryScreen(onOpenAudio: (AudioBook) -> Unit, onOpenText: (TextBook) -> Unit, onDiscover: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val audios by Store.audioBooks.collectAsState()
    val texts by Store.textBooks.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    val pickText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            msg = null
            scope.launch {
                try {
                    onOpenText(TextImport.import(ctx, uri))
                } catch (e: Exception) {
                    msg = "Không nhập được: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val b = createLocalAudioBook(ctx, uris)
            Store.upsertAudio(b)
            onOpenAudio(b)
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Truyện Ru Ngủ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { pickText.launch(arrayOf("text/plain", "application/epub+zip", "application/octet-stream")) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Truyện chữ")
                }
                OutlinedButton(onClick = { pickAudio.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AudioFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("File audio")
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            msg?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        }

        if (audios.isEmpty() && texts.isEmpty()) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Bắt đầu thế nào?", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• Truyện chữ: chọn tệp .txt hoặc .epub (truyện tiếng Việt), máy sẽ đọc to bằng giọng tiếng Việt.\n" +
                            "• File audio: chọn các tệp mp3/m4a sách nói có sẵn trong máy, app tự xếp thành các phần.\n" +
                            "• Khám phá: hàng nghìn sách nói miễn phí từ LibriVox (chủ yếu tiếng Anh).\n" +
                            "• Bấm biểu tượng mặt trăng để hẹn giờ tắt khi ngủ.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onDiscover) { Text("Mở Khám phá") }
                }
            }
        }

        if (texts.isNotEmpty()) {
            item { SectionTitle("Truyện chữ · máy đọc") }
            items(texts, key = { it.id }) { b ->
                val pct = if (b.totalChunks > 0) Store.textProgress(b.id) * 100 / b.totalChunks else 0
                BookRow(
                    icon = Icons.Filled.RecordVoiceOver, title = b.title, subtitle = "Đã nghe $pct% · ${b.totalChunks} đoạn",
                    onClick = { onOpenText(b) },
                    onDelete = {
                        confirm = b.title to {
                            if (ReaderService.state.value.bookId == b.id) ReaderService.stop()
                            Store.removeText(b.id)
                        }
                    },
                )
            }
        }
        if (audios.isNotEmpty()) {
            item { SectionTitle("Sách nói") }
            items(audios, key = { it.id }) { b ->
                val (c, _) = Store.audioProgress(b.id)
                BookRow(
                    icon = Icons.Filled.Headphones, title = b.title,
                    subtitle = listOf(b.author, "Phần ${c + 1}/${b.chapters.size}").filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = { onOpenAudio(b) },
                    onDelete = { confirm = b.title to { Store.removeAudio(b.id) } },
                )
            }
        }
    }

    confirm?.let { (title, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Xoá khỏi thư viện?") },
            text = { Text(title) },
            confirmButton = { TextButton(onClick = { action(); confirm = null }) { Text("Xoá") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Huỷ") } },
        )
    }
}

@Composable
fun SectionTitle(t: String) {
    Text(
        t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

@Composable
fun BookRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (subtitle.isNotBlank()) Text(
                subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onDelete != null) IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, "Xoá", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------- Khám phá (LibriVox) ----------
object DiscoverCache {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<AudioBook>>(emptyList())
    var loaded = false
}

@Composable
fun DiscoverScreen(onOpen: (AudioBook) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val presets = listOf("Andersen", "Grimm", "Aesop", "Verne", "Doyle", "Dickens", "Tolstoy", "Austen", "Twain", "Kipling")

    fun load(block: suspend () -> List<AudioBook>) {
        scope.launch {
            loading = true
            error = null
            try {
                DiscoverCache.results = block()
                DiscoverCache.loaded = true
                if (DiscoverCache.results.isEmpty()) error = "Không tìm thấy kết quả."
            } catch (e: Exception) {
                error = "Lỗi mạng: ${e.message ?: "không rõ"}"
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { if (!DiscoverCache.loaded) load { LibriVox.byAuthor("Andersen") } }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Khám phá sách nói", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Nguồn LibriVox: sách nói miễn phí, bản quyền công cộng, chủ yếu tiếng Anh.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = DiscoverCache.query,
                onValueChange = { DiscoverCache.query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Tên sách hoặc họ tác giả…") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    val q = DiscoverCache.query
                    if (q.isNotBlank()) load { LibriVox.search(q) }
                }),
            )
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets) { a ->
                    AssistChip(onClick = { DiscoverCache.query = a; load { LibriVox.byAuthor(a) } }, label = { Text(a) })
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        }
        items(DiscoverCache.results, key = { it.id }) { b ->
            BookRow(
                icon = Icons.Filled.Headphones,
                title = b.title,
                subtitle = listOf(b.author, b.language, "${b.chapters.size} phần").filter { it.isNotBlank() }.joinToString(" · "),
                onClick = { onOpen(b) },
            )
        }
    }
}

// ---------- Chi tiết sách nói ----------
@Composable
fun AudioDetailScreen(
    book: AudioBook,
    controller: MediaController?,
    player: PlayerUi,
    onTimer: () -> Unit,
    onBack: () -> Unit,
) {
    val isCurrent = player.bookId == book.id
    val saved = remember(book.id) { Store.audioProgress(book.id) }
    var expanded by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại") } },
            actions = { IconButton(onClick = onTimer) { Icon(Icons.Filled.Bedtime, "Hẹn giờ") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                if (book.author.isNotBlank()) Text(book.author, color = MaterialTheme.colorScheme.primary)
                if (book.description.isNotBlank()) {
                    Text(
                        book.description,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp).clickable { expanded = !expanded },
                    )
                }
                Spacer(Modifier.height(16.dp))
                if (isCurrent) {
                    PlayerControls(controller, player)
                } else {
                    val resume = saved.first > 0 || saved.second > 5_000
                    Button(
                        onClick = { controller?.let { playAudioBook(it, book, saved.first, saved.second) } },
                        enabled = controller != null,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (resume) "Nghe tiếp · phần ${saved.first + 1} (${fmt(saved.second)})" else "Bắt đầu nghe")
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("Danh sách phần (${book.chapters.size})", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
            }
            itemsIndexed(book.chapters) { i, ch ->
                val active = isCurrent && player.index == i
                val durText: (@Composable () -> Unit)? =
                    if (ch.durationSec > 0) { { Text(fmt(ch.durationSec * 1000L)) } } else null
                ListItem(
                    headlineContent = {
                        Text(
                            ch.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    supportingContent = durText,
                    leadingContent = {
                        if (active) Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
                        else Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        controller?.let { c ->
                            if (isCurrent) { c.seekTo(i, 0); c.play() } else playAudioBook(c, book, i, 0)
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun PlayerControls(c: MediaController?, p: PlayerUi) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val speeds = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.25f, 1.5f)
    Column(Modifier.fillMaxWidth()) {
        Text(p.chapterTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Slider(
            value = drag ?: if (p.dur > 0) (p.pos.toFloat() / p.dur).coerceIn(0f, 1f) else 0f,
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { f -> c?.seekTo((f * p.dur).toLong()) }
                drag = null
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmt(p.pos), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                val next = speeds[(speeds.indexOfFirst { it >= p.speed - 0.01f }.coerceAtLeast(0) + 1) % speeds.size]
                c?.setPlaybackSpeed(next)
            }) { Text("Tốc độ ${p.speed}x") }
            Text(fmt(p.dur), style = MaterialTheme.typography.bodySmall)
        }
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { c?.seekToPreviousMediaItem() }) { Icon(Icons.Filled.SkipPrevious, "Phần trước") }
            IconButton(onClick = { c?.let { it.seekTo((it.currentPosition - 10_000).coerceAtLeast(0)) } }) {
                Icon(Icons.Filled.Replay10, "Lùi 10 giây")
            }
            FilledIconButton(
                onClick = { c?.let { if (it.playWhenReady) it.pause() else it.play() } },
                modifier = Modifier.size(64.dp),
            ) {
                Icon(if (p.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(36.dp))
            }
            IconButton(onClick = { c?.let { it.seekTo(it.currentPosition + 30_000) } }) {
                Icon(Icons.Filled.Forward30, "Tới 30 giây")
            }
            IconButton(onClick = { c?.seekToNextMediaItem() }) { Icon(Icons.Filled.SkipNext, "Phần sau") }
        }
    }
}

// ---------- Máy đọc truyện chữ ----------
@Composable
fun TextReaderScreen(book: TextBook, onTimer: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by ReaderService.state.collectAsState()
    val active = st.bookId == book.id
    val chunks by produceState(initialValue = emptyList<String>(), book.id) {
        value = withContext(Dispatchers.IO) { Store.loadChunks(book.id) }
    }
    var localIdx by remember(book.id) { mutableIntStateOf(Store.textProgress(book.id)) }
    val idx = if (active) st.index else localIdx
    var drag by remember { mutableStateOf<Float?>(null) }
    var rate by remember { mutableFloatStateOf(Store.speechRate) }
    val scroll = rememberScrollState()
    LaunchedEffect(idx) { scroll.scrollTo(0) }
    val last = (book.totalChunks - 1).coerceAtLeast(0)

    fun go(i: Int) {
        val j = i.coerceIn(0, last)
        if (active) ReaderService.seek(j) else { Store.setTextProgress(book.id, j); localIdx = j }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại") } },
            actions = { IconButton(onClick = onTimer) { Icon(Icons.Filled.Bedtime, "Hẹn giờ") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        st.error?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(err, color = MaterialTheme.colorScheme.onErrorContainer)
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text("Mở cài đặt giọng nói") }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(24.dp)) {
            Text(
                chunks.getOrNull(idx) ?: "…",
                style = MaterialTheme.typography.titleLarge.copy(lineHeight = 36.sp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
            )
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                "Đoạn ${idx + 1} / ${book.totalChunks}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = (drag ?: idx.toFloat()).coerceIn(0f, last.toFloat().coerceAtLeast(1f)),
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    drag?.let { go(it.roundToInt()) }
                    drag = null
                },
                valueRange = 0f..last.toFloat().coerceAtLeast(1f),
            )
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { go(idx - 10) }) { Icon(Icons.Filled.FastRewind, "Lùi 10 đoạn") }
                IconButton(onClick = { go(idx - 1) }) { Icon(Icons.Filled.SkipPrevious, "Đoạn trước") }
                FilledIconButton(
                    onClick = { if (active) ReaderService.toggle() else ReaderService.play(ctx, book.id) },
                    modifier = Modifier.size(64.dp),
                ) {
                    val playing = active && st.playing
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(36.dp))
                }
                IconButton(onClick = { go(idx + 1) }) { Icon(Icons.Filled.SkipNext, "Đoạn sau") }
                IconButton(onClick = { go(idx + 10) }) { Icon(Icons.Filled.FastForward, "Tới 10 đoạn") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Speed, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text("%.1fx".format(rate), Modifier.width(44.dp), style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = rate,
                    onValueChange = { rate = (it * 10).roundToInt() / 10f },
                    onValueChangeFinished = {
                        Store.speechRate = rate
                        ReaderService.instance?.applyRate()
                    },
                    valueRange = 0.5f..2f,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

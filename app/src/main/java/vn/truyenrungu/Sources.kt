package vn.truyenrungu

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/** LibriVox: sách nói miễn phí, thuộc phạm vi công cộng (public domain). */
object LibriVox {
    private const val BASE = "https://librivox.org/api/feed/audiobooks/?format=json&extended=1&limit=25"

    suspend fun search(query: String): List<AudioBook> = coroutineScope {
        val q = query.trim()
        val byTitle = async { fetch("$BASE&title=" + enc(q)) }
        val byAuthor = async { fetch("$BASE&author=" + enc(q)) }
        (byAuthor.await() + byTitle.await()).distinctBy { it.id }
    }

    suspend fun byAuthor(author: String): List<AudioBook> = fetch("$BASE&author=" + enc(author))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun fetch(url: String): List<AudioBook> = withContext(Dispatchers.IO) {
        val body = httpGet(url)
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext emptyList()
        val arr = obj.optJSONArray("books") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { runCatching { parse(arr.getJSONObject(it)) }.getOrNull() }
    }

    private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)

    private fun parse(o: JSONObject): AudioBook? {
        val sections = o.optJSONArray("sections") ?: return null
        val chapters = (0 until sections.length()).mapNotNull { i ->
            val s = sections.getJSONObject(i)
            val url = s.str("listen_url")
            if (url.isBlank()) null
            else Chapter(
                s.str("title").ifBlank { "Phần ${i + 1}" },
                url.replaceFirst("http://", "https://"),
                s.str("playtime").toIntOrNull() ?: 0,
            )
        }
        if (chapters.isEmpty()) return null
        val authors = o.optJSONArray("authors")
        val author = if (authors == null) "" else (0 until authors.length()).joinToString(", ") {
            val a = authors.getJSONObject(it)
            "${a.str("first_name")} ${a.str("last_name")}".trim()
        }
        val desc = HtmlCompat.fromHtml(o.str("description"), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
        return AudioBook("lv_" + o.str("id"), o.str("title"), author, desc, o.str("language"), chapters)
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 40_000
        c.setRequestProperty("User-Agent", "TruyenRuNgu/1.0 (Android)")
        try {
            val code = c.responseCode
            val stream = (if (code in 200..299) c.inputStream else c.errorStream) ?: return "{}"
            return stream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

fun displayName(ctx: Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

/** Khoá sắp xếp tự nhiên: "Chuong 2" đứng trước "Chuong 10". */
fun naturalKey(s: String): String = Regex("\\d+").replace(s.lowercase()) { it.value.padStart(8, '0') }

/** Tạo một "sách nói" từ các file audio người dùng chọn trên máy. */
fun createLocalAudioBook(ctx: Context, uris: List<Uri>): AudioBook {
    uris.forEach {
        runCatching { ctx.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
    val chapters = uris.map {
        Chapter(displayName(ctx, it)?.substringBeforeLast('.') ?: "Phần", it.toString(), 0)
    }.sortedBy { naturalKey(it.title) }
    val title = if (chapters.size == 1) chapters[0].title else {
        val prefix = chapters.map { it.title }.reduce { a, b -> a.commonPrefixWith(b) }
            .trimEnd(' ', '-', '_', '.', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
        if (prefix.length >= 3) prefix else "Sách nói của tôi (${chapters.size} phần)"
    }
    return AudioBook("local_" + System.currentTimeMillis(), title, "Tệp trên máy", "", "", chapters)
}

/** Nhập truyện chữ TXT / EPUB, cắt thành các đoạn ngắn để máy đọc. */
object TextImport {
    suspend fun import(ctx: Context, uri: Uri): TextBook = withContext(Dispatchers.IO) {
        val name = displayName(ctx, uri) ?: "Truyện"
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Không đọc được tệp")
        val isEpub = name.endsWith(".epub", ignoreCase = true) ||
            (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
        val (title, text) = if (isEpub) epub(bytes, name) else name.substringBeforeLast('.') to decode(bytes)
        val chunks = chunk(text)
        if (chunks.isEmpty()) error("Tệp không có nội dung chữ")
        Store.addText(title, chunks)
    }

    private fun decode(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
            String(b, 3, b.size - 3, Charsets.UTF_8)
        else -> String(b, Charsets.UTF_8)
    }

    private fun epub(bytes: ByteArray, fileName: String): Pair<String, String> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) files[e.name] = z.readBytes()
            }
        }
        val container = files["META-INF/container.xml"]?.toString(Charsets.UTF_8) ?: error("EPUB không hợp lệ")
        val opfPath = Regex("full-path\\s*=\\s*\"([^\"]+)\"").find(container)?.groupValues?.get(1)
            ?: error("EPUB không hợp lệ")
        val opf = files[opfPath]?.toString(Charsets.UTF_8) ?: error("EPUB không hợp lệ")
        val base = opfPath.substringBeforeLast('/', "")

        val manifest = HashMap<String, String>()
        Regex("<item\\b[^>]*>").findAll(opf).forEach { m ->
            val id = attr(m.value, "id")
            val href = attr(m.value, "href")
            if (id != null && href != null) manifest[id] = href
        }
        val spine = Regex("<itemref\\b[^>]*>").findAll(opf).mapNotNull { attr(it.value, "idref") }.toList()
        val title = Regex("<dc:title[^>]*>([\\s\\S]*?)</dc:title>").find(opf)?.groupValues?.get(1)
            ?.let { htmlToText(it).trim() }?.ifBlank { null } ?: fileName.substringBeforeLast('.')

        val sb = StringBuilder()
        for (id in spine) {
            val href = manifest[id] ?: continue
            val path = resolve(base, Uri.decode(href.substringBefore('#')))
            val html = files[path]?.toString(Charsets.UTF_8) ?: continue
            sb.append(htmlToText(html)).append("\n\n")
        }
        return title to sb.toString()
    }

    private fun attr(tag: String, name: String): String? =
        Regex("\\s$name\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1)

    private fun resolve(base: String, href: String): String {
        val parts = ArrayList<String>()
        if (base.isNotEmpty()) parts.addAll(base.split('/'))
        for (p in href.split('/')) when (p) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts.add(p)
        }
        return parts.joinToString("/")
    }

    private fun htmlToText(html: String): String {
        val cleaned = html
            .replace(Regex("(?is)<head\\b.*?</head>"), "")
            .replace(Regex("(?is)<script\\b.*?</script>"), "")
            .replace(Regex("(?is)<style\\b.*?</style>"), "")
        return HtmlCompat.fromHtml(cleaned, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().replace('\uFFFC', ' ')
    }

    /** Cắt văn bản thành các đoạn ≤ max ký tự, ưu tiên ngắt ở cuối câu. */
    fun chunk(text: String, max: Int = 400): List<String> {
        val out = ArrayList<String>()
        val paragraphs = text.split(Regex("\\r?\\n"))
            .map { it.replace(Regex("[\\t\\u00A0 ]+"), " ").trim() }
            .filter { it.isNotEmpty() }
        for (p in paragraphs) {
            if (p.length <= max) { out.add(p); continue }
            val sb = StringBuilder()
            for (s in p.split(Regex("(?<=[.!?…;:])\\s+"))) {
                if (sb.isNotEmpty() && sb.length + s.length + 1 > max) { out.add(sb.toString()); sb.setLength(0) }
                if (s.length > max) {
                    if (sb.isNotEmpty()) { out.add(sb.toString()); sb.setLength(0) }
                    s.chunked(max).forEach { out.add(it) }
                    continue
                }
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(s)
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
        }
        return out
    }
}

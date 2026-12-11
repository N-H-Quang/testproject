package vn.truyenrungu

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class App : Application() {
    companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

data class Chapter(val title: String, val url: String, val durationSec: Int)

data class AudioBook(
    val id: String,
    val title: String,
    val author: String,
    val description: String,
    val language: String,
    val chapters: List<Chapter>,
)

data class TextBook(val id: String, val title: String, val totalChunks: Int)

/** Lưu thư viện + tiến độ nghe trong SharedPreferences, nội dung truyện chữ trong filesDir. */
object Store {
    private lateinit var prefs: SharedPreferences
    private lateinit var textDir: File

    val audioBooks = MutableStateFlow<List<AudioBook>>(emptyList())
    val textBooks = MutableStateFlow<List<TextBook>>(emptyList())

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)
        textDir = File(ctx.filesDir, "texts").apply { mkdirs() }
        audioBooks.value = runCatching {
            val arr = JSONArray(prefs.getString("audio", "[]"))
            (0 until arr.length()).map { audioFromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        textBooks.value = runCatching {
            val arr = JSONArray(prefs.getString("text", "[]"))
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                TextBook(o.getString("id"), o.getString("title"), o.getInt("total"))
            }
        }.getOrDefault(emptyList())
    }

    // ---- Sách nói ----
    @Synchronized
    fun upsertAudio(b: AudioBook) {
        audioBooks.value = listOf(b) + audioBooks.value.filter { it.id != b.id }
        saveAudio()
    }

    @Synchronized
    fun removeAudio(id: String) {
        audioBooks.value = audioBooks.value.filter { it.id != id }
        saveAudio()
        prefs.edit().remove("p_${id}_c").remove("p_${id}_ms").apply()
    }

    fun audioProgress(id: String): Pair<Int, Long> =
        prefs.getInt("p_${id}_c", 0) to prefs.getLong("p_${id}_ms", 0L)

    fun setAudioProgress(id: String, chapter: Int, ms: Long) {
        prefs.edit().putInt("p_${id}_c", chapter).putLong("p_${id}_ms", ms).apply()
    }

    private fun saveAudio() {
        val arr = JSONArray()
        audioBooks.value.forEach { arr.put(audioToJson(it)) }
        prefs.edit().putString("audio", arr.toString()).apply()
    }

    private fun audioToJson(b: AudioBook): JSONObject {
        val ch = JSONArray()
        b.chapters.forEach { ch.put(JSONObject().put("t", it.title).put("u", it.url).put("d", it.durationSec)) }
        return JSONObject().put("id", b.id).put("title", b.title).put("author", b.author)
            .put("desc", b.description).put("lang", b.language).put("chapters", ch)
    }

    private fun audioFromJson(o: JSONObject): AudioBook {
        val ch = o.getJSONArray("chapters")
        return AudioBook(
            o.getString("id"), o.getString("title"), o.optString("author"), o.optString("desc"),
            o.optString("lang"),
            (0 until ch.length()).map {
                val c = ch.getJSONObject(it)
                Chapter(c.getString("t"), c.getString("u"), c.optInt("d"))
            },
        )
    }

    // ---- Truyện chữ (đọc bằng TTS) ----
    @Synchronized
    fun addText(title: String, chunks: List<String>): TextBook {
        val id = "t" + System.currentTimeMillis()
        File(textDir, "$id.txt").writeText(chunks.joinToString("\n"))
        val b = TextBook(id, title, chunks.size)
        textBooks.value = listOf(b) + textBooks.value
        saveText()
        return b
    }

    @Synchronized
    fun removeText(id: String) {
        textBooks.value = textBooks.value.filter { it.id != id }
        File(textDir, "$id.txt").delete()
        saveText()
        prefs.edit().remove("tp_$id").apply()
    }

    fun loadChunks(id: String): List<String> =
        File(textDir, "$id.txt").takeIf { it.exists() }?.readLines() ?: emptyList()

    fun textProgress(id: String): Int = prefs.getInt("tp_$id", 0)
    fun setTextProgress(id: String, index: Int) {
        prefs.edit().putInt("tp_$id", index).apply()
    }

    private fun saveText() {
        val arr = JSONArray()
        textBooks.value.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title).put("total", it.totalChunks)) }
        prefs.edit().putString("text", arr.toString()).apply()
    }

    var speechRate: Float
        get() = prefs.getFloat("rate", 0.9f)
        set(v) { prefs.edit().putFloat("rate", v).apply() }
}

/**
 * Hẹn giờ ngủ dùng chung cho cả sách nói (ExoPlayer) và máy đọc (TTS).
 * Âm lượng giảm dần trong FADE_MS cuối, hết giờ thì phát sự kiện [fire] để dừng.
 */
object SleepTimer {
    const val FADE_MS = 60_000L

    val remainingMs = MutableStateFlow(0L)
    val endOfChapter = MutableStateFlow(false)
    val volume = MutableStateFlow(1f)
    val fire = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var job: Job? = null

    fun start(minutes: Int) {
        cancel()
        val end = SystemClock.elapsedRealtime() + minutes * 60_000L
        job = App.scope.launch {
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                remainingMs.value = left
                volume.value = if (left < FADE_MS) (left.toFloat() / FADE_MS).coerceAtLeast(0.05f) else 1f
                delay(1000)
            }
            remainingMs.value = 0
            fire.tryEmit(Unit)
            delay(800)
            volume.value = 1f
        }
    }

    fun startEndOfChapter() {
        cancel()
        endOfChapter.value = true
    }

    fun cancel() {
        job?.cancel()
        job = null
        remainingMs.value = 0
        endOfChapter.value = false
        volume.value = 1f
    }
}

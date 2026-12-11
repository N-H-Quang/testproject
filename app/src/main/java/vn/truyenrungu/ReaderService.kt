package vn.truyenrungu

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

data class ReaderState(
    val bookId: String? = null,
    val title: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val playing: Boolean = false,
    val error: String? = null,
)

/** Đọc truyện chữ bằng giọng máy (TextToSpeech) ở nền. */
class ReaderService : Service(), TextToSpeech.OnInitListener {
    companion object {
        private const val ACTION_PLAY = "play"
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_ID = "id"
        private const val CHANNEL = "reader"
        private const val NOTIF_ID = 42

        val state = MutableStateFlow(ReaderState())
        var instance: ReaderService? = null
            private set

        fun play(ctx: Context, bookId: String) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, ReaderService::class.java).setAction(ACTION_PLAY).putExtra(EXTRA_ID, bookId),
            )
        }

        fun toggle() {
            instance?.let { if (it.isPlaying) it.pause() else it.resume() }
        }

        fun seek(index: Int) { instance?.seekTo(index) }
        fun pauseIfActive() { instance?.pause() }
        fun stop() { instance?.stopAll() }

        private val HEADING = Regex("^(chương|chuong|chapter|hồi|hoi|quyển|phần)\\s*[\\divxlc]+", RegexOption.IGNORE_CASE)
    }

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingBookId: String? = null
    private var book: TextBook? = null
    private var chunks: List<String> = emptyList()
    private var current = 0
    private var sessionStart = 0
    private var gen = 0
    var isPlaying = false
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Máy đọc truyện", NotificationManager.IMPORTANCE_LOW))
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "truyenrungu:tts").apply { setReferenceCounted(false) }
        tts = TextToSpeech(this, this)
        scope.launch { SleepTimer.fire.collect { pause() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                goForeground()
                intent.getStringExtra(EXTRA_ID)?.let { openAndPlay(it) }
            }
            ACTION_TOGGLE -> if (isPlaying) pause() else resume()
            ACTION_STOP -> stopAll()
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        runCatching {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
        }
    }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            state.value = state.value.copy(error = "Không khởi động được bộ đọc giọng nói (TTS) trên máy.")
            return
        }
        val r = t.setLanguage(Locale("vi", "VN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            state.value = state.value.copy(
                error = "Máy chưa có giọng đọc tiếng Việt. Vào Cài đặt giọng nói, chọn \"Google\" và tải gói Tiếng Việt.",
            )
        }
        t.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val (g, i) = parse(utteranceId) ?: return
                scope.launch { if (g == gen) onChunkStart(i) }
            }

            override fun onDone(utteranceId: String?) {
                val (g, i) = parse(utteranceId) ?: return
                scope.launch { if (g == gen) onChunkDone(i) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onDone(utteranceId)
            }
        })
        t.setSpeechRate(Store.speechRate)
        ready = true
        pendingBookId?.let { pendingBookId = null; openAndPlay(it) }
    }

    private fun parse(id: String?): Pair<Int, Int>? {
        val p = id?.split(':') ?: return null
        if (p.size != 2) return null
        val g = p[0].toIntOrNull() ?: return null
        val i = p[1].toIntOrNull() ?: return null
        return g to i
    }

    private fun openAndPlay(id: String) {
        if (!ready) { pendingBookId = id; return }
        val b = Store.textBooks.value.firstOrNull { it.id == id } ?: return
        PlaybackService.instance?.player?.pause()
        if (book?.id != id) {
            chunks = Store.loadChunks(id)
            book = b
        }
        if (chunks.isEmpty()) return
        speakFrom(Store.textProgress(id).coerceIn(0, chunks.lastIndex))
    }

    private fun speakFrom(i: Int) {
        val t = tts ?: return
        if (chunks.isEmpty()) return
        gen++
        t.stop()
        t.setSpeechRate(Store.speechRate)
        current = i.coerceIn(0, chunks.lastIndex)
        sessionStart = current
        isPlaying = true
        wakeLock?.acquire(4 * 60 * 60 * 1000L)
        enqueue(current, TextToSpeech.QUEUE_FLUSH)
        enqueue(current + 1, TextToSpeech.QUEUE_ADD)
        publish()
    }

    private fun enqueue(i: Int, mode: Int) {
        if (i !in chunks.indices) return
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, SleepTimer.volume.value) }
        tts?.speak(chunks[i], mode, params, "$gen:$i")
    }

    private fun onChunkStart(i: Int) {
        if (!isPlaying) return
        current = i
        book?.let { Store.setTextProgress(it.id, i) }
        // Hẹn giờ "hết chương": dừng khi gặp tiêu đề chương mới.
        if (SleepTimer.endOfChapter.value && i != sessionStart && HEADING.containsMatchIn(chunks[i])) {
            SleepTimer.cancel()
            pause()
            return
        }
        publish()
    }

    private fun onChunkDone(i: Int) {
        if (!isPlaying) return
        if (i >= chunks.lastIndex) {
            isPlaying = false
            wakeLock?.let { if (it.isHeld) it.release() }
            publish()
            return
        }
        enqueue(i + 2, TextToSpeech.QUEUE_ADD)
    }

    fun pause() {
        if (!isPlaying) return
        isPlaying = false
        gen++
        tts?.stop()
        wakeLock?.let { if (it.isHeld) it.release() }
        publish()
    }

    fun resume() {
        if (book == null || chunks.isEmpty()) return
        PlaybackService.instance?.player?.pause()
        speakFrom(current)
    }

    fun seekTo(index: Int) {
        val b = book ?: return
        val i = index.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))
        Store.setTextProgress(b.id, i)
        if (isPlaying) speakFrom(i) else { current = i; publish() }
    }

    fun applyRate() {
        tts?.setSpeechRate(Store.speechRate)
        if (isPlaying) speakFrom(current)
    }

    fun stopAll() {
        pause()
        book = null
        chunks = emptyList()
        state.value = ReaderState(error = state.value.error)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish() {
        val b = book
        state.value = state.value.copy(
            bookId = b?.id, title = b?.title ?: "", index = current, total = chunks.size, playing = isPlaying,
        )
        if (b != null) runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val s = state.value
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, ReaderService::class.java).setAction(ACTION_TOGGLE), flags,
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ReaderService::class.java).setAction(ACTION_STOP), flags,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(s.title.ifEmpty { "Máy đọc truyện" })
            .setContentText(if (s.total > 0) "Đoạn ${s.index + 1}/${s.total}" else "Đang chuẩn bị…")
            .setContentIntent(open)
            .setOngoing(s.playing)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, if (s.playing) "Tạm dừng" else "Đọc tiếp", toggle)
            .addAction(0, "Dừng", stop)
            .build()
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        tts?.stop()
        tts?.shutdown()
        wakeLock?.let { if (it.isHeld) it.release() }
        state.value = ReaderState()
        super.onDestroy()
    }
}

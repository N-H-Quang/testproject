package vn.truyenrungu

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Phát sách nói nền, có thông báo điều khiển trên màn hình khoá / tai nghe. */
class PlaybackService : MediaSessionService() {
    companion object {
        var instance: PlaybackService? = null
            private set
    }

    lateinit var player: ExoPlayer
        private set
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                // URI được gửi qua requestMetadata, dựng lại MediaItem có URI để phát.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { item ->
                        val uri = item.requestMetadata.mediaUri
                        if (uri != null) item.buildUpon().setUri(uri).build() else item
                    }.toMutableList()
                )
            })
            .build()
        instance = this

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && SleepTimer.endOfChapter.value) {
                    player.pause()
                    SleepTimer.cancel()
                }
                saveProgress()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) ReaderService.pauseIfActive()
                saveProgress()
            }
        })

        scope.launch {
            while (isActive) {
                delay(5000)
                if (player.isPlaying) saveProgress()
            }
        }
        scope.launch { SleepTimer.volume.collect { player.volume = it } }
        scope.launch { SleepTimer.fire.collect { player.pause() } }
    }

    private fun saveProgress() {
        val id = player.currentMediaItem?.mediaId?.substringBefore('|') ?: return
        if (id.isEmpty()) return
        Store.setAudioProgress(id, player.currentMediaItemIndex, player.currentPosition)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        saveProgress()
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        instance = null
        super.onDestroy()
    }
}

package com.hvplayer.app

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.hvplayer.app.Prefs.decoderMode

/**
 * Owns the player so background audio + notification controls keep working
 * when the activity leaves. MediaSessionService provides the media
 * notification automatically.
 */
class PlaybackService : MediaSessionService() {

    companion object {
        /**
         * Current ExoPlayer audio session id (0 = not ready yet).
         * PlayerActivity uses it to attach Equalizer / LoudnessEnhancer
         * (volume boost) to this player's audio output.
         */
        @Volatile
        var audioSessionId: Int = 0
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // Decoder mode is read once here, when the service (and its
        // ExoPlayer) is created. Changing the setting therefore applies
        // on the next service restart (e.g. after the app/process is
        // closed and playback starts again), not mid-playback.
        // 0 = hardware (platform default order), 1 = software-preferred.
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
        if (decoderMode == 1) {
            renderersFactory.setMediaCodecSelector(
                MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                    val decoders = MediaCodecUtil.getDecoderInfos(
                        mimeType, requiresSecureDecoder, requiresTunnelingDecoder
                    )
                    // Software codecs first (c2.android.* / OMX.google.*),
                    // hardware decoders remain as fallback in original order.
                    decoders.sortedByDescending { info ->
                        val name = info.name.lowercase()
                        name.startsWith("c2.android") || name.startsWith("omx.google")
                    }
                }
            )
        }

        val player = ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(true)
            // WAKE_LOCK is declared in the manifest; LOCAL covers local
            // files (NETWORK would also need ACCESS_NETWORK_STATE).
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        audioSessionId = player.audioSessionId
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(sessionId: Int) {
                audioSessionId = sessionId
            }
        })

        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        audioSessionId = 0
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}

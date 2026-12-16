package com.hvplayer.app

import android.content.Context
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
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

        /**
         * Auto-retry stage requested by PlayerActivity (see RetryPolicy).
         * Read once when the service creates its ExoPlayer; PlayerActivity
         * restarts the service to apply a new stage.
         */
        @Volatile
        var requestedRetryStage: Int = 0

        /** Stage the running service was actually built with (-1 = none). */
        @Volatile
        var activeRetryStage: Int = -1
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // Decoder mode is read once here, when the service (and its
        // ExoPlayer) is created. Changing it in the player restarts
        // playback at the same position; changing it in Settings
        // applies from the next playback.
        //
        // Honest Media3 meanings (no fake HW+ claim):
        //  HW  = platform hardware decoders in default order.
        //  HW+ = hardware decoders first + extension renderers
        //        preferred (EXTENSION_RENDERER_MODE_PREFER) +
        //        tunneling requested + decoder fallback. The FFmpeg
        //        extension IS bundled (AC3/EAC3/DTS); HW/SW use
        //        EXTENSION_RENDERER_MODE_ON so it fills gaps the
        //        platform decoders cannot handle. Tunneling is
        //        device-dependent and can bypass audio processing
        //        (channel mapping / EQ) and subtitle rendering on
        //        some devices; ExoPlayer falls back when the device
        //        cannot tunnel.
        //  SW  = software codecs (c2.android.* / OMX.google.*) first,
        //        hardware remains as fallback.
        val stage = requestedRetryStage.coerceIn(0, RetryPolicy.MAX_STAGE)
        activeRetryStage = stage
        val retry = RetryPolicy.configForStage(stage)
        // Stage 2 forces software decoding; stage 3 is plain defaults.
        // The user's saved decoder preference is never overwritten.
        val mode = if (retry.forceSoftwareDecoder) Prefs.DECODER_SW else decoderMode
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                val builder = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                if (!retry.disableAudioProcessor) {
                    // Stereo/Mono/Left/Right mapping (inactive in Stereo).
                    builder.setAudioProcessors(arrayOf(ChannelAudioProcessor(context)))
                }
                return builder.build()
            }
        }
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                if (mode == Prefs.DECODER_HW_PLUS) {
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                } else {
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                }
            )
        if (mode != Prefs.DECODER_HW) {
            val preferSoftware = mode == Prefs.DECODER_SW
            renderersFactory.setMediaCodecSelector(
                MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                    val decoders = MediaCodecUtil.getDecoderInfos(
                        mimeType, requiresSecureDecoder, requiresTunnelingDecoder
                    )
                    decoders.sortedByDescending { info ->
                        val name = info.name.lowercase()
                        val software = name.startsWith("c2.android") ||
                            name.startsWith("omx.google")
                        if (preferSoftware) software else !software
                    }
                }
            )
        }

        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setTunnelingEnabled(stage == 0 && mode == Prefs.DECODER_HW_PLUS)
                .build()
        }
        val player = if (retry.plainDefaults) {
            // Last resort: plain defaults + FFmpeg extension renderers
            // (so AC3/DTS still decode), no custom audio processor.
            ExoPlayer.Builder(this).setRenderersFactory(renderersFactory).build()
        } else ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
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
        activeRetryStage = -1
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}

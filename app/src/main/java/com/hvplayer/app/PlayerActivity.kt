package com.hvplayer.app

import android.app.PictureInPictureParams
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Intent
import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.ScaleGestureDetector
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.google.common.util.concurrent.ListenableFuture
import com.hvplayer.app.Prefs.audioChannelMode
import com.hvplayer.app.Prefs.autoPlayNext
import com.hvplayer.app.Prefs.decoderMode
import com.hvplayer.app.Prefs.doubleTapSec
import com.hvplayer.app.Prefs.eqEnabled
import com.hvplayer.app.Prefs.eqPreset
import com.hvplayer.app.Prefs.gestureBrightness
import com.hvplayer.app.Prefs.gestureSeek
import com.hvplayer.app.Prefs.gestureVolume
import com.hvplayer.app.Prefs.longPressSpeed
import com.hvplayer.app.Prefs.minimizeOnBack
import com.hvplayer.app.Prefs.preferredAudioLang
import com.hvplayer.app.Prefs.preferredSubtitleLang
import com.hvplayer.app.Prefs.resumePrompt
import com.hvplayer.app.Prefs.subtitleBg
import com.hvplayer.app.Prefs.subtitleBottomPadding
import com.hvplayer.app.Prefs.subtitleColor
import com.hvplayer.app.Prefs.subtitleSize
import com.hvplayer.app.Prefs.volumeBoostMb
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_QUEUE_URIS = "extra_queue_uris"
        const val EXTRA_QUEUE_TITLES = "extra_queue_titles"
        const val EXTRA_QUEUE_INDEX = "extra_queue_index"
    }

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null

    private lateinit var playerView: PlayerView
    private lateinit var gestureLayer: View
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var quickBar: View
    private lateinit var hint: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var titleView: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnUnlock: Button

    // Queue state. mediaUri/mediaTitle always describe the current item.
    private var queueUris: List<String> = emptyList()
    private var queueTitles: List<String> = emptyList()
    private var queueIndex = 0
    private var mediaUri: String = ""
    private var mediaTitle: String = ""

    private var controlsVisible = true
    private var locked = false
    private var backgroundMode = false
    private var pipEntering = false
    private var externalSubUri: Uri? = null
    private var externalSubName: String = ""
    private var externalSubArabic = false
    private var resizeModeIndex = 0 // Fit, Fill, Zoom, 16:9, 4:3
    private var speedIndex = 3 // 1.0x in speeds
    private var currentPitch = 1f
    private var seeking = false
    private var resumePromptShowing = false
    private var retryStage = 0
    private var retrying = false

    // Zoom / pan / mirror transform on playerView.
    private var zoomScale = 1f
    private var mirrored = false

    // A-B repeat (ms, -1 = unset).
    private var abA = -1L
    private var abB = -1L

    // Sleep timer.
    private var sleepEndAtMs = 0L

    // Rotation cycle: sensor-landscape, portrait, landscape, sensor.
    private var rotationIndex = 0
    private val rotationLabels = arrayOf("Sensor landscape", "Portrait", "Landscape", "Sensor")

    // Audio effects attached to PlaybackService.audioSessionId.
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var enhancerSession = 0
    private var currentBoostMb = 0
    private var equalizer: Equalizer? = null
    private var equalizerSession = 0
    private var effectsSessionApplied = 0

    private val handler = Handler(Looper.getMainLooper())
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)
    private val pitches = floatArrayOf(0.8f, 1f, 1.2f)

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            checkAbRepeat()
            checkAudioSession()
            handler.postDelayed(this, 500)
        }
    }
    private val saveTick = object : Runnable {
        override fun run() {
            saveResume()
            handler.postDelayed(this, 5_000)
        }
    }
    private val hideControls = Runnable { setControlsVisible(false) }
    private val hideHint = Runnable { hint.visibility = View.GONE }
    private val sleepRunnable = Runnable {
        sleepEndAtMs = 0L
        player?.pause()
        Toast.makeText(this, "Sleep timer: playback paused", Toast.LENGTH_LONG).show()
    }

    private val subtitlePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                externalSubUri = uri
                externalSubName = displayName(uri)
                applyExternalSubtitle()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        parseQueueIntent()
        if (mediaUri.isEmpty()) {
            finish()
            return
        }

        playerView = findViewById(R.id.playerView)
        gestureLayer = findViewById(R.id.gestureLayer)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)
        quickBar = findViewById(R.id.quickBar)
        hint = findViewById(R.id.gestureHint)
        seekBar = findViewById(R.id.seekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        titleView = findViewById(R.id.videoTitle)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnPrev = findViewById(R.id.btnPrev)
        btnNext = findViewById(R.id.btnNext)
        btnUnlock = findViewById(R.id.btnUnlock)
        titleView.text = mediaTitle
        currentBoostMb = volumeBoostMb.coerceIn(0, 1000)

        setupButtons()
        setupGestures()
        styleSubtitles()
        retryStage = intent.getIntExtra("extra_retry_stage", 0)
            .coerceIn(0, RetryPolicy.MAX_STAGE)
        PlaybackService.requestedRetryStage = retryStage
        val active = PlaybackService.activeRetryStage
        if (active != -1 && active != retryStage) {
            // Service is running with a different retry config; restart
            // it so the requested stage actually applies.
            stopService(Intent(this, PlaybackService::class.java))
            handler.postDelayed({ if (!isDestroyed) connectController() }, 600)
        } else {
            connectController()
        }
    }

    private fun parseQueueIntent() {
        val singleUri = intent.getStringExtra(EXTRA_URI)
            ?: intent.data?.toString() ?: ""
        val singleTitle = intent.getStringExtra(EXTRA_TITLE)
            ?: intent.data?.lastPathSegment ?: "Video"
        val uris = intent.getStringArrayExtra(EXTRA_QUEUE_URIS)
            ?.filter { it.isNotEmpty() } ?: emptyList()
        if (uris.isEmpty()) {
            queueUris = listOf(singleUri)
            queueTitles = listOf(singleTitle)
            queueIndex = 0
        } else {
            val titles = intent.getStringArrayExtra(EXTRA_QUEUE_TITLES)
            queueUris = uris
            queueTitles = uris.mapIndexed { i, uri ->
                titles?.getOrNull(i)?.takeIf { it.isNotEmpty() }
                    ?: Uri.parse(uri).lastPathSegment ?: "Video"
            }
            queueIndex = intent.getIntExtra(EXTRA_QUEUE_INDEX, 0)
                .coerceIn(0, uris.lastIndex)
        }
        mediaUri = queueUris.getOrElse(queueIndex) { singleUri }
        mediaTitle = queueTitles.getOrElse(queueIndex) { singleTitle }
    }

    // ---------------- controller / playback ----------------

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (isDestroyed || isFinishing) return@addListener
            val controller = try { future.get() } catch (e: Exception) { return@addListener }
            player = controller
            playerView.player = controller
            controller.addListener(playerListener)
            applyPreferredLanguages(controller)
            startPlayback(controller)
        }, { it.run() })
    }

    private fun startPlayback(controller: MediaController) {
        val items = queueUris.mapIndexed { i, uri ->
            buildMediaItem(uri, queueTitles.getOrElse(i) { "Video" }, includeExternal = false)
        }
        val resume = Prefs.resumeFor(this, mediaUri)
        val startPos = intent.getLongExtra("extra_start_pos_ms", -1L)
        controller.setMediaItems(items, queueIndex, if (startPos > 0) startPos else 0L)
        controller.prepare()
        Prefs.recordRecent(this, mediaUri, mediaTitle)
        updatePrevNextButtons()

        if (startPos >= 0) {
            // MainActivity already asked resume/start-over; don't ask again.
            if (!intent.getBooleanExtra("extra_start_paused", false)) controller.play()
        } else if (resume != null && resume.posMs > 0) {
            if (resumePrompt) {
                resumePromptShowing = true
                AlertDialog.Builder(this)
                    .setTitle(mediaTitle)
                    .setMessage("Resume from ${formatDuration(resume.posMs)}?")
                    .setPositiveButton("Resume") { _, _ ->
                        resumePromptShowing = false
                        controller.seekTo(queueIndex, resume.posMs)
                        controller.play()
                    }
                    .setNegativeButton("Start over") { _, _ ->
                        resumePromptShowing = false
                        controller.play()
                    }
                    .setCancelable(false)
                    .show()
            } else {
                controller.seekTo(queueIndex, resume.posMs)
                Toast.makeText(
                    this,
                    getString(R.string.resume_from, formatDuration(resume.posMs)),
                    Toast.LENGTH_SHORT
                ).show()
                controller.play()
            }
        } else {
            controller.play()
        }
        handler.post(tick)
        handler.postDelayed(saveTick, 5_000)
        scheduleHideControls()
        checkAudioSession()
    }

    private fun buildMediaItem(uri: String, title: String, includeExternal: Boolean): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        if (includeExternal) {
            externalSubFile()?.let { (file, mime, arabic) ->
                externalSubArabic = arabic
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                            .setMimeType(mime)
                            .setLanguage(if (arabic) "ur" else null)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            }
        }
        return builder.build()
    }

    private fun externalSubFile(): Triple<File, String, Boolean>? {
        val uri = externalSubUri ?: return null
        val delay = Prefs.subtitleDelayMs(this, mediaUri)
        val prepared = SubtitleUtils.prepare(this, uri, externalSubName, delay)
            ?: return null
        return Triple(prepared.file, prepared.mimeType, prepared.hasArabicScript)
    }

    /** External subtitle applies to the current queue item only. */
    private fun applyExternalSubtitle() {
        val controller = player ?: return
        val index = controller.currentMediaItemIndex
        val pos = controller.currentPosition
        val wasPlaying = controller.isPlaying
        controller.replaceMediaItem(
            index, buildMediaItem(mediaUri, mediaTitle, includeExternal = true)
        )
        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
        controller.seekTo(index, pos)
        if (wasPlaying) controller.play()
        styleSubtitles()
    }

    private fun applyPreferredLanguages(controller: MediaController) {
        val params = controller.trackSelectionParameters.buildUpon()
        preferredAudioLang?.let { params.setPreferredAudioLanguage(it) }
        preferredSubtitleLang?.let { params.setPreferredTextLanguage(it) }
        controller.trackSelectionParameters = params.build()
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_p_pause else R.drawable.ic_p_play)
            updatePipParams()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                Prefs.clearResume(this@PlayerActivity, mediaUri)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val controller = player ?: return
            val index = controller.currentMediaItemIndex
            val newUri = mediaItem?.localConfiguration?.uri?.toString()
                ?: queueUris.getOrNull(index) ?: return
            queueIndex = index
            // replaceMediaItem (external subtitle) re-fires this with the
            // same uri; nothing to update then.
            if (newUri == mediaUri) return

            val oldUri = mediaUri
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                Prefs.clearResume(this@PlayerActivity, oldUri)
            }
            mediaUri = newUri
            mediaTitle = mediaItem?.mediaMetadata?.title?.toString()
                ?: queueTitles.getOrNull(index) ?: "Video"
            titleView.text = mediaTitle
            // External subtitle / A-B belonged to the previous item.
            externalSubUri = null
            externalSubName = ""
            externalSubArabic = false
            abA = -1L
            abB = -1L
            Prefs.recordRecent(this@PlayerActivity, mediaUri, mediaTitle)
            updatePrevNextButtons()
            styleSubtitles()

            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !autoPlayNext) {
                // Best effort "don't auto-play next": the next item is
                // already loaded, so hold it paused at its start.
                controller.pause()
                controller.seekTo(0L)
                Toast.makeText(
                    this@PlayerActivity,
                    "Auto-play next is off",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            styleSubtitles()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (isDestroyed || isFinishing || retrying) return
            // Auto-retry chain before bothering the user:
            //  1 = no custom audio processor, 2 = + SW decoder /
            //  tunneling off, 3 = plain ExoPlayer defaults.
            // Position and queue are preserved across restarts.
            val next = RetryPolicy.nextStage(retryStage)
            if (next != null) {
                retrying = true
                Toast.makeText(
                    this@PlayerActivity, "Retrying playback…", Toast.LENGTH_SHORT
                ).show()
                restartPlaybackPreservingPosition(next)
                return
            }
            val name = error.errorCodeName
            val msg = if (name.contains("DECODER") || name.contains("AUDIO")) {
                // AC3/EAC3/DTS without FFmpeg extension lands here:
                // clear message + track switch, never silent video.
                getString(R.string.error_audio_codec)
            } else {
                getString(R.string.error_generic) + " ($name)"
            }
            val modes = intArrayOf(Prefs.DECODER_HW, Prefs.DECODER_HW_PLUS, Prefs.DECODER_SW)
            AlertDialog.Builder(this@PlayerActivity)
                .setMessage(msg)
                .setItems(
                    arrayOf(
                        getString(R.string.decoder_hw),
                        getString(R.string.decoder_hw_plus),
                        getString(R.string.decoder_sw),
                        getString(R.string.audio_track)
                    )
                ) { _, which ->
                    if (which in modes.indices) {
                        decoderMode = modes[which]
                        restartPlaybackPreservingPosition(0)
                    } else {
                        showTrackPicker(C.TRACK_TYPE_AUDIO)
                    }
                }
                .setNegativeButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun updatePrevNextButtons() {
        val p = player
        val hasPrev = p?.hasPreviousMediaItem() ?: (queueIndex > 0)
        val hasNext = p?.hasNextMediaItem() ?: (queueIndex < queueUris.lastIndex)
        btnPrev.alpha = if (hasPrev) 1f else 0.4f
        btnNext.alpha = if (hasNext) 1f else 0.4f
    }

    // ---------------- subtitles styling ----------------

    /** Nastaliq typeface for Urdu/Arabic subtitles; style from prefs. */
    private fun styleSubtitles() {
        val subView: SubtitleView = playerView.subtitleView ?: return
        val embeddedArabic = player?.currentTracks?.groups?.any { g ->
            g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { i ->
                g.isTrackSelected(i) && g.getTrackFormat(i).language
                    ?.lowercase() in listOf("ur", "urd", "ar", "ara", "fa", "per")
            }
        } == true
        val typeface: Typeface? = if (externalSubArabic || embeddedArabic) {
            try {
                ResourcesCompat.getFont(this, R.font.noto_nastaliq_urdu)
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        val fg = if (subtitleColor == 0) Color.WHITE else subtitleColor
        subView.setStyle(
            CaptionStyleCompat(
                fg,
                subtitleBg,
                Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                typeface
            )
        )
        subView.setFractionalTextSize(
            normalizeFraction(subtitleSize, default = 0.055f, min = 0.02f, max = 0.12f)
        )
        subView.setBottomPaddingFraction(
            normalizeFraction(subtitleBottomPadding, default = 0.08f, min = 0f, max = 0.4f)
        )
        // ExoPlayer Cue rendering is bidi-aware; Nastaliq font does the rest.
        subView.setApplyEmbeddedStyles(false)
        subView.setApplyEmbeddedFontSizes(false)
    }

    /** Prefs store fractions; tolerate percent-style values (>1) too. */
    private fun normalizeFraction(v: Float, default: Float, min: Float, max: Float): Float {
        if (v <= 0f) return default
        val fraction = if (v > 1f) v / 100f else v
        return fraction.coerceIn(min, max)
    }

    // ---------------- controls ----------------

    private fun setupButtons() {
        findViewById<View>(R.id.btnBack).setOnClickListener { onBackPressed() }
        btnPlayPause.setOnClickListener {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
            scheduleHideControls()
        }
        btnPrev.setOnClickListener {
            val p = player ?: return@setOnClickListener
            if (p.hasPreviousMediaItem() || p.currentPosition > 3_000) {
                saveResume()
                p.seekToPreviousMediaItem()
            } else {
                showHint("First video")
            }
            scheduleHideControls()
        }
        btnNext.setOnClickListener {
            val p = player ?: return@setOnClickListener
            if (p.hasNextMediaItem()) {
                saveResume()
                p.seekToNextMediaItem()
            } else {
                showHint("Last video")
            }
            scheduleHideControls()
        }
        findViewById<View>(R.id.btnAudio).setOnClickListener {
            showTrackPicker(C.TRACK_TYPE_AUDIO)
        }
        findViewById<View>(R.id.btnAudioTop).setOnClickListener {
            showTrackPicker(C.TRACK_TYPE_AUDIO)
        }
        findViewById<View>(R.id.btnSubs).setOnClickListener { showSubtitleMenu() }
        findViewById<View>(R.id.btnSubsTop).setOnClickListener { showSubtitleMenu() }
        findViewById<View>(R.id.btnEq).setOnClickListener { showEqualizer() }
        findViewById<View>(R.id.btnShot).setOnClickListener { takeScreenshot() }
        val decoderBtn = findViewById<TextView>(R.id.btnDecoder)
        decoderBtn.text = Prefs.decoderLabel(decoderMode)
        decoderBtn.setOnClickListener { showDecoderPicker(decoderBtn) }
        findViewById<View>(R.id.btnSpeed).setOnClickListener { showSpeedPicker() }
        findViewById<View>(R.id.btnAspect).setOnClickListener {
            resizeModeIndex = (resizeModeIndex + 1) % 5
            applyAspect()
        }
        findViewById<View>(R.id.btnPip).setOnClickListener { enterPip() }
        findViewById<View>(R.id.btnMore).setOnClickListener { showMoreMenu() }
        findViewById<View>(R.id.btnLock).setOnClickListener {
            locked = true
            setControlsVisible(false)
            btnUnlock.visibility = View.VISIBLE
        }
        btnUnlock.setOnClickListener {
            locked = false
            btnUnlock.visibility = View.GONE
            setControlsVisible(true)
            scheduleHideControls()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration ?: 0
                    if (dur > 0) timeCurrent.text = formatDuration(dur * progress / 1000)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                seeking = true
                handler.removeCallbacks(hideControls)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val dur = player?.duration ?: 0
                if (dur > 0 && sb != null) player?.seekTo(dur * sb.progress / 1000)
                seeking = false
                scheduleHideControls()
            }
        })
        seekBar.max = 1000
    }

    private fun applyAspect() {
        val parent = playerView.parent as? View
        val pw = parent?.width ?: 0
        val ph = parent?.height ?: 0
        when (resizeModeIndex) {
            3, 4 -> {
                // 16:9 / 4:3 crop-ish: shrink the view to that frame and
                // zoom-crop the video inside it.
                val ratio = if (resizeModeIndex == 3) 16f / 9f else 4f / 3f
                if (pw > 0 && ph > 0) {
                    var w = pw
                    var h = (pw / ratio).toInt()
                    if (h > ph) {
                        h = ph
                        w = (ph * ratio).toInt()
                    }
                    playerView.layoutParams =
                        FrameLayout.LayoutParams(w, h, Gravity.CENTER)
                }
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                showHint(if (resizeModeIndex == 3) "16:9" else "4:3")
            }
            else -> {
                playerView.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                playerView.resizeMode = when (resizeModeIndex) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                showHint(
                    when (resizeModeIndex) {
                        1 -> "Fill"; 2 -> "Zoom"; else -> "Fit"
                    }
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Recompute the 16:9 / 4:3 frame for the new dimensions.
        if (resizeModeIndex >= 3) playerView.post { applyAspect() }
    }

    private fun updateProgress() {
        val p = player ?: return
        val dur = p.duration
        if (dur > 0) {
            timeTotal.text = formatDuration(dur)
            if (!seeking) {
                seekBar.progress = (p.currentPosition * 1000 / dur).toInt()
                timeCurrent.text = formatDuration(p.currentPosition)
            }
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val v = if (visible) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
        quickBar.visibility = v
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControls)
        if (!locked) handler.postDelayed(hideControls, 3_500)
    }

    private fun showCenterFeedback(iconRes: Int) {
        val view = findViewById<ImageView>(R.id.centerFeedback)
        view.setImageResource(iconRes)
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.alpha = 0.95f
        view.scaleX = 0.8f
        view.scaleY = 0.8f
        view.animate().scaleX(1.15f).scaleY(1.15f).alpha(0f)
            .setDuration(550)
            .withEndAction { view.visibility = View.GONE }
            .start()
    }

    private fun showHint(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        handler.removeCallbacks(hideHint)
        handler.postDelayed(hideHint, 700)
    }

    // ---------------- more menu ----------------

    private fun repeatLabel(): String = when (player?.repeatMode) {
        Player.REPEAT_MODE_ALL -> "All"
        Player.REPEAT_MODE_ONE -> "One"
        else -> "Off"
    }

    private fun showMoreMenu() {
        val p = player
        val sleepLabel = if (sleepEndAtMs > System.currentTimeMillis()) {
            val mins = ceil((sleepEndAtMs - System.currentTimeMillis()) / 60_000.0).toInt()
            "Sleep timer (${mins}m left)"
        } else {
            "Sleep timer"
        }
        val abLabel = when {
            abA >= 0 && abB > abA ->
                "A-B repeat (${formatDuration(abA)}–${formatDuration(abB)})"
            abA >= 0 -> "A-B repeat (A=${formatDuration(abA)})"
            else -> "A-B repeat"
        }
        val items = arrayOf(
            "Shuffle: ${if (p?.shuffleModeEnabled == true) "On" else "Off"}",
            "Repeat: ${repeatLabel()}",
            abLabel,
            sleepLabel,
            "Screenshot",
            "Equalizer",
            "Frame step −40ms",
            "Frame step +40ms",
            "Mirror: ${if (mirrored) "On" else "Off"}",
            "Rotation: ${rotationLabels[rotationIndex]}",
            "Reset zoom",
            "Audio output: ${audioOutputLabel()}",
            "Minimize on back: ${if (minimizeOnBack) "On" else "Off"}",
            "Background play",
            "Info"
        )
        AlertDialog.Builder(this)
            .setTitle("More")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val c = player ?: return@setItems
                        c.shuffleModeEnabled = !c.shuffleModeEnabled
                        showHint("Shuffle ${if (c.shuffleModeEnabled) "On" else "Off"}")
                        updatePrevNextButtons()
                    }
                    1 -> {
                        val c = player ?: return@setItems
                        c.repeatMode = when (c.repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                        showHint("Repeat: ${repeatLabel()}")
                        updatePrevNextButtons()
                    }
                    2 -> showAbMenu()
                    3 -> showSleepMenu()
                    4 -> takeScreenshot()
                    5 -> showEqualizer()
                    6 -> frameStep(-40L)
                    7 -> frameStep(40L)
                    8 -> {
                        mirrored = !mirrored
                        applyTransform()
                        showHint("Mirror ${if (mirrored) "On" else "Off"}")
                    }
                    9 -> cycleRotation()
                    10 -> resetZoom()
                    11 -> showAudioOutputPicker()
                    12 -> {
                        minimizeOnBack = !minimizeOnBack
                        updatePipParams()
                        showHint("Minimize on back ${if (minimizeOnBack) "On" else "Off"}")
                    }
                    13 -> { backgroundMode = true; moveTaskToBack(true) }
                    14 -> showInfo()
                }
            }
            .show()
    }

    private fun audioOutputLabel(): String = when (audioChannelMode) {
        Prefs.AUDIO_MONO -> "Mono"
        Prefs.AUDIO_LEFT -> "Left"
        Prefs.AUDIO_RIGHT -> "Right"
        else -> "Stereo"
    }

    private fun showAudioOutputPicker() {
        AlertDialog.Builder(this)
            .setTitle(R.string.set_audio_output)
            .setSingleChoiceItems(
                arrayOf(
                    getString(R.string.audio_stereo), getString(R.string.audio_mono),
                    getString(R.string.audio_left), getString(R.string.audio_right)
                ),
                audioChannelMode.coerceIn(0, 3)
            ) { dialog, which ->
                dialog.dismiss()
                if (which == audioChannelMode) return@setSingleChoiceItems
                audioChannelMode = which
                showHint("Audio output: ${audioOutputLabel()}")
                // Processor activation is decided at configure time
                // (bypassed in Stereo), so restart at same position.
                restartPlaybackPreservingPosition(retryStage)
            }
            .show()
    }

    private fun showDecoderPicker(decoderBtn: TextView) {
        val modes = intArrayOf(Prefs.DECODER_HW, Prefs.DECODER_HW_PLUS, Prefs.DECODER_SW)
        AlertDialog.Builder(this)
            .setTitle(R.string.decoder_select)
            .setSingleChoiceItems(
                arrayOf(
                    getString(R.string.decoder_hw),
                    getString(R.string.decoder_hw_plus),
                    getString(R.string.decoder_sw)
                ),
                modes.indexOf(decoderMode).coerceAtLeast(0)
            ) { dialog, which ->
                dialog.dismiss()
                val chosen = modes[which]
                if (chosen == decoderMode) return@setSingleChoiceItems
                decoderMode = chosen
                decoderBtn.text = Prefs.decoderLabel(chosen)
                restartPlaybackPreservingPosition(0)
            }
            .show()
    }

    /**
     * Decoder is chosen when PlaybackService creates its ExoPlayer, so
     * applying a new one means restarting the service. Preserve queue,
     * index and position; external subtitle selection is not carried.
     */
    private fun restartPlaybackPreservingPosition(stage: Int) {
        val p = player
        val position = maxOf(p?.currentPosition ?: 0L, 0L)
        val wasPlaying = p?.playWhenReady == true
        saveResume()
        p?.pause()
        val restart = Intent(this, PlayerActivity::class.java)
            .putExtra(EXTRA_URI, mediaUri)
            .putExtra(EXTRA_TITLE, mediaTitle)
            .putExtra(EXTRA_QUEUE_URIS, queueUris.toTypedArray())
            .putExtra(EXTRA_QUEUE_TITLES, queueTitles.toTypedArray())
            .putExtra(EXTRA_QUEUE_INDEX, queueIndex)
            .putExtra("extra_start_pos_ms", position)
            .putExtra("extra_start_paused", !wasPlaying)
            .putExtra("extra_retry_stage", stage)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        player = null
        PlaybackService.requestedRetryStage = stage
        stopService(Intent(this, PlaybackService::class.java))
        if (stage == 0) showHint("${Prefs.decoderLabel(decoderMode)} decoder")
        handler.postDelayed({
            if (!isDestroyed) {
                startActivity(restart)
                finish()
            }
        }, 600)
    }

    private fun cycleRotation() {
        rotationIndex = (rotationIndex + 1) % rotationLabels.size
        requestedOrientation = when (rotationIndex) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            3 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        showHint(rotationLabels[rotationIndex])
    }

    private fun frameStep(deltaMs: Long) {
        val p = player ?: return
        p.pause()
        val dur = maxOf(0L, p.duration)
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0L, dur))
        showHint(if (deltaMs < 0) "−40ms" else "+40ms")
    }

    // ---------------- A-B repeat / sleep ----------------

    private fun showAbMenu() {
        val pos = player?.currentPosition ?: 0L
        val items = arrayOf(
            "Set A (${formatDuration(pos)})",
            "Set B (${formatDuration(pos)})",
            "Clear A-B"
        )
        AlertDialog.Builder(this)
            .setTitle("A-B repeat")
            .setItems(items) { _, which ->
                val current = player?.currentPosition ?: 0L
                when (which) {
                    0 -> {
                        abA = current
                        if (abB in 0..abA) abB = -1L
                        showHint("A = ${formatDuration(abA)}")
                    }
                    1 -> {
                        if (abA < 0) {
                            Toast.makeText(
                                this, "Set point A first", Toast.LENGTH_SHORT
                            ).show()
                        } else if (current <= abA) {
                            Toast.makeText(
                                this, "Point B must be after A", Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            abB = current
                            showHint(
                                "A-B ${formatDuration(abA)}–${formatDuration(abB)}"
                            )
                        }
                    }
                    2 -> {
                        abA = -1L
                        abB = -1L
                        showHint("A-B cleared")
                    }
                }
            }
            .show()
    }

    private fun checkAbRepeat() {
        val p = player ?: return
        if (abA >= 0 && abB > abA && p.isPlaying && p.currentPosition >= abB) {
            p.seekTo(abA)
        }
    }

    private fun showSleepMenu() {
        val options = intArrayOf(5, 10, 15, 30, 60)
        val labels = (options.map { "$it minutes" } + "Off").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Sleep timer")
            .setItems(labels) { _, which ->
                handler.removeCallbacks(sleepRunnable)
                if (which < options.size) {
                    val mins = options[which]
                    sleepEndAtMs = System.currentTimeMillis() + mins * 60_000L
                    handler.postDelayed(sleepRunnable, mins * 60_000L)
                    showHint("Sleep in ${mins}m")
                    Toast.makeText(
                        this, "Playback will pause in $mins minutes",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    sleepEndAtMs = 0L
                    showHint("Sleep timer off")
                }
            }
            .show()
    }

    // ---------------- screenshot ----------------

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findSurfaceView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun takeScreenshot() {
        val surfaceView = findSurfaceView(playerView)
        if (Build.VERSION.SDK_INT >= 26 && surfaceView != null &&
            surfaceView.width > 0 && surfaceView.height > 0 &&
            surfaceView.holder.surface.isValid
        ) {
            val bitmap = Bitmap.createBitmap(
                surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888
            )
            try {
                PixelCopy.request(surfaceView, bitmap, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        saveScreenshot(bitmap)
                    } else {
                        screenshotFallback()
                    }
                }, handler)
                return
            } catch (e: Exception) {
                // fall through to drawing-cache fallback
            }
        }
        screenshotFallback()
    }

    @Suppress("DEPRECATION")
    private fun screenshotFallback() {
        try {
            playerView.isDrawingCacheEnabled = true
            val cache = playerView.drawingCache
            val bitmap = cache?.copy(Bitmap.Config.ARGB_8888, false)
            playerView.isDrawingCacheEnabled = false
            if (bitmap != null) {
                saveScreenshot(bitmap)
            } else {
                Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveScreenshot(bitmap: Bitmap) {
        Thread {
            val name = "HV_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(Date()) + ".jpg"
            var savedTo: String? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/HVPlayer"
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(
                                Environment.DIRECTORY_PICTURES
                            ),
                            "HVPlayer"
                        )
                        dir.mkdirs()
                        put(MediaStore.Images.Media.DATA, File(dir, name).absolutePath)
                    }
                }
                val uri = contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                )
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    }
                    savedTo = "Pictures/HVPlayer/$name"
                }
            } catch (e: Exception) {
                savedTo = null
            }
            if (savedTo == null) {
                // Fallback: app-specific pictures folder (always writable).
                try {
                    val dir = File(
                        getExternalFilesDir(Environment.DIRECTORY_PICTURES), "HVPlayer"
                    )
                    dir.mkdirs()
                    val file = File(dir, name)
                    FileOutputStream(file).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                    savedTo = file.absolutePath
                } catch (e: Exception) {
                    savedTo = null
                }
            }
            val result = savedTo
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (result != null) "Screenshot saved: $result"
                    else "Screenshot failed",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    // ---------------- info ----------------

    private fun showInfo() {
        val p = player
        val sb = StringBuilder()
        sb.append(mediaTitle).append("\n\n")
        if (queueUris.size > 1) {
            sb.append("Queue: ${queueIndex + 1} / ${queueUris.size}\n")
        }
        val vs = p?.videoSize
        if (vs != null && vs.width > 0) {
            sb.append("Resolution: ${vs.width}×${vs.height}\n")
        }
        val dur = p?.duration ?: 0L
        if (dur > 0) sb.append("Duration: ${formatDuration(dur)}\n")
        p?.currentTracks?.groups?.forEach { group ->
            val typeName = when (group.type) {
                C.TRACK_TYPE_VIDEO -> "Video"
                C.TRACK_TYPE_AUDIO -> "Audio"
                C.TRACK_TYPE_TEXT -> "Subtitle"
                else -> "Track"
            }
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val f = group.getTrackFormat(i)
                sb.append("\n$typeName: ")
                sb.append(f.codecs ?: f.sampleMimeType ?: "unknown")
                f.language?.let { sb.append(" • $it") }
                if (f.width > 0 && f.height > 0) sb.append(" • ${f.width}×${f.height}")
                if (f.frameRate > 0) sb.append(" • ${"%.1f".format(f.frameRate)} fps")
                if (f.bitrate > 0) sb.append(" • ${f.bitrate / 1000} kbps")
                if (f.sampleRate > 0) sb.append(" • ${f.sampleRate} Hz")
                if (f.channelCount > 0) sb.append(" • ${f.channelCount} ch")
                sb.append("\n")
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Info")
            .setMessage(sb.toString().trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ---------------- audio effects: EQ + volume boost ----------------

    /** Apply saved boost/EQ once the service reports an audio session. */
    private fun checkAudioSession() {
        val session = PlaybackService.audioSessionId
        if (session == 0 || session == effectsSessionApplied) return
        effectsSessionApplied = session
        applyBoost(volumeBoostMb.coerceIn(0, 1000), quiet = true)
        if (eqEnabled) {
            try {
                ensureEqualizer(session)
            } catch (e: Exception) {
                // Some devices reject AudioEffect; playback continues plain.
            }
        }
    }

    private fun applyBoost(mb: Int, quiet: Boolean = false) {
        currentBoostMb = mb.coerceIn(0, 1000)
        val session = PlaybackService.audioSessionId
        if (session == 0) return
        try {
            if (loudnessEnhancer == null || enhancerSession != session) {
                loudnessEnhancer?.release()
                loudnessEnhancer = LoudnessEnhancer(session)
                enhancerSession = session
            }
            loudnessEnhancer?.apply {
                setTargetGain(currentBoostMb)
                enabled = currentBoostMb > 0
            }
        } catch (e: Exception) {
            if (!quiet) {
                Toast.makeText(
                    this, "Volume boost not available on this device",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun ensureEqualizer(session: Int): Equalizer {
        val existing = equalizer
        if (existing != null && equalizerSession == session) return existing
        existing?.release()
        val eq = Equalizer(0, session)
        equalizer = eq
        equalizerSession = session
        if (eqEnabled) {
            val preset = eqPreset
            if (preset in 0 until eq.numberOfPresets.toInt()) {
                try {
                    eq.usePreset(preset.toShort())
                } catch (e: Exception) {
                    // keep default bands
                }
            }
            eq.enabled = true
        } else {
            eq.enabled = false
        }
        return eq
    }

    private fun showEqualizer() {
        val session = PlaybackService.audioSessionId
        if (session == 0) {
            Toast.makeText(this, "Audio not ready yet, try again", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val eq = try {
            ensureEqualizer(session)
        } catch (e: Exception) {
            Toast.makeText(
                this, "Equalizer not available on this device", Toast.LENGTH_SHORT
            ).show()
            return
        }
        val presetCount = eq.numberOfPresets.toInt()
        val items = mutableListOf<String>()
        items += "Equalizer: ${if (eqEnabled) "On" else "Off"} (tap to toggle)"
        items += "Volume boost: ${100 + volumeBoostMb / 10}%"
        for (i in 0 until presetCount) {
            val name = try {
                eq.getPresetName(i.toShort())
            } catch (e: Exception) {
                "Preset ${i + 1}"
            }
            val mark = if (eqEnabled && eqPreset == i) " ✓" else ""
            items += name + mark
        }
        AlertDialog.Builder(this)
            .setTitle("Equalizer")
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        eqEnabled = !eqEnabled
                        try {
                            eq.enabled = eqEnabled
                        } catch (e: Exception) {
                            // ignore device quirk
                        }
                        showEqualizer()
                    }
                    1 -> showBoostSlider()
                    else -> {
                        val preset = which - 2
                        try {
                            eq.usePreset(preset.toShort())
                            eq.enabled = true
                            eqEnabled = true
                            eqPreset = preset
                            showHint("EQ preset applied")
                        } catch (e: Exception) {
                            Toast.makeText(
                                this, "Equalizer preset failed", Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun showBoostSlider() {
        val label = TextView(this).apply {
            textSize = 18f
            setPadding(48, 32, 48, 0)
        }
        fun refresh(mb: Int) {
            label.text = "Volume boost: ${100 + mb / 10}%"
        }
        val slider = SeekBar(this).apply {
            max = 1000
            progress = volumeBoostMb.coerceIn(0, 1000)
            setPadding(48, 24, 48, 32)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    refresh(progress)
                    if (fromUser) applyBoost(progress, quiet = true)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (sb != null) volumeBoostMb = sb.progress
                }
            })
        }
        refresh(slider.progress)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(slider)
        }
        AlertDialog.Builder(this)
            .setTitle("Volume boost")
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                volumeBoostMb = slider.progress
                applyBoost(slider.progress, quiet = true)
            }
            .show()
    }

    // ---------------- pickers ----------------

    private fun trackLabel(format: androidx.media3.common.Format): String {
        val lang = format.language?.let { code ->
            when (code.lowercase()) {
                "ur", "urd" -> "Urdu"
                "hi", "hin" -> "Hindi"
                "en", "eng" -> "English"
                "ar", "ara" -> "Arabic"
                else -> code
            }
        }
        val parts = listOfNotNull(format.label, lang, format.codecs)
        return if (parts.isEmpty()) "Track" else parts.joinToString(" • ")
    }

    private fun showTrackPicker(trackType: Int) {
        val controller = player ?: return
        val groups = controller.currentTracks.groups.filter { it.type == trackType }
        if (groups.isEmpty()) {
            Toast.makeText(this, R.string.no_tracks, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = mutableListOf<String>()
        val choices = mutableListOf<Pair<Tracks.Group, Int>>()
        groups.forEach { group ->
            for (i in 0 until group.length) {
                val selected = if (group.isTrackSelected(i)) " ✓" else ""
                labels += trackLabel(group.getTrackFormat(i)) + selected
                choices += group to i
            }
        }
        AlertDialog.Builder(this)
            .setTitle(
                if (trackType == C.TRACK_TYPE_AUDIO) R.string.audio_track
                else R.string.subtitle_track
            )
            .setItems(labels.toTypedArray()) { _, which ->
                val (group, index) = choices[which]
                val params = controller.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                    .setTrackTypeDisabled(trackType, false)
                    .build()
                controller.trackSelectionParameters = params
                // Dual-audio memory: remember chosen language for next videos.
                val lang = group.getTrackFormat(index).language
                if (trackType == C.TRACK_TYPE_AUDIO && lang != null) {
                    preferredAudioLang = lang
                }
                if (trackType == C.TRACK_TYPE_TEXT && lang != null) {
                    preferredSubtitleLang = lang
                }
                styleSubtitles()
            }
            .show()
    }

    private fun showSubtitleMenu() {
        val delaySec = Prefs.subtitleDelayMs(this, mediaUri) / 1000.0
        val items = arrayOf(
            getString(R.string.subtitle_track),
            getString(R.string.subtitles_off),
            getString(R.string.subtitle_load_file),
            getString(R.string.subtitle_delay) + " (${"%.1f".format(delaySec)}s)",
            "Subtitle style"
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.subtitle_track)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showTrackPicker(C.TRACK_TYPE_TEXT)
                    1 -> {
                        val controller = player ?: return@setItems
                        controller.trackSelectionParameters =
                            controller.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                    }
                    2 -> subtitlePicker.launch(arrayOf("*/*"))
                    3 -> showDelayDialog()
                    4 -> showSubtitleStyleMenu()
                }
            }
            .show()
    }

    private fun showSubtitleStyleMenu() {
        val sizes = floatArrayOf(0.04f, 0.055f, 0.07f, 0.09f)
        val sizeNames = arrayOf("Small", "Medium", "Large", "Extra large")
        val colors = intArrayOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN)
        val colorNames = arrayOf("White", "Yellow", "Cyan", "Green")
        val bgs = intArrayOf(0x66000000, Color.TRANSPARENT, Color.BLACK)
        val bgNames = arrayOf("Semi-transparent", "Transparent", "Black")
        val paddings = floatArrayOf(0.02f, 0.08f, 0.15f)
        val paddingNames = arrayOf("Low", "Medium", "High")

        fun nearestIndex(values: FloatArray, v: Float): Int {
            var best = 0
            var bestDiff = Float.MAX_VALUE
            values.forEachIndexed { i, candidate ->
                val diff = abs(candidate - v)
                if (diff < bestDiff) {
                    bestDiff = diff
                    best = i
                }
            }
            return best
        }

        val sizeIdx = nearestIndex(
            sizes, normalizeFraction(subtitleSize, 0.055f, 0.02f, 0.12f)
        )
        val colorIdx = colors.indexOf(
            if (subtitleColor == 0) Color.WHITE else subtitleColor
        ).takeIf { it >= 0 } ?: 0
        val bgIdx = bgs.indexOf(subtitleBg).takeIf { it >= 0 } ?: 0
        val padIdx = nearestIndex(
            paddings, normalizeFraction(subtitleBottomPadding, 0.08f, 0f, 0.4f)
        )

        val items = arrayOf(
            "Size: ${sizeNames[sizeIdx]}",
            "Color: ${colorNames[colorIdx]}",
            "Background: ${bgNames[bgIdx]}",
            "Bottom padding: ${paddingNames[padIdx]}"
        )
        AlertDialog.Builder(this)
            .setTitle("Subtitle style")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> subtitleSize = sizes[(sizeIdx + 1) % sizes.size]
                    1 -> subtitleColor = colors[(colorIdx + 1) % colors.size]
                    2 -> subtitleBg = bgs[(bgIdx + 1) % bgs.size]
                    3 -> subtitleBottomPadding = paddings[(padIdx + 1) % paddings.size]
                }
                styleSubtitles()
                showSubtitleStyleMenu()
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun showDelayDialog() {
        var delayMs = Prefs.subtitleDelayMs(this, mediaUri)
        val label = TextView(this).apply {
            textSize = 18f
            setPadding(48, 32, 48, 32)
        }
        fun refresh() {
            label.text =
                "${getString(R.string.subtitle_delay)}: ${"%.1f".format(delayMs / 1000.0)}s"
        }
        fun applyDelay() {
            Prefs.setSubtitleDelayMs(this, mediaUri, delayMs)
            refresh()
            if (externalSubUri != null) {
                applyExternalSubtitle()
            } else {
                // Embedded subtitle tracks cannot be time-shifted; the
                // delay only applies to a loaded .srt/.vtt file.
                Toast.makeText(
                    this,
                    "Delay works with a loaded .srt/.vtt file; " +
                        "embedded subtitles can't be shifted",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        refresh()
        val dialog = AlertDialog.Builder(this)
            .setView(label)
            .setPositiveButton("+0.5s", null)
            .setNegativeButton("-0.5s", null)
            .setNeutralButton(android.R.string.ok, null)
            .show()
        // Keep the dialog open so +/- can be tapped repeatedly.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            delayMs += 500
            applyDelay()
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            delayMs -= 500
            applyDelay()
        }
    }

    private fun showSpeedPicker() {
        val labels = (speeds.map { "${it}x" } +
            "Pitch: ${currentPitch}x…").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.speed)
            .setSingleChoiceItems(labels, speedIndex) { dialog, which ->
                dialog.dismiss()
                if (which < speeds.size) {
                    speedIndex = which
                    applySpeedPitch()
                    findViewById<TextView>(R.id.btnSpeed).text =
                        if (speeds[which] == 1f) "1X" else "${speeds[which]}X"
                    showHint("${speeds[which]}x")
                } else {
                    showPitchPicker()
                }
            }
            .show()
    }

    private fun showPitchPicker() {
        val labels = pitches.map { "${it}x" }.toTypedArray()
        val checked = pitches.indexOfFirst { it == currentPitch }
        AlertDialog.Builder(this)
            .setTitle("Pitch")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                currentPitch = pitches[which]
                applySpeedPitch()
                showHint("Pitch ${currentPitch}x")
                dialog.dismiss()
            }
            .show()
    }

    private fun applySpeedPitch() {
        player?.setPlaybackParameters(
            PlaybackParameters(speeds[speedIndex], currentPitch)
        )
    }

    private fun displayName(uri: Uri): String {
        var name = uri.lastPathSegment ?: "subtitle.srt"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
            }
        } catch (e: Exception) {
            // keep fallback name
        }
        return name
    }

    // ---------------- zoom / pan / mirror ----------------

    private fun applyTransform() {
        playerView.scaleX = (if (mirrored) -1f else 1f) * zoomScale
        playerView.scaleY = zoomScale
        val maxTx = playerView.width * (zoomScale - 1f) / 2f
        val maxTy = playerView.height * (zoomScale - 1f) / 2f
        playerView.translationX = playerView.translationX.coerceIn(-maxTx, maxTx)
        playerView.translationY = playerView.translationY.coerceIn(-maxTy, maxTy)
    }

    private fun resetZoom() {
        zoomScale = 1f
        playerView.translationX = 0f
        playerView.translationY = 0f
        applyTransform()
        showHint("Zoom reset")
    }

    // ---------------- gestures ----------------

    private fun setupGestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = maxOf(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        var startX = 0f
        var startY = 0f
        var startVolPercent = 0f
        var startBrightness = 0.5f
        var startPos = 0L
        var startTransX = 0f
        var startTransY = 0f
        // 0 none, 1 volume, 2 brightness, 3 seek, 4 pan, 5 disabled/ignore
        var mode = 0
        var longPressActive = false
        var multiTouch = false

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (locked) return true
                    zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1f, 4f)
                    if (zoomScale <= 1.01f) {
                        zoomScale = 1f
                        playerView.translationX = 0f
                        playerView.translationY = 0f
                    }
                    applyTransform()
                    showHint("Zoom ${(zoomScale * 100).toInt()}%")
                    return true
                }
            }
        )

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (locked) return true
                val centerX = e.x in gestureLayer.width * 0.35f..gestureLayer.width * 0.65f
                val centerY = e.y in gestureLayer.height * 0.25f..gestureLayer.height * 0.75f
                if (centerX && centerY) {
                    // Center tap toggles play/pause; side taps show/hide
                    // controls, so the two never conflict.
                    val p = player ?: return true
                    if (p.isPlaying) {
                        p.pause()
                        showCenterFeedback(R.drawable.ic_p_pause)
                    } else {
                        p.play()
                        showCenterFeedback(R.drawable.ic_p_play)
                    }
                    setControlsVisible(true)
                    scheduleHideControls()
                } else {
                    setControlsVisible(!controlsVisible)
                    if (controlsVisible) scheduleHideControls()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked) return true
                val p = player ?: return true
                val sec = doubleTapSec.takeIf { it in 1..60 } ?: 10
                val forward = e.x > gestureLayer.width / 2
                val deltaMs = sec * 1000L
                val target = (p.currentPosition + if (forward) deltaMs else -deltaMs)
                    .coerceIn(0, maxOf(0, p.duration))
                p.seekTo(target)
                showCenterFeedback(if (forward) R.drawable.ic_p_next else R.drawable.ic_p_prev)
                showHint(if (forward) "+${sec}s" else "-${sec}s")
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (locked) return
                val speed = longPressSpeed.takeIf { it in 0.25f..4f } ?: 2f
                longPressActive = true
                player?.setPlaybackParameters(PlaybackParameters(speed, currentPitch))
                showHint("${speed}x")
            }
        })

        fun applyVolumePercent(percent: Float) {
            val pct = percent.coerceIn(0f, 200f)
            if (pct <= 100f) {
                val vol = (pct / 100f * maxVol).toInt().coerceIn(0, maxVol)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                if (currentBoostMb != 0) applyBoost(0, quiet = true)
            } else {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
                // 100%..200% maps to 0..+1000mB LoudnessEnhancer gain.
                applyBoost(((pct - 100f) * 10f).toInt(), quiet = true)
            }
            showHint("🔊 ${pct.toInt()}%")
        }

        gestureLayer.setOnTouchListener { _, event ->
            if (locked) return@setOnTouchListener true
            scaleDetector.onTouchEvent(event)
            if (event.pointerCount > 1) multiTouch = true
            if (multiTouch) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    multiTouch = false
                    mode = 0
                }
                return@setOnTouchListener true
            }
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    mode = 0
                    val streamVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startVolPercent = streamVol * 100f / maxVol +
                        if (streamVol >= maxVol) currentBoostMb / 10f else 0f
                    startBrightness = window.attributes.screenBrightness
                        .takeIf { it >= 0 } ?: 0.5f
                    startPos = player?.currentPosition ?: 0
                    startTransX = playerView.translationX
                    startTransY = playerView.translationY
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (mode == 0 && (abs(dx) > 40 || abs(dy) > 40)) {
                        mode = when {
                            zoomScale > 1.01f -> 4 // pan while zoomed
                            abs(dx) > abs(dy) -> if (gestureSeek) 3 else 5
                            event.x > gestureLayer.width / 2 ->
                                if (gestureVolume) 1 else 5
                            else -> if (gestureBrightness) 2 else 5
                        }
                    }
                    when (mode) {
                        1 -> {
                            val frac = -dy / maxOf(1, gestureLayer.height)
                            applyVolumePercent(startVolPercent + frac * 100f)
                        }
                        2 -> {
                            val frac = -dy / maxOf(1, gestureLayer.height)
                            val b = (startBrightness + frac).coerceIn(0.01f, 1f)
                            window.attributes = window.attributes.apply {
                                screenBrightness = b
                            }
                            showHint("☀ ${(b * 100).toInt()}%")
                        }
                        3 -> {
                            val dur = player?.duration ?: 0
                            if (dur > 0) {
                                val delta =
                                    (dx / maxOf(1, gestureLayer.width) * 120_000).toLong()
                                val target = (startPos + delta).coerceIn(0, dur)
                                showHint(
                                    "${formatDuration(target)} / ${formatDuration(dur)}"
                                )
                                // Seek on release to avoid scrub jank.
                                seekBar.progress = (target * 1000 / dur).toInt()
                            }
                        }
                        4 -> {
                            playerView.translationX = startTransX + dx
                            playerView.translationY = startTransY + dy
                            applyTransform() // clamps translation
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode == 3) {
                        val dur = player?.duration ?: 0
                        if (dur > 0) {
                            val delta = ((event.x - startX) /
                                maxOf(1, gestureLayer.width) * 120_000).toLong()
                            player?.seekTo((startPos + delta).coerceIn(0, dur))
                        }
                    }
                    if (mode == 1) {
                        // Persist boost reached by the gesture (0..1000mB).
                        volumeBoostMb = currentBoostMb
                    }
                    if (longPressActive) {
                        longPressActive = false
                        applySpeedPitch()
                    }
                    mode = 0
                }
            }
            true
        }
    }

    // ---------------- lifecycle / PiP ----------------

    private fun pipParams(): PictureInPictureParams {
        val vs = player?.videoSize
        val ratio = if (vs != null && vs.width > 0 && vs.height > 0) {
            val r = vs.width.toFloat() / vs.height
            if (r in 0.42f..2.39f) Rational(vs.width, vs.height) else Rational(16, 9)
        } else Rational(16, 9)
        val builder = PictureInPictureParams.Builder().setAspectRatio(ratio)
        if (Build.VERSION.SDK_INT >= 31) {
            // Home gesture auto-enters PiP while playing (Android 12+).
            builder.setAutoEnterEnabled(minimizeOnBack && player?.isPlaying == true)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                setPictureInPictureParams(pipParams())
            } catch (e: Exception) {
                // PiP not available on this device; ignore.
            }
        }
    }

    private fun canUsePip(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        if (!packageManager.hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE
            )
        ) return false
        // User can turn PiP off per-app in system Settings (AppOps).
        return try {
            val ops = getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_PICTURE_IN_PICTURE, android.os.Process.myUid(), packageName
                )
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(
                    AppOpsManager.OPSTR_PICTURE_IN_PICTURE, android.os.Process.myUid(), packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            true
        }
    }

    /** Returns true if PiP entry was accepted. */
    private fun enterPip(): Boolean {
        if (!canUsePip()) {
            Toast.makeText(
                this,
                "Mini player is off for HV Player in system Settings",
                Toast.LENGTH_LONG
            ).show()
            return false
        }
        return try {
            pipEntering = true
            val entered = enterPictureInPictureMode(pipParams())
            if (!entered) pipEntering = false
            entered
        } catch (e: Exception) {
            pipEntering = false
            Toast.makeText(
                this,
                "Mini player is off for HV Player in system Settings",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (locked) {
            btnUnlock.visibility = View.VISIBLE
            return
        }
        if (minimizeOnBack && player?.isPlaying == true && !isInPictureInPictureMode) {
            // Minimize: video keeps playing in the PiP mini player;
            // tapping it returns here full-screen (system behaviour).
            if (enterPip()) return
            // PiP denied/unavailable: keep playing in background
            // instead of stopping the video.
            backgroundMode = true
            moveTaskToBack(true)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (minimizeOnBack && !backgroundMode && player?.isPlaying == true &&
            Build.VERSION.SDK_INT >= 26 && !isInPictureInPictureMode
        ) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipEntering = false
        if (isInPictureInPictureMode) {
            setControlsVisible(false)
        } else {
            // Returned from mini player: show controls again.
            setControlsVisible(true)
            scheduleHideControls()
        }
    }

    private fun saveResume() {
        if (resumePromptShowing) return
        val p = player ?: return
        if (p.duration > 0 && mediaUri.isNotEmpty()) {
            Prefs.saveResume(this, mediaUri, p.currentPosition, p.duration, mediaTitle)
        }
    }

    override fun onResume() {
        super.onResume()
        backgroundMode = false
        if (!isInPictureInPictureMode) pipEntering = false
        updatePipParams()
    }

    override fun onPause() {
        super.onPause()
        saveResume()
        // Keep playing in PiP / background mode; pause otherwise.
        if (!backgroundMode && !pipEntering && !isInPictureInPictureMode) {
            player?.pause()
        }
    }

    override fun onDestroy() {
        saveResume()
        handler.removeCallbacksAndMessages(null)
        // Effects are activity-owned; releasing avoids stacked gain from
        // repeated activity instances on the same audio session.
        try {
            loudnessEnhancer?.release()
        } catch (e: Exception) {
            // ignore
        }
        try {
            equalizer?.release()
        } catch (e: Exception) {
            // ignore
        }
        loudnessEnhancer = null
        equalizer = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        player = null
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

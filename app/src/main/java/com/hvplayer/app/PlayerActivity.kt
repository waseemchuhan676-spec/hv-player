package com.hvplayer.app

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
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
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.CaptionStyleCompat
import com.google.common.util.concurrent.ListenableFuture
import com.hvplayer.app.Prefs.preferredAudioLang
import com.hvplayer.app.Prefs.preferredSubtitleLang
import kotlin.math.abs

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_TITLE = "extra_title"
    }

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null

    private lateinit var playerView: PlayerView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var hint: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var btnPlayPause: Button
    private lateinit var btnUnlock: Button

    private var mediaUri: String = ""
    private var mediaTitle: String = ""
    private var controlsVisible = true
    private var locked = false
    private var backgroundMode = false
    private var externalSubUri: Uri? = null
    private var externalSubName: String = ""
    private var externalSubArabic = false
    private var resizeModeIndex = 0
    private var speedIndex = 3 // 1.0x in SPEEDS
    private var seeking = false

    private val handler = Handler(Looper.getMainLooper())
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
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

        mediaUri = intent.getStringExtra(EXTRA_URI)
            ?: intent.data?.toString() ?: ""
        mediaTitle = intent.getStringExtra(EXTRA_TITLE)
            ?: intent.data?.lastPathSegment ?: "Video"
        if (mediaUri.isEmpty()) {
            finish()
            return
        }

        playerView = findViewById(R.id.playerView)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)
        hint = findViewById(R.id.gestureHint)
        seekBar = findViewById(R.id.seekBar)
        timeCurrent = findViewById(R.id.timeCurrent)
        timeTotal = findViewById(R.id.timeTotal)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnUnlock = findViewById(R.id.btnUnlock)
        findViewById<TextView>(R.id.videoTitle).text = mediaTitle

        setupButtons()
        setupGestures()
        connectController()
    }

    // ---------------- controller / playback ----------------

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val controller = future.get()
            player = controller
            playerView.player = controller
            controller.addListener(playerListener)
            applyPreferredLanguages(controller)
            startPlayback(controller)
        }, { it.run() })
    }

    private fun startPlayback(controller: MediaController) {
        val resume = Prefs.resumeFor(this, mediaUri)
        controller.setMediaItem(buildMediaItem())
        controller.prepare()
        if (resume != null && resume.posMs > 0) {
            controller.seekTo(resume.posMs)
            Toast.makeText(
                this,
                getString(R.string.resume_from, formatDuration(resume.posMs)),
                Toast.LENGTH_SHORT
            ).show()
        }
        controller.play()
        handler.post(tick)
        handler.postDelayed(saveTick, 5_000)
        scheduleHideControls()
    }

    private fun buildMediaItem(): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(mediaUri)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(mediaTitle).build()
            )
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
        return builder.build()
    }

    private fun externalSubFile(): Triple<java.io.File, String, Boolean>? {
        val uri = externalSubUri ?: return null
        val delay = Prefs.subtitleDelayMs(this, mediaUri)
        val prepared = SubtitleUtils.prepare(this, uri, externalSubName, delay)
            ?: return null
        return Triple(prepared.file, prepared.mimeType, prepared.hasArabicScript)
    }

    private fun applyExternalSubtitle() {
        val controller = player ?: return
        val pos = controller.currentPosition
        val wasPlaying = controller.isPlaying
        controller.setMediaItem(buildMediaItem())
        controller.prepare()
        controller.seekTo(pos)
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
            btnPlayPause.text = if (isPlaying) "⏸" else "▶"
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                Prefs.clearResume(this@PlayerActivity, mediaUri)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            styleSubtitles()
        }

        override fun onPlayerError(error: PlaybackException) {
            val name = error.errorCodeName
            val msg = if (name.contains("DECODER") || name.contains("AUDIO")) {
                // AC3/EAC3/DTS without FFmpeg extension lands here:
                // clear message + track switch, never silent video.
                getString(R.string.error_audio_codec)
            } else {
                getString(R.string.error_generic) + " ($name)"
            }
            AlertDialog.Builder(this@PlayerActivity)
                .setMessage(msg)
                .setPositiveButton(R.string.audio_track) { _, _ -> showTrackPicker(C.TRACK_TYPE_AUDIO) }
                .setNegativeButton(android.R.string.ok, null)
                .show()
        }
    }

    /** Nastaliq typeface for Urdu/Arabic subtitles, readable size + bg. */
    private fun styleSubtitles() {
        val subView: SubtitleView = playerView.subtitleView ?: return
        val typeface: Typeface? = if (externalSubArabic) {
            try {
                ResourcesCompat.getFont(this, R.font.noto_nastaliq_urdu)
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        subView.setStyle(
            CaptionStyleCompat(
                android.graphics.Color.WHITE,
                0x66000000,
                android.graphics.Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                android.graphics.Color.BLACK,
                typeface
            )
        )
        subView.setFractionalTextSize(0.055f)
        // ExoPlayer Cue rendering is bidi-aware; Nastaliq font does the rest.
        subView.setApplyEmbeddedStyles(false)
        subView.setApplyEmbeddedFontSizes(false)
    }

    // ---------------- controls ----------------

    private fun setupButtons() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        btnPlayPause.setOnClickListener {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
            scheduleHideControls()
        }
        findViewById<View>(R.id.btnAudio).setOnClickListener {
            showTrackPicker(C.TRACK_TYPE_AUDIO)
        }
        findViewById<View>(R.id.btnSubs).setOnClickListener { showSubtitleMenu() }
        findViewById<View>(R.id.btnSpeed).setOnClickListener { showSpeedPicker() }
        findViewById<View>(R.id.btnAspect).setOnClickListener {
            resizeModeIndex = (resizeModeIndex + 1) % 3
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
        findViewById<View>(R.id.btnBackground).setOnClickListener {
            backgroundMode = true
            moveTaskToBack(true)
        }
        findViewById<View>(R.id.btnPip).setOnClickListener { enterPip() }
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
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControls)
        if (!locked) handler.postDelayed(hideControls, 3_500)
    }

    private fun showHint(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        handler.postDelayed({ hint.visibility = View.GONE }, 700)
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
            Toast.makeText(this, R.string.empty_library, Toast.LENGTH_SHORT).show()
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
            getString(R.string.subtitle_delay) + " (${"%.1f".format(delaySec)}s)"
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
                }
            }
            .show()
    }

    private fun showDelayDialog() {
        var delayMs = Prefs.subtitleDelayMs(this, mediaUri)
        val label = TextView(this).apply {
            textSize = 18f
            setPadding(48, 32, 48, 32)
        }
        fun refresh() {
            label.text = "${getString(R.string.subtitle_delay)}: ${"%.1f".format(delayMs / 1000.0)}s"
        }
        refresh()
        AlertDialog.Builder(this)
            .setView(label)
            .setPositiveButton("+0.5s") { _, _ ->
                delayMs += 500
                Prefs.setSubtitleDelayMs(this, mediaUri, delayMs)
                if (externalSubUri != null) applyExternalSubtitle()
            }
            .setNegativeButton("-0.5s") { _, _ ->
                delayMs -= 500
                Prefs.setSubtitleDelayMs(this, mediaUri, delayMs)
                if (externalSubUri != null) applyExternalSubtitle()
            }
            .setNeutralButton(android.R.string.ok, null)
            .show()
    }

    private fun showSpeedPicker() {
        val labels = speeds.map { "${it}x" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.speed)
            .setSingleChoiceItems(labels, speedIndex) { dialog, which ->
                speedIndex = which
                player?.setPlaybackSpeed(speeds[which])
                dialog.dismiss()
            }
            .show()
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

    // ---------------- gestures ----------------

    private fun setupGestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        var startX = 0f
        var startY = 0f
        var startVol = 0
        var startBrightness = 0.5f
        var startPos = 0L
        var mode = 0 // 0 none, 1 volume, 2 brightness, 3 seek
        var longPressSpeed = false

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!locked) {
                    setControlsVisible(!controlsVisible)
                    if (controlsVisible) scheduleHideControls()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked) return true
                val p = player ?: return true
                val forward = e.x > playerView.width / 2
                val target = (p.currentPosition + if (forward) 10_000 else -10_000)
                    .coerceIn(0, maxOf(0, p.duration))
                p.seekTo(target)
                showHint(if (forward) "+10s" else "-10s")
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (locked) return
                longPressSpeed = true
                player?.setPlaybackSpeed(2f)
                showHint("2x")
            }
        })

        findViewById<View>(R.id.gestureLayer).setOnTouchListener { _, event ->
            if (locked) return@setOnTouchListener true
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    mode = 0
                    startVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startBrightness = window.attributes.screenBrightness
                        .takeIf { it >= 0 } ?: 0.5f
                    startPos = player?.currentPosition ?: 0
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (mode == 0 && (abs(dx) > 40 || abs(dy) > 40)) {
                        mode = when {
                            abs(dx) > abs(dy) -> 3
                            event.x > playerView.width / 2 -> 1
                            else -> 2
                        }
                    }
                    when (mode) {
                        1 -> {
                            val frac = -dy / playerView.height
                            val vol = (startVol + frac * maxVol).toInt()
                                .coerceIn(0, maxVol)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                            showHint("🔊 ${vol * 100 / maxOf(1, maxVol)}%")
                        }
                        2 -> {
                            val frac = -dy / playerView.height
                            val b = (startBrightness + frac).coerceIn(0.01f, 1f)
                            window.attributes = window.attributes.apply {
                                screenBrightness = b
                            }
                            showHint("☀ ${(b * 100).toInt()}%")
                        }
                        3 -> {
                            val dur = player?.duration ?: 0
                            if (dur > 0) {
                                val delta = (dx / playerView.width * 120_000).toLong()
                                val target = (startPos + delta).coerceIn(0, dur)
                                showHint(
                                    "${formatDuration(target)} / ${formatDuration(dur)}"
                                )
                                // Seek on release to avoid scrub jank.
                                seekBar.progress = (target * 1000 / dur).toInt()
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode == 3) {
                        val dur = player?.duration ?: 0
                        if (dur > 0) {
                            val delta = ((event.x - startX) / playerView.width * 120_000).toLong()
                            player?.seekTo((startPos + delta).coerceIn(0, dur))
                        }
                    }
                    if (longPressSpeed) {
                        longPressSpeed = false
                        player?.setPlaybackSpeed(speeds[speedIndex])
                    }
                    mode = 0
                }
            }
            true
        }
    }

    // ---------------- lifecycle / PiP ----------------

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } else {
            Toast.makeText(this, R.string.pip, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!backgroundMode && player?.isPlaying == true &&
            Build.VERSION.SDK_INT >= 26 && !isInPictureInPictureMode
        ) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) setControlsVisible(false)
    }

    private fun saveResume() {
        val p = player ?: return
        if (p.duration > 0) {
            Prefs.saveResume(this, mediaUri, p.currentPosition, p.duration, mediaTitle)
        }
    }

    override fun onPause() {
        super.onPause()
        saveResume()
        // Keep playing in PiP / background mode; pause otherwise.
        if (!backgroundMode && !isInPictureInPictureMode) {
            player?.pause()
        }
    }

    override fun onDestroy() {
        saveResume()
        handler.removeCallbacksAndMessages(null)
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

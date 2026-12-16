package com.hvplayer.app

import android.content.ComponentName
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

/**
 * Dedicated Music player. Tapping a song in the Music tab opens this
 * screen and starts playback immediately with the visible music list
 * as the queue. Playback itself lives in PlaybackService, so the
 * background notification keeps working after leaving this screen.
 */
class AudioPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URIS = "extra_audio_uris"
        const val EXTRA_TITLES = "extra_audio_titles"
        const val EXTRA_ARTISTS = "extra_audio_artists"
        const val EXTRA_ALBUMS = "extra_audio_albums"
        const val EXTRA_INDEX = "extra_audio_index"
        const val EXTRA_RESUME_EXISTING = "extra_audio_resume_existing"
    }

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null
    private var uris: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var artists: List<String> = emptyList()
    private var albums: List<String> = emptyList()
    private var index = 0
    private var seeking = false
    private val handler = Handler(Looper.getMainLooper())
    private val artExecutor = Executors.newSingleThreadExecutor()

    private lateinit var art: ImageView
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeView: TextView
    private lateinit var totalView: TextView
    private lateinit var playButton: ImageButton
    private lateinit var shuffleButton: Button
    private lateinit var repeatButton: Button
    private lateinit var queueList: ListView

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updateButtons()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            index = player?.currentMediaItemIndex ?: index
            Prefs.saveAudioQueue(this@AudioPlayerActivity, uris, titles, artists, albums, index)
            showCurrent()
            updateButtons()
        }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = updateButtons()
        override fun onRepeatModeChanged(repeatMode: Int) = updateButtons()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_audio_player)
        uris = intent.getStringArrayExtra(EXTRA_URIS)?.filter { it.isNotEmpty() } ?: emptyList()
        titles = intent.getStringArrayExtra(EXTRA_TITLES)?.toList() ?: emptyList()
        artists = intent.getStringArrayExtra(EXTRA_ARTISTS)?.toList() ?: emptyList()
        albums = intent.getStringArrayExtra(EXTRA_ALBUMS)?.toList() ?: emptyList()
        index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, maxOf(0, uris.lastIndex))
        if (uris.isEmpty()) {
            finish()
            return
        }

        art = findViewById(R.id.audioArt)
        titleView = findViewById(R.id.audioTitle)
        artistView = findViewById(R.id.audioArtist)
        seek = findViewById(R.id.audioSeek)
        timeView = findViewById(R.id.audioTime)
        totalView = findViewById(R.id.audioTotal)
        playButton = findViewById(R.id.audioPlay)
        shuffleButton = findViewById(R.id.audioShuffle)
        repeatButton = findViewById(R.id.audioRepeat)
        queueList = findViewById(R.id.audioQueue)

        findViewById<ImageButton>(R.id.audioBack).setOnClickListener { finish() }
        playButton.setOnClickListener {
            val p = player ?: return@setOnClickListener
            if (p.isPlaying) p.pause() else p.play()
        }
        findViewById<ImageButton>(R.id.audioPrev).setOnClickListener {
            player?.seekToPreviousMediaItem()
        }
        findViewById<ImageButton>(R.id.audioNext).setOnClickListener {
            player?.seekToNextMediaItem()
        }
        shuffleButton.setOnClickListener {
            val p = player ?: return@setOnClickListener
            p.shuffleModeEnabled = !p.shuffleModeEnabled
            updateButtons()
        }
        repeatButton.setOnClickListener {
            val p = player ?: return@setOnClickListener
            p.repeatMode = when (p.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            updateButtons()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration ?: 0L
                    if (dur > 0) timeView.text = formatDuration(dur * progress / 1000)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                val dur = player?.duration ?: 0L
                if (dur > 0 && sb != null) player?.seekTo(dur * sb.progress / 1000)
            }
        })

        queueList.adapter = ArrayAdapter(
            this, android.R.layout.simple_list_item_1,
            uris.indices.map { i ->
                val artist = artists.getOrNull(i).orEmpty()
                if (artist.isBlank()) titles.getOrElse(i) { "Song" }
                else "${titles.getOrElse(i) { "Song" }} — $artist"
            }
        )
        queueList.setOnItemClickListener { _, _, position, _ ->
            index = position
            player?.seekTo(position, 0L)
            player?.play()
            showCurrent()
        }

        showCurrent()
        connect()
    }

    private fun connect() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (isDestroyed || isFinishing) return@addListener
            val controller = try {
                future.get()
            } catch (e: Exception) {
                Toast.makeText(this, "Could not start playback", Toast.LENGTH_SHORT).show()
                return@addListener
            }
            player = controller
            controller.addListener(listener)
            val resumeExisting = intent.getBooleanExtra(EXTRA_RESUME_EXISTING, false)
            val currentUri = controller.currentMediaItem?.localConfiguration?.uri?.toString()
            if (resumeExisting && currentUri != null && currentUri in uris &&
                controller.mediaItemCount > 0
            ) {
                // Reopened from mini bar: keep playing where it was.
                index = controller.currentMediaItemIndex
                showCurrent()
                updateButtons()
                handler.post(tick)
                return@addListener
            }
            val items = uris.mapIndexed { i, uri ->
                MediaItem.Builder()
                    .setUri(uri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(titles.getOrElse(i) { "Song" })
                            .setArtist(artists.getOrNull(i)?.takeIf { it.isNotBlank() })
                            .setAlbumTitle(albums.getOrNull(i)?.takeIf { it.isNotBlank() })
                            .build()
                    )
                    .build()
            }
            Prefs.saveAudioQueue(this, uris, titles, artists, albums, index)
            controller.setMediaItems(items, index, 0L)
            controller.prepare()
            controller.play() // tap = play immediately, no resume prompt
            updateButtons()
            handler.post(tick)
        }, { it.run() })
    }

    private fun showCurrent() {
        titleView.text = titles.getOrElse(index) { "Song" }
        val artist = artists.getOrNull(index).orEmpty()
        val album = albums.getOrNull(index).orEmpty()
        artistView.text = listOf(artist, album).filter { it.isNotBlank() }
            .joinToString(" • ").ifBlank { "Unknown artist" }
        queueList.setSelection(index)
        loadArt(uris.getOrNull(index))
    }

    private fun loadArt(uriString: String?) {
        art.setImageResource(R.drawable.ic_music)
        if (uriString.isNullOrEmpty()) return
        art.tag = uriString
        artExecutor.execute {
            val bitmap = try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, Uri.parse(uriString))
                    retriever.embeddedPicture?.let {
                        BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
                } finally {
                    retriever.release()
                }
            } catch (e: Exception) {
                null
            }
            if (bitmap != null) {
                runOnUiThread {
                    if (!isDestroyed && art.tag == uriString) art.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun updateProgress() {
        val p = player ?: return
        val dur = p.duration
        if (dur > 0) {
            totalView.text = formatDuration(dur)
            if (!seeking) {
                seek.progress = (p.currentPosition * 1000 / dur).toInt()
                timeView.text = formatDuration(p.currentPosition)
            }
        }
    }

    private fun updateButtons() {
        val p = player
        playButton.setImageResource(
            if (p?.isPlaying == true) R.drawable.ic_p_pause else R.drawable.ic_p_play
        )
        shuffleButton.text = if (p?.shuffleModeEnabled == true) "Shuffle On" else "Shuffle"
        repeatButton.text = when (p?.repeatMode) {
            Player.REPEAT_MODE_ALL -> "Repeat All"
            Player.REPEAT_MODE_ONE -> "Repeat One"
            else -> "Repeat"
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        artExecutor.shutdownNow()
        player?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        player = null
        super.onDestroy()
    }
}

package com.hvplayer.app

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.net.Uri as AndroidUri
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hvplayer.app.Prefs.audioChannelMode
import com.hvplayer.app.Prefs.autoCheckUpdates
import com.hvplayer.app.Prefs.autoPlayNext
import com.hvplayer.app.Prefs.lastUpdateCheckMs
import com.hvplayer.app.Prefs.decoderMode
import com.hvplayer.app.Prefs.doubleTapSec
import com.hvplayer.app.Prefs.gestureBrightness
import com.hvplayer.app.Prefs.gestureSeek
import com.hvplayer.app.Prefs.gestureVolume
import com.hvplayer.app.Prefs.gridMode
import com.hvplayer.app.Prefs.lastLibrarySeenSec
import com.hvplayer.app.Prefs.minimizeOnBack
import com.hvplayer.app.Prefs.preferredAudioLang
import com.hvplayer.app.Prefs.preferredSubtitleLang
import com.hvplayer.app.Prefs.resumePrompt
import com.hvplayer.app.Prefs.sortMode
import com.hvplayer.app.Prefs.subtitleBg
import com.hvplayer.app.Prefs.subtitleColor
import com.hvplayer.app.Prefs.subtitleSize
import com.hvplayer.app.Prefs.themeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Tab { ALL, FOLDERS, WHATSAPP, CONTINUE, RECENT, FAVORITES, AUDIO, PRIVATE }

    private var allVideos: List<VideoItem> = emptyList()
    private var allAudio: List<VideoItem>? = null // null = not loaded yet
    private var tab = Tab.FOLDERS
    private var meOpen = false
    private var query = ""
    private var openFolder: String? = null
    private var privateUnlocked = false
    private var visibleItems: List<VideoItem> = emptyList()
    private var newVideoUris: Set<String> = emptySet()
    private var libraryLoaded = false
    private var libraryLoading = false
    private var permissionAsked = false
    private var splashDone = false
    private var lastLoadMs = 0L
    private var limitedBannerTapped = false
    private var mediaObserver: ContentObserver? = null
    private lateinit var splashBox: View
    private var miniFuture: ListenableFuture<MediaController>? = null
    private var miniPlayer: MediaController? = null

    private var selectionMode = false
    private val selectedUris = mutableSetOf<String>()

    private lateinit var list: RecyclerView
    private lateinit var permissionBox: View
    private lateinit var emptyLabel: TextView
    private lateinit var countLabel: TextView
    private lateinit var selectionBar: View
    private lateinit var selectionCount: TextView
    private lateinit var btnGrid: ImageButton
    private lateinit var mainScreen: View
    private lateinit var meScreen: View
    private lateinit var titleLabel: TextView
    private lateinit var searchBox: EditText
    private var videoAdapter: VideoAdapter? = null
    private var resumeFabItem: VideoItem? = null
    private var resumeFabPosMs: Long = 0L

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && hasFullPermission()) loadLibrary()
            else if (hasLimitedPermission() || chosenUris().isNotEmpty()) loadLibrary()
            else showPermission()
        }

    private val limitedPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted || hasLimitedPermission() || hasFullPermission()) loadLibrary()
            else showPermission()
        }

    private val chooseFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                uris.forEach { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e: Exception) { }
                }
                saveChosenUris((chosenUris() + uris.map { it.toString() }).distinct())
                loadLibrary()
            } else if (!hasPermission()) showPermission()
        }

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) loadAudio() else render()
        }

    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                toast(getString(R.string.deleted))
                exitSelection()
                loadLibrary(refreshAudio = true)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyThemeMode() // before setContentView
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        list = findViewById(R.id.videoList)
        permissionBox = findViewById(R.id.permissionBox)
        emptyLabel = findViewById(R.id.emptyLabel)
        countLabel = findViewById(R.id.countLabel)
        selectionBar = findViewById(R.id.selectionBar)
        selectionCount = findViewById(R.id.selectionCount)
        btnGrid = findViewById(R.id.btnGrid)
        mainScreen = findViewById(R.id.mainScreen)
        meScreen = findViewById(R.id.meScreen)
        titleLabel = findViewById(R.id.titleLabel)
        searchBox = findViewById(R.id.searchBox)
        splashBox = findViewById(R.id.splashBox)
        findViewById<View>(R.id.btnFolderBack).setOnClickListener { onBackPressed() }
        findViewById<View>(R.id.btnResumeFab).setOnClickListener { playLastVideo() }
        findViewById<View>(R.id.btnResumeFab).setOnLongClickListener {
            val item = resumeFabItem ?: return@setOnLongClickListener false
            toast(
                if (resumeFabPosMs > 0) {
                    item.title + " • " + getString(
                        R.string.resume_from, formatDuration(resumeFabPosMs))
                } else item.title
            )
            true
        }
        findViewById<View>(R.id.miniBar).setOnClickListener { openMiniPlayer() }
        findViewById<View>(R.id.miniPlay).setOnClickListener {
            val c = miniPlayer ?: return@setOnClickListener
            if (c.isPlaying) c.pause() else c.play()
            updateMiniBar()
        }
        findViewById<View>(R.id.miniClose).setOnClickListener {
            miniPlayer?.stop()
            miniPlayer?.clearMediaItems()
            Prefs.clearAudioQueue(this)
            findViewById<View>(R.id.miniBar).visibility = View.GONE
        }

        findViewById<View>(R.id.btnPermission).setOnClickListener { requestPermission() }
        findViewById<View>(R.id.btnChooseFiles).setOnClickListener { chooseFiles() }
        findViewById<View>(R.id.btnOpenSettings).setOnClickListener { openAppSettings() }
        findViewById<View>(R.id.btnAll).setOnClickListener {
            meOpen = false; openFolder = null
            onTabSelected(if (tab == Tab.ALL) Tab.FOLDERS else Tab.ALL)
        }
        findViewById<View>(R.id.btnSearch).setOnClickListener {
            searchBox.visibility = if (searchBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (searchBox.visibility == View.VISIBLE) searchBox.requestFocus()
            else { searchBox.setText(""); query = ""; render() }
        }
        findViewById<View>(R.id.navLocal).setOnClickListener { meOpen = false; openFolder = null; onTabSelected(Tab.FOLDERS) }
        findViewById<View>(R.id.navMusic).setOnClickListener { meOpen = false; onTabSelected(Tab.AUDIO) }
        findViewById<View>(R.id.navMe).setOnClickListener { meOpen = true; exitSelection(); render() }
        findViewById<View>(R.id.meContinue).setOnClickListener { meOpen = false; onTabSelected(Tab.CONTINUE) }
        findViewById<View>(R.id.meRecent).setOnClickListener { meOpen = false; onTabSelected(Tab.RECENT) }
        findViewById<View>(R.id.meFavorites).setOnClickListener { meOpen = false; onTabSelected(Tab.FAVORITES) }
        findViewById<View>(R.id.meWhatsApp).setOnClickListener { meOpen = false; onTabSelected(Tab.WHATSAPP) }
        findViewById<View>(R.id.mePrivate).setOnClickListener { meOpen = false; onTabSelected(Tab.PRIVATE) }
        findViewById<View>(R.id.meUrl).setOnClickListener { showUrlDialog() }
        findViewById<View>(R.id.meSettings).setOnClickListener { showSettings() }
        findViewById<View>(R.id.meUpdate).setOnClickListener { checkForUpdates(manual = true) }
        maybeAutoCheckUpdates()
        findViewById<View>(R.id.btnSort).setOnClickListener { showSort() }
        findViewById<View>(R.id.limitedBanner).setOnClickListener {
            // Upgrade in-app first; Settings is only a last-resort link on
            // the permission screen if Android blocks the prompt.
            requestPermission()
        }
        btnGrid.setOnClickListener {
            gridMode = !gridMode
            updateGridButton()
            render()
        }
        updateGridButton()

        findViewById<View>(R.id.btnSelCancel).setOnClickListener { exitSelection(); render() }
        findViewById<View>(R.id.btnSelFavorite).setOnClickListener { selectionFavorite() }
        findViewById<View>(R.id.btnSelShare).setOnClickListener { selectionShare() }
        findViewById<View>(R.id.btnSelDelete).setOnClickListener { selectionDelete() }


        searchBox.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim()?.lowercase() ?: ""
                render()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        // Splash first (~1.2s, logo only), then permission prompt or folders.
        mainScreen.visibility = View.GONE
        permissionBox.visibility = View.GONE
        splashBox.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            splashDone = true
            splashBox.animate().alpha(0f).setDuration(220).withEndAction {
                splashBox.visibility = View.GONE
                if (hasPermission()) loadLibrary() else showPermission()
            }.start()
        }, 1200)
        // Auto-detect new videos (WhatsApp download, camera, etc.)
        mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (splashDone && hasPermission() && libraryLoaded &&
                    System.currentTimeMillis() - lastLoadMs > 3000
                ) loadLibrary()
            }
        }
        try {
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver!!)
            if (Build.VERSION.SDK_INT >= 29) {
                contentResolver.registerContentObserver(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    true, mediaObserver!!)
            }
        } catch (e: Exception) { }
    }

    override fun onDestroy() {
        mediaObserver?.let { try { contentResolver.unregisterContentObserver(it) } catch (e: Exception) {} }
        miniFuture?.let { MediaController.releaseFuture(it) }
        miniPlayer = null
        super.onDestroy()
    }

    private fun connectMiniBar() {
        if (Prefs.loadAudioQueue(this) == null) {
            findViewById<View>(R.id.miniBar).visibility = View.GONE
            return
        }
        if (miniPlayer != null) {
            updateMiniBar()
            return
        }
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        miniFuture = future
        future.addListener({
            if (isDestroyed || isFinishing) return@addListener
            miniPlayer = try { future.get() } catch (e: Exception) { null }
            miniPlayer?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = updateMiniBar()
                override fun onMediaItemTransition(
                    mediaItem: androidx.media3.common.MediaItem?, reason: Int
                ) = updateMiniBar()
            })
            updateMiniBar()
        }, { it.run() })
    }

    private fun updateMiniBar() {
        val bar = findViewById<View>(R.id.miniBar)
        val queue = Prefs.loadAudioQueue(this)
        val c = miniPlayer
        val currentUri = c?.currentMediaItem?.localConfiguration?.uri?.toString()
        if (queue == null || c == null || currentUri == null ||
            currentUri !in queue.uris || c.mediaItemCount == 0
        ) {
            bar.visibility = View.GONE
            return
        }
        bar.visibility = View.VISIBLE
        val idx = c.currentMediaItemIndex
        findViewById<TextView>(R.id.miniTitle).text =
            c.currentMediaItem?.mediaMetadata?.title?.toString()
                ?: queue.titles.getOrElse(idx) { "Music" }
        findViewById<ImageButton>(R.id.miniPlay).setImageResource(
            if (c.isPlaying) R.drawable.ic_p_pause else R.drawable.ic_p_play
        )
    }

    private fun openMiniPlayer() {
        val queue = Prefs.loadAudioQueue(this) ?: return
        startActivity(
            Intent(this, AudioPlayerActivity::class.java)
                .putExtra(AudioPlayerActivity.EXTRA_URIS, queue.uris.toTypedArray())
                .putExtra(AudioPlayerActivity.EXTRA_TITLES, queue.titles.toTypedArray())
                .putExtra(AudioPlayerActivity.EXTRA_ARTISTS, queue.artists.toTypedArray())
                .putExtra(AudioPlayerActivity.EXTRA_ALBUMS, queue.albums.toTypedArray())
                .putExtra(AudioPlayerActivity.EXTRA_INDEX, queue.index)
                .putExtra(AudioPlayerActivity.EXTRA_RESUME_EXISTING, true)
        )
    }

    override fun onResume() {
        super.onResume()
        connectMiniBar()
        if (!splashDone) return
        when {
            hasPermission() && !libraryLoaded && !libraryLoading -> loadLibrary()
            hasPermission() && libraryLoaded &&
                System.currentTimeMillis() - lastLoadMs > 15000 -> loadLibrary()
            hasPermission() && libraryLoaded -> render() // refresh resume bars
            !hasPermission() && libraryLoaded -> { libraryLoaded = false; showPermission() }
        }
    }

    private fun applyThemeMode() {
        val wanted = when (themeMode) {
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            2 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            else -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != wanted) {
            AppCompatDelegate.setDefaultNightMode(wanted)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- self-update (GitHub Releases; one Install tap, Android rule) ----
    private fun maybeAutoCheckUpdates() {
        if (!autoCheckUpdates) return
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckMs < 12 * 60 * 60 * 1000L) return
        lastUpdateCheckMs = now
        checkForUpdates(manual = false)
    }

    private fun checkForUpdates(manual: Boolean) {
        lifecycleScope.launch {
            val release = withContext(Dispatchers.IO) { AutoUpdater.fetchLatest() }
            if (isFinishing || isDestroyed) return@launch
            val current = try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
            } catch (e: Exception) { "0" }
            when {
                release == null -> if (manual) toast(getString(R.string.update_failed))
                AutoUpdater.isNewer(release.version, current) -> {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(getString(R.string.update_available, release.version))
                        .setMessage(getString(R.string.update_body))
                        .setPositiveButton(R.string.update_now) { _, _ ->
                            downloadAndInstall(release)
                        }
                        .setNegativeButton(R.string.update_later, null)
                        .show()
                }
                manual -> toast(getString(R.string.update_none))
            }
        }
    }

    private fun downloadAndInstall(release: AutoUpdater.Release) {
        if (!AutoUpdater.canInstall(this)) {
            toast(getString(R.string.update_allow_install))
            AutoUpdater.openInstallPermission(this)
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available, release.version))
            .setMessage(getString(R.string.update_downloading, 0))
            .setCancelable(false)
            .create()
        progress.show()
        lifecycleScope.launch {
            val apk = withContext(Dispatchers.IO) {
                AutoUpdater.download(this@MainActivity, release.apkUrl) { pct ->
                    runOnUiThread {
                        if (!isFinishing) progress.setMessage(
                            getString(R.string.update_downloading, pct))
                    }
                }
            }
            progress.dismiss()
            if (isFinishing || isDestroyed) return@launch
            if (apk != null) AutoUpdater.install(this@MainActivity, apk)
            else toast(getString(R.string.update_failed))
        }
    }

    // ---------------- permissions / loading ----------------

    private fun mediaPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasPermission(): Boolean =
        hasFullPermission() || hasLimitedPermission() || chosenUris().isNotEmpty()

    private fun chosenUris(): List<String> =
        getSharedPreferences("hv_prefs", MODE_PRIVATE)
            .getStringSet("chosen_video_uris", emptySet())?.toList() ?: emptyList()

    private fun saveChosenUris(uris: List<String>) {
        getSharedPreferences("hv_prefs", MODE_PRIVATE).edit()
            .putStringSet("chosen_video_uris", uris.toSet()).apply()
    }

    private fun hasFullPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, mediaPermission()) ==
            PackageManager.PERMISSION_GRANTED

    // Selected-videos access, requested only when the user taps Choose files.
    private fun hasLimitedPermission(): Boolean =
        Build.VERSION.SDK_INT >= 34 && !hasFullPermission() &&
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        try {
            startActivity(Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                AndroidUri.parse("package:$packageName")))
        } catch (e: Exception) { requestPermission() }
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission()) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermission() {
        permissionAsked = true
        permissionLauncher.launch(mediaPermission())
    }

    private fun chooseFiles() {
        if (Build.VERSION.SDK_INT >= 34) {
            limitedPermissionLauncher.launch(
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else {
            chooseFilesLauncher.launch(arrayOf("video/*"))
        }
    }

    private fun chosenItems(): List<VideoItem> = chosenUris().mapNotNull { raw ->
        val uri = AndroidUri.parse(raw)
        var name = "Video"
        var size = 0L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameI = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sizeI = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (nameI >= 0) c.getString(nameI)?.let { name = it }
                    if (sizeI >= 0) size = c.getLong(sizeI)
                }
            }
        } catch (e: Exception) { return@mapNotNull null }
        VideoItem(
            id = raw.hashCode().toLong(), uri = uri, title = name,
            durationMs = 0L, sizeBytes = size, dateAddedSec = 0L,
            folder = "Selected files", path = name, folderKey = "Selected files"
        )
    }

    private fun showPermission() {
        findViewById<View>(R.id.btnResumeFab).visibility = View.GONE
        permissionBox.visibility = View.VISIBLE
        mainScreen.visibility = View.GONE
        val permanentlyDenied = permissionAsked && !hasLimitedPermission() &&
            !shouldShowRequestPermissionRationale(mediaPermission())
        findViewById<TextView>(R.id.permissionBody).setText(
            when {
                hasLimitedPermission() -> R.string.permission_limited_body
                permanentlyDenied -> R.string.permission_denied_body
                else -> R.string.permission_body
            }
        )
        findViewById<Button>(R.id.btnPermission).setText(R.string.permission_grant)
        findViewById<View>(R.id.btnOpenSettings).visibility =
            if (permanentlyDenied) View.VISIBLE else View.GONE
    }

    private fun loadLibrary(refreshAudio: Boolean = false) {
        if (libraryLoading) return
        libraryLoading = true
        permissionBox.visibility = View.GONE
        mainScreen.visibility = View.VISIBLE
        if (!libraryLoaded) {
            emptyLabel.setText(R.string.loading_library)
            emptyLabel.visibility = View.VISIBLE
        }
        lifecycleScope.launch {
            allVideos = withContext(Dispatchers.IO) {
                val scanned = if (hasFullPermission() || hasLimitedPermission()) {
                    MediaRepo.loadVideos(this@MainActivity)
                } else emptyList()
                val known = scanned.map { it.uri.toString() }.toSet()
                scanned + chosenItems().filter { it.uri.toString() !in known }
            }
            val lastSeen = lastLibrarySeenSec
            newVideoUris = if (lastSeen > 0) {
                allVideos.filter { it.dateAddedSec > lastSeen }.map { it.uri.toString() }.toSet()
            } else emptySet()
            lastLibrarySeenSec = maxOf(
                System.currentTimeMillis() / 1000,
                allVideos.maxOfOrNull { it.dateAddedSec } ?: 0L
            )
            if (refreshAudio && allAudio != null && hasAudioPermission()) {
                allAudio = withContext(Dispatchers.IO) { MediaRepo.loadAudio(this@MainActivity) }
            }
            libraryLoaded = true
            libraryLoading = false
            lastLoadMs = System.currentTimeMillis()
            render()
        }
    }

    private fun loadAudio() {
        lifecycleScope.launch {
            allAudio = withContext(Dispatchers.IO) { MediaRepo.loadAudio(this@MainActivity) }
            render()
        }
    }

    // ---------------- tabs / rendering ----------------

    private fun onTabSelected(t: Tab) {
        exitSelection()
        openFolder = null
        if (t != Tab.PRIVATE) privateUnlocked = false
        if (query.isNotEmpty()) { searchBox.setText(""); query = "" }
        if (t in listOf(Tab.FAVORITES, Tab.RECENT, Tab.PRIVATE) &&
            allAudio == null && hasAudioPermission()
        ) loadAudio()
        when (t) {
            Tab.AUDIO -> {
                tab = t
                if (!hasAudioPermission()) audioPermissionLauncher.launch(audioPermission())
                else if (allAudio == null) loadAudio()
                render()
            }
            Tab.PRIVATE -> {
                tab = t
                when {
                    !Prefs.hasPrivatePin(this) -> showSetPin(
                        onDone = { privateUnlocked = true; render() },
                        onCancel = { backToAll() }
                    )
                    !privateUnlocked -> showEnterPin(
                        onOk = { privateUnlocked = true; render() },
                        onCancel = { backToAll() }
                    )
                    else -> render()
                }
                render() // locked/empty until PIN succeeds
            }
            else -> {
                tab = t
                render()
            }
        }
    }

    private fun backToAll() {
        meOpen = false
        tab = Tab.FOLDERS
        openFolder = null
        render()
    }

    private fun sorted(videos: List<VideoItem>): List<VideoItem> = when (sortMode) {
        1 -> videos.sortedBy { it.title.lowercase() }
        2 -> videos.sortedByDescending { it.sizeBytes }
        3 -> videos.sortedByDescending { it.durationMs }
        4 -> videos.sortedByDescending { it.title.lowercase() }
        else -> videos.sortedByDescending { it.dateAddedSec }
    }

    private fun matchesQuery(item: VideoItem): Boolean =
        query.isEmpty() || item.title.lowercase().contains(query) ||
            item.folder.lowercase().contains(query)

    private fun render() {
        if (!hasPermission()) { showPermission(); return }
        permissionBox.visibility = View.GONE
        mainScreen.visibility = View.VISIBLE
        meScreen.visibility = if (meOpen) View.VISIBLE else View.GONE
        list.visibility = if (meOpen) View.GONE else View.VISIBLE
        if (meOpen) emptyLabel.visibility = View.GONE
        titleLabel.text = when {
            meOpen -> getString(R.string.nav_me)
            tab == Tab.FOLDERS && openFolder != null ->
                allVideos.firstOrNull { it.folderKey == openFolder }?.folder ?: openFolder
            tab == Tab.FOLDERS -> getString(R.string.tab_folders)
            tab == Tab.ALL -> getString(R.string.tab_all)
            tab == Tab.AUDIO -> getString(R.string.nav_music)
            tab == Tab.WHATSAPP -> getString(R.string.tab_whatsapp)
            tab == Tab.CONTINUE -> getString(R.string.tab_continue)
            tab == Tab.RECENT -> getString(R.string.tab_recent)
            tab == Tab.FAVORITES -> getString(R.string.tab_favorites)
            else -> getString(R.string.tab_private)
        }
        updateBottomNav()
        findViewById<View>(R.id.btnFolderBack).visibility =
            if (tab == Tab.FOLDERS && openFolder != null) View.VISIBLE else View.GONE
        val topActions = listOf(R.id.btnAll, R.id.btnSearch, R.id.btnGrid, R.id.btnSort)
        topActions.forEach { findViewById<View>(it).visibility = if (meOpen) View.GONE else View.VISIBLE }
        countLabel.visibility = if (meOpen) View.GONE else View.VISIBLE
        findViewById<View>(R.id.limitedBanner).visibility =
            if (!meOpen && !hasFullPermission()) View.VISIBLE else View.GONE
        if (meOpen) { updateResumeFab(); updateSelectionBar(); return }
        btnGrid.visibility =
            if (tab == Tab.FOLDERS && openFolder == null && query.isEmpty()) View.GONE else View.VISIBLE
        val hidden = Prefs.hiddenFolders(this)
        val privateSet = Prefs.privateUris(this)
        // Private items never appear outside the Private tab.
        val publicVideos = allVideos.filter { it.uri.toString() !in privateSet }
        val publicAudio = (allAudio ?: emptyList()).filter { it.uri.toString() !in privateSet }

        when (tab) {
            Tab.ALL -> showVideos(
                sorted(publicVideos.filter { it.folderKey !in hidden && it.folder !in hidden && matchesQuery(it) }),
                R.string.empty_library
            )
            Tab.WHATSAPP -> showVideos(
                sorted(publicVideos.filter { it.isWhatsApp && it.folderKey !in hidden && it.folder !in hidden && matchesQuery(it) }),
                R.string.empty_library
            )
            Tab.CONTINUE -> {
                val resumes = Prefs.allResumes(this)
                val cont = publicVideos.filter {
                    resumes.containsKey(it.uri.toString()) && matchesQuery(it)
                }.sortedByDescending { resumes[it.uri.toString()]?.updated ?: 0 }
                showVideos(cont, R.string.empty_generic)
            }
            Tab.RECENT -> {
                val byUri = (publicVideos + publicAudio).associateBy { it.uri.toString() }
                val recent = Prefs.recentUris(this).mapNotNull { byUri[it] }
                    .filter { matchesQuery(it) }
                showVideos(recent, R.string.empty_recent)
            }
            Tab.FAVORITES -> {
                val favs = Prefs.favoriteUris(this)
                showVideos(
                    sorted((publicVideos + publicAudio).filter {
                        it.uri.toString() in favs && matchesQuery(it)
                    }),
                    R.string.empty_favorites
                )
            }
            Tab.AUDIO -> {
                if (!hasAudioPermission()) {
                    showVideos(emptyList(), R.string.audio_permission_needed)
                } else {
                    showVideos(
                        sorted(publicAudio.filter { matchesQuery(it) }),
                        R.string.empty_audio
                    )
                }
            }
            Tab.PRIVATE -> {
                if (!privateUnlocked) {
                    showVideos(emptyList(), R.string.empty_private)
                } else {
                    val items = (allVideos + (allAudio ?: emptyList())).filter {
                        it.uri.toString() in privateSet && matchesQuery(it)
                    }
                    showVideos(sorted(items), R.string.empty_private)
                }
            }
            Tab.FOLDERS -> {
                val base = publicVideos.filter { it.folderKey !in hidden && it.folder !in hidden && matchesQuery(it) }
                val folder = openFolder
                if (folder == null && query.isNotEmpty()) showVideos(sorted(base), R.string.empty_library)
                else if (folder == null) showFolders(base)
                else showVideos(sorted(base.filter { it.folderKey == folder }), R.string.empty_library)
            }
        }
        updateResumeFab()
        updateSelectionBar()
    }

    // Floating play button on Folders home: last played video, resumed.
    private fun updateResumeFab() {
        val fab = findViewById<ImageButton>(R.id.btnResumeFab)
        val onFoldersHome = !meOpen && tab == Tab.FOLDERS && openFolder == null &&
            query.isEmpty() && !selectionMode && libraryLoaded
        if (!onFoldersHome) {
            resumeFabItem = null
            fab.visibility = View.GONE
            return
        }
        val hidden = Prefs.hiddenFolders(this)
        val privateSet = Prefs.privateUris(this)
        val candidates = allVideos.filter {
            it.uri.toString() !in privateSet &&
                it.folderKey !in hidden && it.folder !in hidden
        }
        val byUri = candidates.associateBy { it.uri.toString() }
        // Newest resume entry that still exists on the phone wins;
        // otherwise fall back to the most recent video played.
        val resumeEntry = Prefs.allResumes(this).entries
            .filter { it.key in byUri }
            .maxByOrNull { it.value.updated }
        val item: VideoItem?
        val pos: Long
        if (resumeEntry != null) {
            item = byUri[resumeEntry.key]
            pos = resumeEntry.value.posMs
        } else {
            item = Prefs.recentUris(this).firstNotNullOfOrNull { byUri[it] }
            pos = item?.let { Prefs.resumeFor(this, it.uri.toString())?.posMs } ?: 0L
        }
        resumeFabItem = item
        resumeFabPosMs = pos
        if (item == null) {
            fab.visibility = View.GONE
        } else {
            fab.visibility = View.VISIBLE
            fab.contentDescription = getString(R.string.resume_last_video) + ": " + item.title
        }
    }

    private fun playLastVideo() {
        val item = resumeFabItem ?: return
        val hidden = Prefs.hiddenFolders(this)
        val privateSet = Prefs.privateUris(this)
        val folderItems = sorted(allVideos.filter {
            it.folderKey == item.folderKey &&
                it.uri.toString() !in privateSet &&
                it.folderKey !in hidden && it.folder !in hidden
        })
        val full = if (folderItems.contains(item)) folderItems else listOf(item)
        val fullIndex = full.indexOf(item).coerceAtLeast(0)
        val from = maxOf(0, fullIndex - 100)
        val queue = full.subList(from, minOf(full.size, from + 300))
        launchPlayer(
            item, queue, fullIndex - from,
            if (resumeFabPosMs > 0) resumeFabPosMs else null
        )
    }

    private fun gridColumns(): Int =
        if (resources.configuration.smallestScreenWidthDp >= 600 ||
            resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ) 3 else 2

    private fun showVideos(videos: List<VideoItem>, emptyRes: Int) {
        visibleItems = videos
        countLabel.text = if (tab == Tab.FOLDERS && openFolder != null) {
            getString(R.string.videos_count, videos.size)
        } else {
            getString(R.string.videos_count, videos.size)
        }
        emptyLabel.setText(emptyRes)
        emptyLabel.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
        list.layoutManager = if (gridMode) GridLayoutManager(this, gridColumns())
        else LinearLayoutManager(this)
        videoAdapter = VideoAdapter(
            videos, Prefs.allResumes(this), Prefs.favoriteUris(this)
        )
        list.adapter = videoAdapter
    }

    private data class FolderRow(val name: String, val items: List<VideoItem>, val newCount: Int, val key: String = name)

    private fun showFolders(videos: List<VideoItem>) {
        visibleItems = emptyList()
        val folders = videos.groupBy { it.folderKey }
            .map { (key, items) ->
                FolderRow(items.first().folder, items,
                    items.count { it.uri.toString() in newVideoUris }, key)
            }
            .let { rows ->
                when (sortMode) {
                    1 -> rows.sortedBy { it.name.lowercase() }
                    4 -> rows.sortedByDescending { it.name.lowercase() }
                    2 -> rows.sortedByDescending { r -> r.items.sumOf { it.sizeBytes } }
                    3 -> rows.sortedByDescending { r -> r.items.sumOf { it.durationMs } }
                    else -> rows.sortedWith(
                        compareByDescending<FolderRow> { it.items.size }
                            .thenBy { it.name.lowercase() })
                }
            }
        countLabel.text = getString(R.string.videos_count, videos.size) +
            if (!hasFullPermission()) " • " + getString(R.string.limited_access) else ""
        emptyLabel.setText(R.string.empty_library)
        emptyLabel.visibility = if (folders.isEmpty()) View.VISIBLE else View.GONE
        list.layoutManager = LinearLayoutManager(this)
        videoAdapter = null
        list.adapter = FolderAdapter(folders)
    }

    private fun updateGridButton() {
        btnGrid.setImageResource(if (gridMode) R.drawable.ic_list else R.drawable.ic_grid)
        btnGrid.contentDescription = getString(if (gridMode) R.string.view_list else R.string.view_grid)
    }

    private fun updateBottomNav() {
        val active = ContextCompat.getColor(this, R.color.hv_accent)
        val inactive = ContextCompat.getColor(this, R.color.hv_nav_inactive)
        val local = !meOpen && tab != Tab.AUDIO
        val music = !meOpen && tab == Tab.AUDIO
        findViewById<ImageView>(R.id.navLocalIcon).setColorFilter(if (local) active else inactive)
        findViewById<TextView>(R.id.navLocalLabel).setTextColor(if (local) active else inactive)
        findViewById<ImageView>(R.id.navMusicIcon).setColorFilter(if (music) active else inactive)
        findViewById<TextView>(R.id.navMusicLabel).setTextColor(if (music) active else inactive)
        findViewById<ImageView>(R.id.navMeIcon).setColorFilter(if (meOpen) active else inactive)
        findViewById<TextView>(R.id.navMeLabel).setTextColor(if (meOpen) active else inactive)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            selectionMode -> { exitSelection(); render() }
            searchBox.visibility == View.VISIBLE -> {
                searchBox.visibility = View.GONE; searchBox.setText(""); query = ""; render()
            }
            tab == Tab.FOLDERS && openFolder != null -> { openFolder = null; render() }
            meOpen || tab != Tab.FOLDERS -> backToAll()
            else -> super.onBackPressed()
        }
    }

    // ---------------- opening / queue ----------------

    private fun onVideoClicked(item: VideoItem, position: Int) {
        if (selectionMode) {
            toggleSelected(item)
            videoAdapter?.notifyItemChanged(position)
            updateSelectionBar()
            return
        }
        openVideo(item)
    }

    private fun openVideo(item: VideoItem) {
        if (item.isAudio) {
            // Music tap plays immediately in the audio player screen,
            // queue = visible music list. No resume prompt delay.
            val full = (if (visibleItems.contains(item)) visibleItems else listOf(item))
                .filter { it.isAudio }
            val fullIndex = full.indexOf(item).coerceAtLeast(0)
            val from = maxOf(0, fullIndex - 100)
            val queue = full.subList(from, minOf(full.size, from + 300))
            Prefs.recordRecent(this, item.uri.toString(), item.title)
            startActivity(
                Intent(this, AudioPlayerActivity::class.java)
                    .putExtra(AudioPlayerActivity.EXTRA_URIS, queue.map { it.uri.toString() }.toTypedArray())
                    .putExtra(AudioPlayerActivity.EXTRA_TITLES, queue.map { it.title }.toTypedArray())
                    .putExtra(AudioPlayerActivity.EXTRA_ARTISTS, queue.map { it.artist }.toTypedArray())
                    .putExtra(AudioPlayerActivity.EXTRA_ALBUMS, queue.map { it.album }.toTypedArray())
                    .putExtra(AudioPlayerActivity.EXTRA_INDEX, fullIndex - from)
            )
            return
        }
        // Cap queue: intent extras with thousands of URIs can crash
        // (TransactionTooLarge) on large libraries.
        val full = if (visibleItems.contains(item)) visibleItems else listOf(item)
        val fullIndex = full.indexOf(item).coerceAtLeast(0)
        val from = maxOf(0, fullIndex - 100)
        val queue = full.subList(from, minOf(full.size, from + 300))
        val index = fullIndex - from
        val resume = Prefs.resumeFor(this, item.uri.toString())
        if (resumePrompt && resume != null && resume.posMs > 0) {
            AlertDialog.Builder(this)
                .setTitle(R.string.resume_title)
                .setMessage(
                    getString(R.string.resume_message, item.title, formatDuration(resume.posMs))
                )
                .setPositiveButton(R.string.resume_yes) { _, _ ->
                    launchPlayer(item, queue, index, resume.posMs)
                }
                .setNegativeButton(R.string.start_over) { _, _ ->
                    Prefs.clearResume(this, item.uri.toString())
                    launchPlayer(item, queue, index, 0L)
                }
                .setNeutralButton(android.R.string.cancel, null)
                .show()
        } else {
            launchPlayer(item, queue, index, null)
        }
    }

    private fun launchPlayer(
        item: VideoItem, queue: List<VideoItem>, index: Int, startPosMs: Long?
    ) {
        Prefs.recordRecent(this, item.uri.toString(), item.title)
        val intent = Intent(this, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URI, item.uri.toString())
            .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
            .putExtra("extra_queue_uris", queue.map { it.uri.toString() }.toTypedArray())
            .putExtra("extra_queue_titles", queue.map { it.title }.toTypedArray())
            .putExtra("extra_queue_index", index)
        if (startPosMs != null) intent.putExtra("extra_start_pos_ms", startPosMs)
        startActivity(intent)
    }

    private fun showUrlDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.play_url_hint)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.play_url)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("http")) {
                    startActivity(
                        Intent(this, PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_URI, url)
                            .putExtra(PlayerActivity.EXTRA_TITLE, url)
                            .putExtra("extra_queue_uris", arrayOf(url))
                            .putExtra("extra_queue_titles", arrayOf(url))
                            .putExtra("extra_queue_index", 0)
                    )
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---------------- long-press menu / actions ----------------

    private fun showVideoMenu(item: VideoItem) {
        val uri = item.uri.toString()
        val labels = arrayOf(
            getString(
                if (Prefs.isFavorite(this, uri)) R.string.action_unfavorite
                else R.string.action_favorite
            ),
            getString(
                if (Prefs.isPrivate(this, uri)) R.string.action_remove_private
                else R.string.action_make_private
            ),
            getString(R.string.action_share),
            getString(R.string.action_rename),
            getString(R.string.action_delete),
            getString(R.string.action_info),
            getString(R.string.action_select)
        )
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        val now = Prefs.toggleFavorite(this, uri)
                        toast(getString(if (now) R.string.added_favorites else R.string.removed_favorite))
                        render()
                    }
                    1 -> togglePrivate(item)
                    2 -> shareItems(listOf(item))
                    3 -> showRename(item)
                    4 -> confirmDelete(listOf(item))
                    5 -> showInfo(item)
                    6 -> {
                        selectionMode = true
                        selectedUris.clear()
                        selectedUris.add(uri)
                        render()
                    }
                }
            }
            .show()
    }

    private fun togglePrivate(item: VideoItem) {
        val uri = item.uri.toString()
        fun doToggle() {
            val now = Prefs.togglePrivate(this, uri)
            toast(getString(if (now) R.string.made_private else R.string.removed_private))
            render()
        }
        if (!Prefs.isPrivate(this, uri) && !Prefs.hasPrivatePin(this)) {
            showSetPin(onDone = { privateUnlocked = true; doToggle() }, onCancel = {})
        } else {
            doToggle()
        }
    }

    private fun shareItems(items: List<VideoItem>) {
        if (items.isEmpty()) return
        val intent = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = if (items[0].isAudio) "audio/*" else "video/*"
                putExtra(Intent.EXTRA_STREAM, items[0].uri)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (items.all { it.isAudio }) "audio/*" else "video/*"
                putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM, ArrayList(items.map { it.uri })
                )
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
    }

    private fun showRename(item: VideoItem) {
        val input = EditText(this).apply {
            setText(item.title)
            setSelection(item.title.substringBeforeLast('.', item.title).length)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.rename_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                var newName = input.text.toString().trim()
                if (newName.isEmpty() || newName == item.title) return@setPositiveButton
                // Keep the original extension if the user removed it.
                val ext = item.title.substringAfterLast('.', "")
                if (ext.isNotEmpty() && !newName.contains('.')) newName = "$newName.$ext"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                }
                val ok = try {
                    contentResolver.update(item.uri, values, null, null) > 0
                } catch (e: Exception) {
                    false // Android may refuse renaming other apps' media
                }
                toast(getString(if (ok) R.string.renamed else R.string.rename_failed))
                if (ok) loadLibrary(refreshAudio = true)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(items: List<VideoItem>) {
        if (items.isEmpty()) return
        val msg = if (items.size == 1) {
            getString(R.string.delete_confirm, items[0].title)
        } else {
            getString(R.string.delete_confirm_many, items.size)
        }
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton(R.string.action_delete) { _, _ -> performDelete(items) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun performDelete(items: List<VideoItem>) {
        val uris = items.map { it.uri }
        when {
            Build.VERSION.SDK_INT >= 30 -> {
                try {
                    val pending = MediaStore.createDeleteRequest(contentResolver, uris)
                    deleteLauncher.launch(
                        IntentSenderRequest.Builder(pending.intentSender).build()
                    )
                } catch (e: Exception) {
                    toast(getString(R.string.delete_failed))
                }
            }
            Build.VERSION.SDK_INT == 29 -> {
                var deletedAny = false
                for (uri in uris) {
                    try {
                        if (contentResolver.delete(uri, null, null) > 0) deletedAny = true
                    } catch (e: RecoverableSecurityException) {
                        try {
                            deleteLauncher.launch(
                                IntentSenderRequest.Builder(
                                    e.userAction.actionIntent.intentSender
                                ).build()
                            )
                            return
                        } catch (ignored: Exception) {
                        }
                    } catch (e: Exception) {
                    }
                }
                afterDirectDelete(deletedAny)
            }
            else -> {
                var deletedAny = false
                for (uri in uris) {
                    try {
                        if (contentResolver.delete(uri, null, null) > 0) deletedAny = true
                    } catch (e: Exception) {
                    }
                }
                afterDirectDelete(deletedAny)
            }
        }
    }

    private fun afterDirectDelete(deletedAny: Boolean) {
        toast(getString(if (deletedAny) R.string.deleted else R.string.delete_failed))
        if (deletedAny) {
            exitSelection()
            loadLibrary(refreshAudio = true)
        }
    }

    private fun showInfo(item: VideoItem) {
        val resolution = if (item.width > 0 && item.height > 0) {
            "${item.width} × ${item.height}"
        } else {
            getString(R.string.info_unknown)
        }
        val date = if (item.dateAddedSec > 0) {
            SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
                .format(Date(item.dateAddedSec * 1000))
        } else {
            getString(R.string.info_unknown)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.info_title)
            .setMessage(
                getString(
                    R.string.info_body, item.title, item.folder,
                    item.path.ifEmpty { getString(R.string.info_unknown) },
                    formatDuration(item.durationMs), formatSize(item.sizeBytes),
                    resolution, date
                )
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ---------------- multi-select ----------------

    private fun toggleSelected(item: VideoItem) {
        val uri = item.uri.toString()
        if (!selectedUris.remove(uri)) selectedUris.add(uri)
    }

    private fun exitSelection() {
        selectionMode = false
        selectedUris.clear()
        if (::selectionBar.isInitialized) updateSelectionBar()
    }

    private fun updateSelectionBar() {
        selectionBar.visibility = if (selectionMode) View.VISIBLE else View.GONE
        selectionCount.text = getString(R.string.selected_count, selectedUris.size)
    }

    private fun selectedItems(): List<VideoItem> =
        visibleItems.filter { it.uri.toString() in selectedUris }

    private fun selectionFavorite() {
        val items = selectedItems()
        items.forEach {
            if (!Prefs.isFavorite(this, it.uri.toString())) {
                Prefs.toggleFavorite(this, it.uri.toString())
            }
        }
        toast(getString(R.string.added_favorites))
        exitSelection()
        render()
    }

    private fun selectionShare() {
        shareItems(selectedItems())
    }

    private fun selectionDelete() {
        confirmDelete(selectedItems())
    }

    // ---------------- private PIN ----------------

    private fun pinInput(hintRes: Int): EditText = EditText(this).apply {
        hint = getString(hintRes)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        maxLines = 1
    }

    private fun pinContainer(vararg views: View): LinearLayout {
        val pad = (20 * resources.displayMetrics.density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            views.forEach { addView(it) }
        }
    }

    private fun showSetPin(onDone: () -> Unit, onCancel: () -> Unit) {
        val first = pinInput(R.string.pin_hint)
        val second = pinInput(R.string.pin_confirm_hint)
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_set_title)
            .setView(pinContainer(first, second))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pin = first.text.toString()
                when {
                    pin.length < 4 -> { toast(getString(R.string.pin_too_short)); onCancel() }
                    pin != second.text.toString() -> {
                        toast(getString(R.string.pin_mismatch)); onCancel()
                    }
                    else -> {
                        Prefs.setPrivatePin(this, pin)
                        toast(getString(R.string.pin_saved))
                        onDone()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun showEnterPin(onOk: () -> Unit, onCancel: () -> Unit) {
        val input = pinInput(R.string.pin_hint)
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_enter_title)
            .setView(pinContainer(input))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (Prefs.checkPrivatePin(this, input.text.toString())) onOk()
                else { toast(getString(R.string.pin_wrong)); onCancel() }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    // ---------------- sort / settings ----------------

    private fun showSort() {
        val labels = arrayOf(
            getString(R.string.sort_date), getString(R.string.sort_name),
            getString(R.string.sort_size), getString(R.string.sort_duration),
            getString(R.string.sort_name_desc)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.sort)
            .setSingleChoiceItems(labels, sortMode) { dialog, which ->
                sortMode = which
                dialog.dismiss()
                render()
            }
            .show()
    }

    private fun pickChoice(
        titleRes: Int, labels: Array<String>, current: Int, save: (Int) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setSingleChoiceItems(labels, current.coerceIn(0, labels.size - 1)) { d, w ->
                save(w)
                d.dismiss()
            }
            .show()
    }

    private fun pickToggle(titleRes: Int, current: Boolean, save: (Boolean) -> Unit) {
        pickChoice(
            titleRes,
            arrayOf(getString(R.string.on), getString(R.string.off)),
            if (current) 0 else 1
        ) { save(it == 0) }
    }

    private fun showSettings() {
        val entries: List<Pair<String, () -> Unit>> = listOf(
            getString(R.string.pref_audio_lang) to { pickLanguage(true) },
            getString(R.string.pref_subtitle_lang) to { pickLanguage(false) },
            getString(R.string.set_app_language) to { pickAppLanguage() },
            getString(R.string.set_theme) to {
                pickChoice(
                    R.string.set_theme,
                    arrayOf(
                        getString(R.string.theme_dark), getString(R.string.theme_light),
                        getString(R.string.theme_system)
                    ),
                    themeMode
                ) { themeMode = it; applyThemeMode() }
            },
            getString(R.string.set_decoder) to {
                val modes = intArrayOf(Prefs.DECODER_HW, Prefs.DECODER_HW_PLUS, Prefs.DECODER_SW)
                pickChoice(
                    R.string.decoder_select,
                    arrayOf(
                        getString(R.string.decoder_hw),
                        getString(R.string.decoder_hw_plus),
                        getString(R.string.decoder_sw)
                    ),
                    modes.indexOf(decoderMode).coerceAtLeast(0)
                ) { decoderMode = modes[it]; toast(getString(R.string.decoder_note)) }
            },
            getString(R.string.set_audio_output) to {
                pickChoice(
                    R.string.set_audio_output,
                    arrayOf(
                        getString(R.string.audio_stereo), getString(R.string.audio_mono),
                        getString(R.string.audio_left), getString(R.string.audio_right)
                    ),
                    audioChannelMode
                ) { audioChannelMode = it }
            },
            getString(R.string.set_minimize_on_back) to {
                pickToggle(R.string.set_minimize_on_back, minimizeOnBack) {
                    minimizeOnBack = it
                }
            },
            getString(R.string.set_gesture_volume) to {
                pickToggle(R.string.set_gesture_volume, gestureVolume) { gestureVolume = it }
            },
            getString(R.string.set_gesture_brightness) to {
                pickToggle(R.string.set_gesture_brightness, gestureBrightness) {
                    gestureBrightness = it
                }
            },
            getString(R.string.set_gesture_seek) to {
                pickToggle(R.string.set_gesture_seek, gestureSeek) { gestureSeek = it }
            },
            getString(R.string.set_double_tap) to {
                val options = intArrayOf(5, 10, 15, 30)
                pickChoice(
                    R.string.set_double_tap,
                    options.map { getString(R.string.seconds_value, it) }.toTypedArray(),
                    options.indexOf(doubleTapSec).coerceAtLeast(0)
                ) { doubleTapSec = options[it] }
            },
            getString(R.string.set_subtitle_size) to {
                val sizes = floatArrayOf(0.04f, 0.055f, 0.07f, 0.09f)
                val current = sizes.indices.minByOrNull {
                    kotlin.math.abs(sizes[it] - subtitleSize)
                } ?: 1
                pickChoice(
                    R.string.set_subtitle_size,
                    arrayOf(
                        getString(R.string.size_s), getString(R.string.size_m),
                        getString(R.string.size_l), getString(R.string.size_xl)
                    ),
                    current
                ) { subtitleSize = sizes[it] }
            },
            getString(R.string.set_subtitle_color) to {
                val colors = intArrayOf(Color.WHITE, Color.YELLOW, Color.CYAN)
                pickChoice(
                    R.string.set_subtitle_color,
                    arrayOf(
                        getString(R.string.color_white), getString(R.string.color_yellow),
                        getString(R.string.color_cyan)
                    ),
                    colors.indexOf(subtitleColor).coerceAtLeast(0)
                ) { subtitleColor = colors[it] }
            },
            getString(R.string.set_subtitle_bg) to {
                val bgs = intArrayOf(0, 0x66000000, 0xFF000000.toInt())
                pickChoice(
                    R.string.set_subtitle_bg,
                    arrayOf(
                        getString(R.string.bg_none), getString(R.string.bg_semi),
                        getString(R.string.bg_solid)
                    ),
                    bgs.indexOf(subtitleBg).coerceAtLeast(0)
                ) { subtitleBg = bgs[it] }
            },
            getString(R.string.set_resume_prompt) to {
                pickToggle(R.string.set_resume_prompt, resumePrompt) { resumePrompt = it }
            },
            getString(R.string.set_autoplay_next) to {
                pickToggle(R.string.set_autoplay_next, autoPlayNext) { autoPlayNext = it }
            },
            getString(R.string.set_unhide_folders) to { showUnhideFolders() },
            getString(R.string.set_private_pin) to { showPrivatePinSettings() },
            getString(R.string.set_auto_check_updates) to {
                pickToggle(R.string.set_auto_check_updates, autoCheckUpdates) {
                    autoCheckUpdates = it
                }
            },
            getString(R.string.check_updates) to { checkForUpdates(manual = true) },
            getString(R.string.about_version) to {
                AlertDialog.Builder(this)
                    .setTitle(R.string.app_name)
                    .setMessage(getString(R.string.about) + "\n\n" + getString(R.string.about_version))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                entries[which].second()
            }
            .show()
    }

    private fun pickLanguage(audio: Boolean) {
        val langs = arrayOf(
            null to getString(R.string.lang_auto),
            "ur" to getString(R.string.lang_urdu),
            "hi" to getString(R.string.lang_hindi),
            "en" to getString(R.string.lang_english)
        )
        val current = if (audio) preferredAudioLang else preferredSubtitleLang
        pickChoice(
            if (audio) R.string.pref_audio_lang else R.string.pref_subtitle_lang,
            langs.map { it.second }.toTypedArray(),
            langs.indexOfFirst { it.first == current }.coerceAtLeast(0)
        ) {
            if (audio) preferredAudioLang = langs[it].first
            else preferredSubtitleLang = langs[it].first
        }
    }

    private fun pickAppLanguage() {
        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        val current = when {
            tags.startsWith("ur") -> 2
            tags.startsWith("en") -> 1
            else -> 0
        }
        pickChoice(
            R.string.set_app_language,
            arrayOf(
                getString(R.string.lang_system), getString(R.string.lang_english),
                getString(R.string.lang_urdu)
            ),
            current
        ) {
            val locales = when (it) {
                1 -> LocaleListCompat.forLanguageTags("en")
                2 -> LocaleListCompat.forLanguageTags("ur")
                else -> LocaleListCompat.getEmptyLocaleList()
            }
            AppCompatDelegate.setApplicationLocales(locales) // recreates activity
        }
    }

    private fun showUnhideFolders() {
        val hidden = Prefs.hiddenFolders(this).sorted()
        if (hidden.isEmpty()) {
            toast(getString(R.string.no_hidden_folders))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.set_unhide_folders)
            .setItems(hidden.toTypedArray()) { _, which ->
                Prefs.unhideFolder(this, hidden[which])
                toast(getString(R.string.folder_unhidden))
                render()
            }
            .show()
    }

    private fun showPrivatePinSettings() {
        if (!Prefs.hasPrivatePin(this)) {
            showSetPin(onDone = { privateUnlocked = true }, onCancel = {})
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.set_private_pin)
            .setItems(
                arrayOf(getString(R.string.pin_change), getString(R.string.pin_remove))
            ) { _, which ->
                showEnterPin(
                    onOk = {
                        if (which == 0) {
                            showSetPin(onDone = { privateUnlocked = true }, onCancel = {})
                        } else {
                            Prefs.setPrivatePin(this, null)
                            privateUnlocked = false
                            toast(getString(R.string.pin_removed))
                            if (tab == Tab.PRIVATE) backToAll() else render()
                        }
                    },
                    onCancel = {}
                )
            }
            .show()
    }

    // ---------------- adapters ----------------

    private inner class VideoAdapter(
        private val items: List<VideoItem>,
        private val resumes: Map<String, Prefs.Resume> = emptyMap(),
        private val favorites: Set<String> = emptySet()
    ) : RecyclerView.Adapter<VideoAdapter.Holder>() {

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
            val duration: TextView = v.findViewById(R.id.durationLabel)
            val check: TextView = v.findViewById(R.id.checkLabel)
            val resumeBar: ProgressBar = v.findViewById(R.id.resumeBar)
            val overflow: ImageButton? = v.findViewById(R.id.btnOverflow)
        }

        override fun getItemViewType(position: Int): Int = if (gridMode) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(
                LayoutInflater.from(parent.context).inflate(
                    if (viewType == 1) R.layout.item_video_grid
                    else R.layout.item_video,
                    parent, false
                )
            )

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val uri = item.uri.toString()
            holder.title.text = item.title
            holder.duration.text = formatDuration(item.durationMs)
            val fav = if (uri in favorites) "★ " else ""
            val date = if (item.dateAddedSec > 0) {
                SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
                    .format(Date(item.dateAddedSec * 1000))
            } else {
                item.folder
            }
            holder.meta.text = "$fav${formatSize(item.sizeBytes)} • $date"
            val resume = resumes[uri]
            if (resume != null && resume.durMs > 0) {
                holder.resumeBar.visibility = View.VISIBLE
                holder.resumeBar.progress =
                    (resume.posMs * 100 / resume.durMs).toInt().coerceIn(0, 100)
            } else {
                holder.resumeBar.visibility = View.GONE
            }
            val selected = selectionMode && uri in selectedUris
            holder.check.visibility = if (selected) View.VISIBLE else View.GONE
            holder.itemView.alpha = if (selectionMode && !selected) 0.55f else 1f

            holder.thumb.setImageBitmap(null)
            holder.thumb.tag = uri
            if (item.isAudio) {
                holder.thumb.setImageResource(android.R.drawable.ic_media_play)
            } else {
                ThumbLoader.load(this@MainActivity, item) { bmp ->
                    if (holder.thumb.tag == uri && bmp != null) {
                        holder.thumb.setImageBitmap(bmp)
                    }
                }
            }
            holder.itemView.setOnClickListener { onVideoClicked(item, holder.bindingAdapterPosition) }
            holder.overflow?.setOnClickListener {
                if (selectionMode) onVideoClicked(item, holder.bindingAdapterPosition)
                else showVideoMenu(item)
            }
            holder.itemView.setOnLongClickListener {
                if (selectionMode) onVideoClicked(item, holder.bindingAdapterPosition)
                else showVideoMenu(item)
                true
            }
        }
    }

    private inner class FolderAdapter(
        private val items: List<FolderRow>
    ) : RecyclerView.Adapter<FolderAdapter.Holder>() {

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.folderThumb)
            val name: TextView = v.findViewById(R.id.folderName)
            val count: TextView = v.findViewById(R.id.folderCount)
            val badge: TextView = v.findViewById(R.id.folderBadge)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_folder, parent, false)
            )

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = items[position]
            holder.name.text = row.name
            holder.count.text = getString(R.string.videos_count, row.items.size)
            holder.thumb.setImageResource(R.drawable.ic_folder)
            holder.badge.visibility = if (row.newCount > 0) View.VISIBLE else View.GONE
            holder.badge.text = if (row.newCount > 99) "99+" else row.newCount.toString()
            holder.itemView.setOnClickListener {
                openFolder = row.key
                render()
            }
            holder.itemView.setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(getString(R.string.hide_folder_confirm, row.name))
                    .setPositiveButton(R.string.action_hide_folder) { _, _ ->
                        Prefs.hideFolder(this@MainActivity, row.key)
                        toast(getString(R.string.folder_hidden))
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }
    }
}

/** Small thumbnail cache — low-RAM friendly (bounded, 2 threads). */
object ThumbLoader {
    // ~8MB bitmap cache (low-RAM friendly), not 64 full bitmaps.
    private val cache = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(2)
    private val inFlight = mutableSetOf<String>()

    fun load(ctx: android.content.Context, item: VideoItem, cb: (Bitmap?) -> Unit) {
        val key = item.uri.toString()
        cache.get(key)?.let { cb(it); return }
        synchronized(inFlight) { if (!inFlight.add(key)) return }
        pool.execute {
            val bmp: Bitmap? = try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(item.uri, Size(320, 180), null)
                } else if (item.isAudio) {
                    null
                } else {
                    @Suppress("DEPRECATION")
                    android.provider.MediaStore.Video.Thumbnails.getThumbnail(
                        ctx.contentResolver, item.id,
                        android.provider.MediaStore.Video.Thumbnails.MINI_KIND, null
                    )
                }
            } catch (e: Exception) {
                null
            }
            if (bmp != null) cache.put(key, bmp)
            synchronized(inFlight) { inFlight.remove(key) }
            android.os.Handler(android.os.Looper.getMainLooper()).post { cb(bmp) }
        }
    }
}

package com.hvplayer.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hvplayer.app.Prefs.preferredAudioLang
import com.hvplayer.app.Prefs.preferredSubtitleLang
import com.hvplayer.app.Prefs.sortMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Tab { ALL, FOLDERS, WHATSAPP, CONTINUE }

    private var allVideos: List<VideoItem> = emptyList()
    private var tab = Tab.ALL
    private var query = ""
    private var openFolder: String? = null

    private lateinit var list: RecyclerView
    private lateinit var permissionBox: View
    private lateinit var emptyLabel: TextView
    private lateinit var countLabel: TextView

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) loadLibrary() else showPermission()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        list = findViewById(R.id.videoList)
        permissionBox = findViewById(R.id.permissionBox)
        emptyLabel = findViewById(R.id.emptyLabel)
        countLabel = findViewById(R.id.countLabel)
        list.layoutManager = LinearLayoutManager(this)

        findViewById<View>(R.id.btnPermission).setOnClickListener { requestPermission() }
        findViewById<View>(R.id.btnUrl).setOnClickListener { showUrlDialog() }
        findViewById<View>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<View>(R.id.btnSort).setOnClickListener { showSort() }

        val chips = mapOf(
            R.id.chipAll to Tab.ALL,
            R.id.chipFolders to Tab.FOLDERS,
            R.id.chipWhatsApp to Tab.WHATSAPP,
            R.id.chipContinue to Tab.CONTINUE
        )
        chips.forEach { (id, t) ->
            findViewById<View>(id).setOnClickListener {
                tab = t
                openFolder = null
                render()
            }
        }

        findViewById<EditText>(R.id.searchBox).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim()?.lowercase() ?: ""
                render()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        if (hasPermission()) loadLibrary() else showPermission()
    }

    override fun onResume() {
        super.onResume()
        if (hasPermission() && allVideos.isNotEmpty()) render() // refresh resume bars
    }

    private fun mediaPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, mediaPermission()) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermission() = permissionLauncher.launch(mediaPermission())

    private fun showPermission() {
        permissionBox.visibility = View.VISIBLE
        list.visibility = View.GONE
        emptyLabel.visibility = View.GONE
    }

    private fun loadLibrary() {
        permissionBox.visibility = View.GONE
        list.visibility = View.VISIBLE
        lifecycleScope.launch {
            allVideos = withContext(Dispatchers.IO) { MediaRepo.loadVideos(this@MainActivity) }
            render()
        }
    }

    private fun sorted(videos: List<VideoItem>): List<VideoItem> = when (sortMode) {
        1 -> videos.sortedBy { it.title.lowercase() }
        2 -> videos.sortedByDescending { it.sizeBytes }
        3 -> videos.sortedByDescending { it.durationMs }
        else -> videos.sortedByDescending { it.dateAddedSec }
    }

    private fun render() {
        if (!hasPermission()) return
        var videos = allVideos
        if (query.isNotEmpty()) {
            videos = videos.filter { it.title.lowercase().contains(query) }
        }
        when (tab) {
            Tab.ALL -> showVideos(sorted(videos))
            Tab.WHATSAPP -> showVideos(sorted(videos.filter { it.isWhatsApp }))
            Tab.CONTINUE -> {
                val resumes = Prefs.allResumes(this)
                val cont = videos.filter { resumes.containsKey(it.uri.toString()) }
                    .sortedByDescending { resumes[it.uri.toString()]?.updated ?: 0 }
                showVideos(cont)
            }
            Tab.FOLDERS -> {
                val folder = openFolder
                if (folder == null) showFolders(videos)
                else showVideos(sorted(videos.filter { it.folder == folder }))
            }
        }
    }

    private fun showVideos(videos: List<VideoItem>) {
        countLabel.text = getString(R.string.videos_count, videos.size)
        emptyLabel.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = VideoAdapter(videos) { item ->
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_URI, item.uri.toString())
                    .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
            )
        }
    }

    private fun showFolders(videos: List<VideoItem>) {
        val folders = videos.groupBy { it.folder }
            .map { (name, items) -> name to items.size }
            .sortedByDescending { it.second }
        countLabel.text = getString(R.string.videos_count, videos.size)
        emptyLabel.visibility = if (folders.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = FolderAdapter(folders) { name ->
            openFolder = name
            render()
        }
    }

    override fun onBackPressed() {
        if (tab == Tab.FOLDERS && openFolder != null) {
            openFolder = null
            render()
        } else {
            super.onBackPressed()
        }
    }

    private fun showUrlDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.play_url_hint)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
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
                    )
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSort() {
        val labels = arrayOf(
            getString(R.string.sort_date), getString(R.string.sort_name),
            getString(R.string.sort_size), getString(R.string.sort_duration)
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

    private fun showSettings() {
        val langs = arrayOf(
            null to getString(R.string.lang_auto),
            "ur" to getString(R.string.lang_urdu),
            "hi" to getString(R.string.lang_hindi),
            "en" to getString(R.string.lang_english)
        )
        fun pick(titleRes: Int, current: String?, save: (String?) -> Unit) {
            val idx = langs.indexOfFirst { it.first == current }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setSingleChoiceItems(langs.map { it.second }.toTypedArray(), idx) { d, w ->
                    save(langs[w].first)
                    d.dismiss()
                }
                .show()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setItems(
                arrayOf(
                    getString(R.string.pref_audio_lang),
                    getString(R.string.pref_subtitle_lang),
                    getString(R.string.about)
                )
            ) { _, which ->
                when (which) {
                    0 -> pick(R.string.pref_audio_lang, preferredAudioLang) {
                        preferredAudioLang = it
                    }
                    1 -> pick(R.string.pref_subtitle_lang, preferredSubtitleLang) {
                        preferredSubtitleLang = it
                    }
                    2 -> AlertDialog.Builder(this)
                        .setMessage(R.string.about)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
            .show()
    }

    // ---------------- adapters ----------------

    private inner class VideoAdapter(
        private val items: List<VideoItem>,
        private val onClick: (VideoItem) -> Unit
    ) : RecyclerView.Adapter<VideoAdapter.Holder>() {

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val title: TextView = v.findViewById(R.id.title)
            val meta: TextView = v.findViewById(R.id.meta)
            val duration: TextView = v.findViewById(R.id.durationLabel)
            val resumeBar: ProgressBar = v.findViewById(R.id.resumeBar)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_video, parent, false)
            )

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.duration.text = formatDuration(item.durationMs)
            holder.meta.text = "${item.folder} • ${formatSize(item.sizeBytes)}"
            val resume = Prefs.resumeFor(this@MainActivity, item.uri.toString())
            if (resume != null && resume.durMs > 0) {
                holder.resumeBar.visibility = View.VISIBLE
                holder.resumeBar.progress =
                    (resume.posMs * 100 / resume.durMs).toInt().coerceIn(0, 100)
            } else {
                holder.resumeBar.visibility = View.GONE
            }
            holder.thumb.setImageBitmap(null)
            holder.thumb.tag = item.id
            ThumbLoader.load(this@MainActivity, item) { bmp ->
                if (holder.thumb.tag == item.id && bmp != null) {
                    holder.thumb.setImageBitmap(bmp)
                }
            }
            holder.itemView.setOnClickListener { onClick(item) }
        }
    }

    private inner class FolderAdapter(
        private val items: List<Pair<String, Int>>,
        private val onClick: (String) -> Unit
    ) : RecyclerView.Adapter<FolderAdapter.Holder>() {

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.folderName)
            val count: TextView = v.findViewById(R.id.folderCount)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_folder, parent, false)
            )

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val (name, count) = items[position]
            holder.name.text = name
            holder.count.text = getString(R.string.videos_count, count)
            holder.itemView.setOnClickListener { onClick(name) }
        }
    }
}

/** Small thumbnail cache — low-RAM friendly (bounded, 2 threads). */
object ThumbLoader {
    private val cache = LruCache<Long, Bitmap>(64)
    private val pool = Executors.newFixedThreadPool(2)

    fun load(ctx: android.content.Context, item: VideoItem, cb: (Bitmap?) -> Unit) {
        cache.get(item.id)?.let { cb(it); return }
        pool.execute {
            val bmp: Bitmap? = try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(item.uri, Size(320, 180), null)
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
            if (bmp != null) cache.put(item.id, bmp)
            android.os.Handler(android.os.Looper.getMainLooper()).post { cb(bmp) }
        }
    }
}

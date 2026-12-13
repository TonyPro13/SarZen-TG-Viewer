package com.tgtv.videotv.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.tgtv.videotv.R
import com.tgtv.videotv.model.VideoItem
import com.tgtv.videotv.model.Watchlist
import com.tgtv.videotv.store.VideoLibrary
import com.tgtv.videotv.svc.DownloadService
import com.tgtv.videotv.td.Credentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class DetailsActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Language.wrap(newBase))
    private lateinit var video: VideoItem
    private var resumeMs = 0L
    private val playButton: Button by lazy { findViewById(R.id.btnPlay) }
    private val replayButton: Button by lazy { findViewById(R.id.btnReplay) }
    private val bookmark: ImageButton by lazy { findViewById(R.id.btnWatchlist) }
    private val query = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val item = intent.getSerializableExtra(EXTRA_VIDEO) as? VideoItem
        if (item == null) { finish(); return }
        video = item
        setContentView(R.layout.activity_details)
        val art = findViewById<ImageView>(R.id.backdrop)
        val close = findViewById<ImageButton>(R.id.btnRemove)
        val download = findViewById<ImageButton>(R.id.btnDownload)
        findViewById<TextView>(R.id.txtTitle).text = video.prettyDate().ifBlank { Language.t("Date unavailable", "Дата неизвестна") }
        val quality = findViewById<TextView>(R.id.txtQuality)
        quality.text = VideoLibrary.qualityLabel(video)
        quality.visibility = if (quality.text.isBlank()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.txtFile).text = Language.t("Source: ", "Источник: ") + video.chatTitle
        val meta = findViewById<TextView>(R.id.txtMeta)
        meta.text = if (Credentials.previewDetails(this)) video.previewDetails() else ""
        meta.visibility = if (meta.text.isBlank()) View.GONE else View.VISIBLE
        for (button in listOf(playButton, replayButton, bookmark, download, close)) {
            button.defaultFocusHighlightEnabled = false
            button.backgroundTintList = null
            button.foreground = null
            button.stateListAnimator = null
            button.setBackgroundResource(if (button is ImageButton) R.drawable.bg_tonypro_circle else R.drawable.bg_tonypro_pill)
        }
        playButton.setOnClickListener { play(resumeMs) }
        replayButton.setOnClickListener { play(0L) }
        bookmark.setOnClickListener {
            Watchlist.toggle(this, video)
            paintBookmark()
            MainBrowseFragment.forceRebuild = true
        }
        download.setOnClickListener { DownloadService.start(this, video) }
        close.contentDescription = Language.t("Close", "Закрыть")
        close.setOnClickListener { finish() }
        paintBookmark()
        playButton.requestFocus()
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = withTimeoutOrNull(10_000L) { VideoCardPresenter.loadThumb(video, 480, 270) }
            withContext(Dispatchers.Main) { if (bitmap != null) art.setImageBitmap(bitmap) }
        }
    }

    private fun play(position: Long) = startActivity(PlayerActivity.intent(this, video, position))
    private fun paintBookmark() {
        val added = Watchlist.contains(this, video)
        bookmark.setImageResource(if (added) R.drawable.ic_check else R.drawable.ic_bookmark)
        bookmark.contentDescription = if (added) Language.t("In watchlist", "В избранном") else Language.t("Add to watchlist", "В избранное")
    }

    override fun onResume() {
        super.onResume()
        if (!::video.isInitialized) return
        renderResume()
        query.postDelayed({ renderResume() }, 800)
    }

    override fun onPause() {
        query.removeCallbacksAndMessages(null)
        super.onPause()
    }

    private fun renderResume() {
        lifecycleScope.launch(Dispatchers.IO) {
            val progress = VideoLibrary.progressOf(this@DetailsActivity, video.chatId, video.messageId)
            val pos = progress?.first ?: 0L
            val dur = progress?.second?.takeIf { it > 0 } ?: video.durationSeconds * 1000L
            val resume = if (pos > 20_000L && (dur <= 0L || pos < dur * 97 / 100)) pos else 0L
            withContext(Dispatchers.Main) {
                resumeMs = resume
                playButton.text = if (resume > 0) Language.t("▶ Resume", "▶ Продолжить") else Language.t("▶ Play", "▶ Смотреть")
                replayButton.text = Language.t("↺ Restart", "↺ Сначала")
                replayButton.visibility = if (resume > 0) View.VISIBLE else View.GONE
                if (currentFocus == null) playButton.requestFocus()
            }
        }
    }

    companion object {
        private const val EXTRA_VIDEO = "video"
        fun intent(context: Context, video: VideoItem, siblings: List<VideoItem>): Intent =
            Intent(context, DetailsActivity::class.java).putExtra(EXTRA_VIDEO, video)
    }
}

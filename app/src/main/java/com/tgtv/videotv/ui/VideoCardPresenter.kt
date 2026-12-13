package com.tgtv.videotv.ui

import android.graphics.BitmapFactory
import android.widget.ImageView
import androidx.core.graphics.drawable.toDrawable
import android.view.View
import android.view.ViewGroup
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import com.tgtv.videotv.model.VideoItem
import com.tgtv.videotv.td.TdLib
import com.tgtv.videotv.td.TmdbClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

/** Renders one video poster card; thumbnail is downloaded lazily through TDLib. */
class VideoCardPresenter : Presenter() {

    companion object {
        // Portrait 2:3 poster card (Netflix style) - most files have no wide
        // thumbnail but TMDB posters are nearly always available
        private const val CARD_WIDTH = 240
        private const val CARD_HEIGHT = 135

        /** thumbFileId -> decoded bitmap, shared across recycled rows. */
        internal val thumbCache = HashMap<Int, android.graphics.Bitmap>()

        /** TMDB image URL -> decoded bitmap for card backdrops. */
        internal val tmdbImageCache = HashMap<String, android.graphics.Bitmap>()

        /** Which card views already got their TMDB poster (thumb must not overwrite). */
        private val tmdbApplied = java.util.WeakHashMap<View, Boolean>()

        /** Downloads + downscales a Telegram thumbnail; shared with the
         *  Continue-Watching card so both rows hit one cache. */
        private val thumbGate = kotlinx.coroutines.sync.Semaphore(2)
        internal suspend fun loadThumb(video: VideoItem, w: Int, h: Int): android.graphics.Bitmap? {
            val id = video.thumbnailFileId
            if (id == 0) return null
            synchronized(thumbCache) { thumbCache[id]?.let { return it } }
            thumbGate.acquire()
            try {
                synchronized(thumbCache) { thumbCache[id]?.let { return it } }
                suspend fun fetch(fileId: Int): android.graphics.Bitmap? {
                    if (fileId == 0) return null
                    return kotlinx.coroutines.withTimeoutOrNull(4000L) {
                        val f = TdLib.downloadFully(fileId, priority = 1)
                        decodeDownscaled(f.local?.path.orEmpty(), 480, 270)
                    }
                }
                val bmp = runCatching { fetch(id) }.getOrNull() ?: runCatching {
                    val message = TdLib.send(org.drinkless.tdlib.TdApi.GetMessage(video.chatId, video.messageId))
                    val refreshed = com.tgtv.videotv.model.VideoMapper.mapMessage(message, video.chatTitle)
                    fetch(refreshed?.thumbnailFileId ?: 0)
                }.getOrNull() ?: return null
                synchronized(thumbCache) {
                    if (thumbCache.size >= 24) thumbCache.remove(thumbCache.keys.first())
                    thumbCache[id] = bmp
                }
                return bmp
            } finally { thumbGate.release() }
        }

        /** Downscales a local image file to at most [w]x[h]. */
        private fun decodeDownscaled(path: String, w: Int, h: Int): android.graphics.Bitmap? {
            val f = File(path)
            if (!f.exists() || f.length() == 0L) return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / sample > max(w, h) * 2) sample *= 2
            val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }) ?: return null
            val ratio = minOf(1f, w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
            if (ratio >= 1f) return bitmap
            val scaled = android.graphics.Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
            if (scaled !== bitmap) bitmap.recycle()
            return scaled
        }

        /** Fetches a TMDB poster (w300) or backdrop (w500); shared cache. */
        internal fun loadTmdbImage(urlStr: String): android.graphics.Bitmap? {
            synchronized(tmdbImageCache) {
                tmdbImageCache[urlStr]?.let { return it }
            }
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                conn.setRequestProperty("Connection", "close")
                if (conn.responseCode != 200) return null
                val bmp = BitmapFactory.decodeStream(conn.inputStream) ?: return null
                synchronized(tmdbImageCache) {
                    if (tmdbImageCache.size >= 12) tmdbImageCache.clear()
                    tmdbImageCache[urlStr] = bmp
                }
                return bmp
            } finally {
                conn.disconnect()
            }
        }
    }

    /** Called when the user long-presses a card. Null = no download handler attached. */
    var onLongPress: ((VideoItem) -> Unit)? = null

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val card = ImageCardView(parent.context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isLongClickable = true
            val d = resources.displayMetrics.density
            setMainImageDimensions((CARD_WIDTH * d).toInt(), (CARD_HEIGHT * d).toInt())
            // Netflix look: image sits flush above a dark info strip
            setInfoAreaBackgroundColor(0xFF101318.toInt())
            mainImageView.scaleType = ImageView.ScaleType.FIT_CENTER
            mainImageView.setBackgroundColor(0xFF101318.toInt())
        }
        // Noticeable selection treatment: card lifts slightly and a red glow
        // ring lights up around the whole card while focused
        val glow = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 6f * parent.context.resources.displayMetrics.density
            setStroke(
                (3f * parent.context.resources.displayMetrics.density).toInt(),
                0xFF229ED9.toInt(),
            )
        }
        card.foreground = glow
        card.foreground.alpha = 0

        return ViewHolder(card).apply {
            view.onFocusChangeListener = android.view.View.OnFocusChangeListener { v, focused ->
                v.animate().cancel()
                v.scaleX = 1f
                v.scaleY = 1f
                glow.setAlpha(if (focused) 255 else 0)
            }
        }
    }

    private val jobs = java.util.WeakHashMap<View, kotlinx.coroutines.Job>()

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val card = viewHolder.view as ImageCardView
        val video = item as VideoItem
        card.titleText = video.title
        card.contentText = listOf(
            video.prettySize().ifBlank { null },
            video.prettyDuration().ifBlank { null },
        ).filterNotNull().joinToString(" • ").ifBlank {
            video.chatTitle
        }

        card.setOnLongClickListener { v ->
            (v.tag as? VideoItem)?.let { onLongPress?.invoke(it) }
            true
        }
        // Tag carries the item so the long-press callback can read it even though
        // the view may be recycled before the next bind.
        card.tag = video

        // Tag prevents a recycled view showing the previous card's thumbnail
        card.mainImage = null
        synchronized(tmdbApplied) { tmdbApplied.put(card, false) }

        jobs.remove(card)?.cancel()
        jobs[card] = CoroutineScope(Dispatchers.IO).launch {
            val bmp = loadThumb(video, 480, 270)
            if (bmp != null) withContext(Dispatchers.Main) {
                if (card.tag == video) card.mainImage = bmp.toDrawable(card.resources)
            }
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val card = viewHolder.view as ImageCardView
        jobs.remove(card)?.cancel()
        card.mainImage = null
        card.tag = null
        synchronized(tmdbApplied) { tmdbApplied.remove(card) }
    }
}

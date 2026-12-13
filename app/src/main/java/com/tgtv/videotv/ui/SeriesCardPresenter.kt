package com.tgtv.videotv.ui

import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.graphics.drawable.toDrawable
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import com.tgtv.videotv.model.SeriesEntry
import com.tgtv.videotv.td.TdLib
import com.tgtv.videotv.td.TmdbClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One card per show. The library folds episode files into a [SeriesEntry];
 * this presenter gives the show a poster, its season/episode count, and a
 * rating when TMDB resolves it. Selecting it opens the season/episode screen.
 */
class SeriesCardPresenter : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val card = ImageCardView(parent.context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            val d = resources.displayMetrics.density
            setMainImageDimensions((240 * d).toInt(), (135 * d).toInt())
            setInfoAreaBackgroundColor(0xFF101318.toInt())
            mainImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        }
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
        card.onFocusChangeListener = android.view.View.OnFocusChangeListener { v, focused ->
            v.scaleX = 1f
            v.scaleY = 1f
            glow.alpha = if (focused) 255 else 0
        }
        return ViewHolder(card)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val card = viewHolder.view as ImageCardView
        val series = item as SeriesEntry
        card.tag = series
        val title = TmdbClient.parseTitle(series.title).ifBlank { series.title }
        val newest = series.episodes.maxByOrNull { it.publishedAt }
        val showDetails = com.tgtv.videotv.td.Credentials.previewDetails(card.context)
        card.titleText = newest?.prettyDate()?.ifBlank { Language.t("Date unavailable", "Дата неизвестна") } ?: Language.t("Date unavailable", "Дата неизвестна")
        card.contentText = if (showDetails) series.metaLine() else ""
        card.mainImage = null

        CoroutineScope(Dispatchers.IO).launch {
            var resolved = title
            var poster = if (TmdbClient.enabled(card.context)) {
                runCatching {
                    TmdbClient.lookupQuick(card.context, "$title.S01E01.mkv", preferTv = true)
                }.getOrNull()?.let { info ->
                        resolved = info.title.ifBlank { title }
                        info.posterPath?.let { path ->
                            runCatching {
                                VideoCardPresenter.loadTmdbImage(
                                    "https://image.tmdb.org/t/p/w300$path",
                                )
                            }.getOrNull()
                        } ?: info.backdropPath?.let { path ->
                            runCatching {
                                VideoCardPresenter.loadTmdbImage(
                                    "https://image.tmdb.org/t/p/w500$path",
                                )
                            }.getOrNull()
                        }
                    }
            } else null
            // Telegram thumbnail of the newest episode when TMDB has no art.
            if (poster == null && series.episodes.isNotEmpty()) {
                poster = withTimeoutOrNull(8_000L) {
                    VideoCardPresenter.loadThumb(series.episodes.last(), 480, 270)
                }
            }
            withContext(Dispatchers.Main) {
                if (card.tag != series) return@withContext
                poster?.let { card.mainImage = it.toDrawable(card.resources) }
            }
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val card = viewHolder.view as ImageCardView
        card.mainImage = null
        card.tag = null
    }
}

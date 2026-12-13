package com.tgtv.videotv.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.lifecycle.lifecycleScope
import com.tgtv.videotv.R
import com.tgtv.videotv.model.SeriesEntry
import com.tgtv.videotv.model.VideoItem
import com.tgtv.videotv.model.VideoMapper
import com.tgtv.videotv.svc.DownloadService
import com.tgtv.videotv.td.Credentials
import com.tgtv.videotv.td.CloudBackup
import com.tgtv.videotv.td.MovieRequests
import com.tgtv.videotv.td.ProgressSync
import com.tgtv.videotv.td.TdError
import com.tgtv.videotv.td.TdLib
import com.tgtv.videotv.store.ContinueDismissals
import com.tgtv.videotv.store.VideoLibrary
import com.tgtv.videotv.model.Watchlist
import com.tgtv.videotv.ota.UpdateManager
import com.tgtv.videotv.ota.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi

class MainBrowseFragment : BrowseSupportFragment() {

    private var loading = false
    private var sentToLogin = false

    // Card renderers, shared by every row so image caches and the
    // long-press handler are reused across rebuilds.
    /** chatId:messageId -> (posMs, durMs, updatedMs), refreshed per rebuild. */
    private var progressMap: Map<String, Triple<Long, Long, Long>> = emptyMap()
    private val videoCardPresenter = VideoCardPresenter().apply {
        onLongPress = { item -> showVideoMenu(item) }
    }
    private val continueCardPresenter = ContinueCardPresenter().apply {
        onLongPress = { item -> showVideoMenu(item) }
        onDismiss = { item -> dismissContinue(item) }
        progressProvider = { item ->
            progressMap["${item.chatId}:${item.messageId}"]?.let { it.first to it.second }
        }
    }
    private val seriesCardPresenter = SeriesCardPresenter()
    private val detailRowPresenter = DetailRowPresenter().apply {
        onLongPress = { item -> showVideoMenu(item) }
    }

    // Kept as fields so their card subtitle can be swapped live as the
    // update state advances (check -> download -> install)
    private var updateAction =
        ActionItem(ACTION_CHECK_UPDATES, "⇣", "Check for updates", "Install the newest TGTV in-app")
    private var betaAction =
        ActionItem(ACTION_BETA_UPDATES, "β", "Beta updates", "Off — stable versions only")
    private var sortViewAction =
        ActionItem(ACTION_SORT_VIEW, "▤", Language.t("Sort & view", "Сортировка и вид"), Language.t("Newest • Cards", "Новые • Карточки"))
    private var syncAction =
        ActionItem(ACTION_BACKUP, "⇄", "Sync across devices", "On — continue on any device")
    private var iconAction =
        ActionItem(ACTION_APP_ICON, "◉", "App icon", "CRT")

    private val rowsAdapter = ArrayObjectAdapter(
        ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE).apply { shadowEnabled = false },
    )
    private var personalAction = ActionItem(ACTION_PERSONAL_MEDIA, "▣", Language.t("Personal media", "Личные медиафайлы"), Language.t("Off", "Выключено"))
    private var previewAction = ActionItem(ACTION_PREVIEW_DETAILS, "▤", Language.t("Video preview details", "Подробности видео в превью"), Language.t("Off", "Выключено"))
    private val actionsAdapter = ArrayObjectAdapter(ActionPresenter()).apply {
        addAll(
            0,
            listOf(
                // Ordered by usability: frequent actions first, one-time
                // setup (QR pairing, sign out) and update toggles last
                ActionItem(ACTION_SEARCH, "⌕", Language.t("Search videos", "Поиск видео"), Language.t("All chats, channels and groups", "Каналы и группы Telegram")),
                ActionItem(ACTION_REFRESH, "↻", Language.t("Refresh", "Обновить"), Language.t("Reload chats and videos", "Загрузить новые видео")),
                sortViewAction,
                ActionItem(ACTION_LANGUAGE, "文", Language.t("Language", "Язык"), if (Language.t("en", "ru") == "ru") "Русский" else "English"),
                ActionItem(ACTION_ADD_CHATS, "✚", Language.t("Add chats", "Добавить каналы"), Language.t("Pin chats or groups to the library", "Выбрать каналы и группы")),
                personalAction,
                previewAction,
                ActionItem(ACTION_SUBS, "ⓒ", Language.t("Subtitles", "Субтитры"), Language.t("On/off, languages and size", "Язык и размер")),
                ActionItem(ACTION_SIGN_OUT, "⎋", Language.t("Sign out", "Выйти"), Language.t("Forget this session and start over", "Завершить сеанс Telegram")),
                // New beta feature, appended so the established order above
                // stays exactly: Search → … → Check updates → Beta.
            ),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cleaner full-width rows without the left rail
        headersState = HEADERS_DISABLED
        isHeadersTransitionOnBackEnabled = false
        title = "TonyPro TG Viewer"
        brandColor = resources.getColor(R.color.accent, null)
        setOnItemViewClickedListener { _, item, _, row ->
            when (item) {
                is VideoItem -> {
                    // "Continue Watching" plays on right where you left off,
                    // like the phone app; every other card opens details
                    if (row is ListRow && row.headerItem.name == Language.t("Continue Watching", "Продолжить просмотр")) {
                        val ctx = requireContext()
                        val pos = VideoLibrary.progressOf(ctx, item.chatId, item.messageId)?.first
                            ?: 0L
                        startActivity(PlayerActivity.intent(ctx, item, pos))
                    } else {
                        // Row siblings become the "Versions" list on the details screen
                        val siblings = (row as? ListRow)?.adapter?.let { a ->
                            (0 until a.size()).mapNotNull { a.get(it) as? VideoItem }
                        } ?: listOf(item)
                        startActivity(
                            DetailsActivity.intent(requireContext(), item, siblings),
                        )
                    }
                }
                is SeriesEntry -> startActivity(SeriesDetailsActivity.intent(requireContext(), item))
                is ActionItem -> onAction(item)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = rowsAdapter
        TdLib.addListener(videoUpdateListener)
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { loadContent() }
        // Sync the beta opt-in card with the stored pref (default "Off" is
        // only correct when the pref was never set)
        activity?.let { updateBetaCard(it) }
        syncSortViewCard()
        syncSyncCard()
        syncAppIconCard()
        // App updates reset enabled components to the manifest defaults;
        // re-apply the stored icon choice so launcher and card agree
        // Fixed launcher entry for SarZen.
        // SarZen: no upstream update checks.
        // The leanback title is an inflating TextView; find it and brand it
        // (bold red TGTV wordmark)
        view.post {
            val found = ArrayList<View>()
            view.findViewsWithText(found, "TonyPro TG Viewer", View.FIND_VIEWS_WITH_TEXT)
            val tv = found.firstOrNull() as? android.widget.TextView ?: return@post
            tv.typeface = android.graphics.Typeface.create(
                "sans-serif-black",
                android.graphics.Typeface.BOLD,
            )
            tv.textSize = 34f
            tv.setTextColor(0xFF229ED9.toInt())
            tv.letterSpacing = -0.02f
        }
    }

    override fun onDestroyView() {
        TdLib.removeListener(videoUpdateListener)
        super.onDestroyView()
    }

    /** A new video message arrived live -> store it and rebuild the rows soon. */
    private val videoUpdateListener: (org.drinkless.tdlib.TdApi.Object) -> Unit = { update ->
        if (update is org.drinkless.tdlib.TdApi.UpdateNewMessage) {
            val message = update.message
            val context = context
            // Remote progress bookmark from the other device -> merge + repaint
            val isBookmark = false
            when {
                isBookmark -> {
                    rebuildJob?.cancel()
                    rebuildJob = lifecycleScope.launch(Dispatchers.IO) {
                        delay(1_500)
                        val activity = activity ?: return@launch
                        if (!loading) {
                            loading = true
                            try {
                                buildRows(activity)
                            } finally {
                                loading = false
                            }
                        }
                    }
                }

                context != null && isLibraryChat(context, message.chatId) && VideoMapper.isVideoMessage(message.content) -> {
                    // Persist the reference so restarts skip the rescan entirely
                    val chatTitle = TdLib.chatCache[message.chatId]?.title
                    val mapped = context?.let { c ->
                        VideoMapper.mapMessage(message, chatTitle ?: "Saved Messages")
                    }
                    if (context != null && mapped != null) {
                        VideoLibrary.upsert(context, mapped, message.date)
                    }
                    rebuildJob?.cancel()
                    rebuildJob = lifecycleScope.launch(Dispatchers.IO) {
                        delay(1500)
                        val activity = activity ?: return@launch
                        if (!loading) {
                            loading = true
                            try {
                                buildRows(activity)
                            } finally {
                                loading = false
                            }
                        }
                    }
                }
            }
        }
    }

    private var rebuildJob: kotlinx.coroutines.Job? = null

    private fun onAction(a: ActionItem) {
        val activity = activity ?: return
        when (a.id) {
            ACTION_REFRESH -> {
                rowsAdapter.clear()
                loading = false
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { loadContent() }
            }
            ACTION_PAIR_VIA_PHONE -> {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    // A stored bot session blocks user/QR login - reset TDLib first
                    TdLib.resetDb(activity.applicationContext)
                    activity.runOnUiThread {
                        startActivity(Intent(activity, QrLoginActivity::class.java))
                    }
                }
            }
            ACTION_SIGN_OUT -> {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    TdLib.resetDb(activity.applicationContext)
                    val apiId = Credentials.apiId(activity)
                    val apiHash = Credentials.apiHash(activity).orEmpty()
                    Credentials.clear(activity)
                    if (apiId > 0 && apiHash.isNotBlank()) Credentials.save(activity, apiId, apiHash, "", Credentials.MODE_USER)
                    activity.runOnUiThread {
                        rowsAdapter.clear()
                        sentToLogin = false
                        loading = false
                        startActivity(Intent(activity, LoginActivity::class.java))
                        activity.finish()
                    }
                }
            }
            ACTION_TMDB -> showTmdbDialog(activity)
            ACTION_SUBS -> showSubtitlesDialog(activity)
            ACTION_SORT_VIEW -> showSortViewDialog(activity)
            ACTION_APP_ICON -> showAppIconDialog(activity)
            ACTION_ADD_CHATS -> {
                showLibraryChatsDialog(activity)
                // Pins changed -> fold them into the cloud backup (throttled)
                CloudBackup.request(activity)
            }
            ACTION_PERSONAL_MEDIA -> {
                val checked = booleanArrayOf(Credentials.personalMedia(activity))
                AlertDialog.Builder(activity)
                    .setTitle(Language.t("Personal media", "Личные медиафайлы"))
                    .setMultiChoiceItems(arrayOf(Language.t("Show videos from Saved Messages", "Показывать видео из «Избранного»")), checked) { _, _, enabled -> checked[0] = enabled }
                    .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                        Credentials.setPersonalMedia(activity, checked[0])
                        if (!checked[0]) {
                            TdLib.me?.id?.let { TdLib.liveMessages.remove(it) }
                            searchResults = searchResults?.filter { it.chatId != TdLib.me?.id }
                        }
                        updatePersonalAction(activity)
                        refreshRows()
                    }
                    .setNegativeButton(Language.t("Cancel", "Отмена"), null)
                    .show()
            }
            ACTION_PREVIEW_DETAILS -> {
                val checked = booleanArrayOf(Credentials.previewDetails(activity))
                AlertDialog.Builder(activity)
                    .setTitle(Language.t("Video preview details", "Подробности видео в превью"))
                    .setMultiChoiceItems(arrayOf(Language.t("Show file size and duration", "Показывать размер и продолжительность")), checked) { _, _, enabled -> checked[0] = enabled }
                    .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                        Credentials.setPreviewDetails(activity, checked[0])
                        updatePreviewAction(activity)
                        // Rebind existing library without any Telegram rescan.
                        rowsAdapter.clear()
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val rows = quickRows(activity)
                            paintRows(activity, rows, emptyState = true)
                        }
                    }
                    .setNegativeButton(Language.t("Cancel", "Отмена"), null)
                    .show()
            }
            ACTION_LANGUAGE -> showLanguageDialog(activity)
            ACTION_SEARCH -> showSearchInput(activity)
            ACTION_BACKUP -> showSyncDialog(activity)
            ACTION_CHECK_UPDATES -> onUpdateCardTap(activity)
            ACTION_BETA_UPDATES -> showBetaUpdatesDialog(activity)
            ACTION_REQUESTS -> {
                // Engine listens for bot replies from here on, like mobile
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    MovieRequests.ensure(activity.applicationContext)
                }
                startActivity(Intent(activity, RequestsActivity::class.java))
            }
        }
    }

    private fun showSubtitlesDialog(activity: Activity) {
        val sizeIdx = Credentials.subsTextSize(activity)
        val sizeLabels = listOf(Language.t("Small", "Маленький"), Language.t("Medium", "Средний"), Language.t("Large", "Большой"))
        val items = listOf(
            (Language.t("Subtitles: ", "Субтитры: ") + if (Credentials.subsEnabled(activity)) Language.t("On", "Вкл.") else Language.t("Off", "Выкл.")),
            Language.t("Subtitle size: ${sizeLabels.getOrElse(sizeIdx) { sizeLabels[0] }}", "Размер субтитров: ${sizeLabels.getOrElse(sizeIdx) { sizeLabels[0] }}"),
            Language.t("Languages", "Языки"),
            Language.t("Close", "Закрыть"),
        )
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(Language.t("Subtitles", "Субтитры"))
                .setItems(items.toTypedArray()) { _, which ->
                    when (which) {
                        0 -> Credentials.setSubsEnabled(
                            activity,
                            !Credentials.subsEnabled(activity),
                        )

                        1 -> Credentials.setSubsTextSize(
                            activity,
                            (Credentials.subsTextSize(activity) + 1) % sizeLabels.size,
                        )

                        2 -> subsLanguagesInput(activity)
                        else -> return@setItems
                    }
                    if (which != 3) showSubtitlesDialog(activity)
                }
                .show()
        }
    }

    /**
     * Settings -> Sort & view: every option is listed with the active one
     * marked, so the user always sees what a tap switches to. Tapping an
     * option applies it immediately and re-renders the marks; rows stay
     * navigable with the D-pad.
     */
    private fun showSortViewDialog(activity: Activity) {
        val sorts = listOf(Language.t("Newest first", "Сначала новые"), Language.t("Oldest first", "Сначала старые"), Language.t("Title A-Z", "По названию"), Language.t("Largest first", "Сначала большие"))
        val views = listOf(Language.t("Cards (posters)", "Карточки (постеры)"), Language.t("Detailed (file list)", "Подробный список файлов"))
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val optionViews = mutableListOf<Pair<android.widget.TextView, Int>>()

        fun renderMarks() {
            val sortSel = Credentials.homeSort(activity)
            val viewSel = Credentials.homeView(activity)
            optionViews.forEach { (tv, option) ->
                val active = if (option < sorts.size) option == sortSel else option - sorts.size == viewSel
                val label = if (option < sorts.size) sorts[option] else views[option - sorts.size]
                tv.text = if (active) "✓  $label" else "    $label"
                tv.setTextColor(if (active) 0xFF229ED9.toInt() else 0xFFEDEDED.toInt())
            }
        }

        fun addSection(title: String) {
            container.addView(
                android.widget.TextView(activity).apply {
                    text = title
                    textSize = 13f
                    setPadding(0, pad / 2, 0, pad / 4)
                },
            )
        }

        fun addOption(option: Int) {
            val tv = android.widget.TextView(activity).apply {
                textSize = 16f
                setPadding(pad / 3, pad / 2, pad / 3, pad / 2)
                isFocusable = true
                isFocusableInTouchMode = true
                setOnClickListener {
                    if (option < sorts.size) {
                        Credentials.setHomeSort(activity, option)
                    } else {
                        Credentials.setHomeView(activity, option - sorts.size)
                    }
                    renderMarks()
                    syncSortViewCard()
                    refreshRows()
                }
                setOnFocusChangeListener { v, focused ->
                    v.animate().scaleX(if (focused) 1.04f else 1f)
                        .scaleY(if (focused) 1.04f else 1f).setDuration(100).start()
                }
            }
            optionViews.add(tv to option)
            container.addView(tv)
        }

        addSection(Language.t("SORT ORDER", "СОРТИРОВКА"))
        sorts.indices.forEach { addOption(it) }
        addSection("VIEW")
        (sorts.size until sorts.size + views.size).forEach { addOption(it) }
        renderMarks()

        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(Language.t("Sort & view", "Сортировка и вид"))
                .setView(container)
                .setPositiveButton(Language.t("Done", "Готово"), null)
                .show()
        }
    }

    /**
     * Launcher icon picker. Switching flips which activity-alias is enabled
     * (the manifest's launcher entry), so the icon changes without a
     * reinstall. The target alias is enabled before the others are disabled
     * so the launcher never ends up with zero entries.
     */
    private fun showAppIconDialog(activity: Activity) {
        val themes = listOf(
            Credentials.ICON_CRT to "CRT (classic blue)",
            Credentials.ICON_NOIR to "Noir (amber glow)",
            Credentials.ICON_CYBERPUNK to "Cyberpunk (neon)",
        )
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val optionViews = mutableListOf<Pair<android.widget.TextView, String>>()

        fun renderMarks() {
            val sel = Credentials.appIcon(activity)
            optionViews.forEach { (tv, key) ->
                tv.text = if (key == sel) "✓  ${themes.first { it.first == key }.second}" else "    ${themes.first { it.first == key }.second}"
                tv.setTextColor(if (key == sel) 0xFF229ED9.toInt() else 0xFFEDEDED.toInt())
            }
        }

        themes.forEach { (key, label) ->
            val tv = android.widget.TextView(activity).apply {
                text = label
                textSize = 16f
                setPadding(pad / 3, pad / 2, pad / 3, pad / 2)
                isFocusable = true
                isFocusableInTouchMode = true
                setOnClickListener {
                    Credentials.setAppIcon(activity, key)
                    applyLauncherIcon(activity, key)
                    renderMarks()
                    syncAppIconCard()
                }
                setOnFocusChangeListener { v, focused ->
                    v.animate().scaleX(if (focused) 1.04f else 1f)
                        .scaleY(if (focused) 1.04f else 1f).setDuration(100).start()
                }
            }
            optionViews.add(tv to key)
            container.addView(tv)
        }
        renderMarks()

        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("App icon")
                .setView(container)
                .setPositiveButton(Language.t("Done", "Готово"), null)
                .show()
        }
    }

    /** Enables the [key] theme's alias, disables the other two. */
    private fun applyLauncherIcon(context: Context, key: String) {
        val aliases =
            mapOf(
                Credentials.ICON_CRT to ".IconCrt",
                Credentials.ICON_NOIR to ".IconNoir",
                Credentials.ICON_CYBERPUNK to ".IconCyberpunk",
            )
        val pm = context.packageManager
        val pkg = context.packageName
        // ComponentName needs the fully-qualified class name (the ".Name"
        // shorthand is manifest-only)
        fun set(alias: String, enabled: Boolean) {
            pm.setComponentEnabledSetting(
                ComponentName(pkg, pkg + alias),
                if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                PackageManager.DONT_KILL_APP,
            )
        }
        set(aliases.getValue(key), enabled = true)
        aliases.filterKeys { it != key }.forEach { set(it.value, enabled = false) }
    }

    /** Live subtitle on the "App icon" card. */
    private fun syncAppIconCard() {
        val activity = activity ?: return
        val label = when (Credentials.appIcon(activity)) {
            Credentials.ICON_NOIR -> "Noir"
            Credentials.ICON_CYBERPUNK -> "Cyberpunk"
            else -> "CRT"
        }
        if (iconAction.sub != label) {
            val pos = actionsAdapter.indexOf(iconAction)
            if (pos >= 0) {
                iconAction = iconAction.copy(sub = label)
                actionsAdapter.replace(pos, iconAction)
            }
        }
    }

    /** Live subtitle on the Language.t("Sort & view", "Сортировка и вид") card reflecting the current choice. */
    private fun syncSortViewCard() {
        val activity = activity ?: return
        val sorts = listOf(Language.t("Newest", "Новые"), Language.t("Oldest", "Старые"), Language.t("Title A-Z", "По названию"), Language.t("Largest", "Большие"))
        val sub = sorts.getOrElse(Credentials.homeSort(activity)) { sorts[0] } +
            " • " +
            if (Credentials.homeView(activity) == Credentials.VIEW_DETAILED) Language.t("Detailed", "Список") else Language.t("Cards", "Карточки")
        if (sortViewAction.sub != sub) {
            val pos = actionsAdapter.indexOf(sortViewAction)
            if (pos >= 0) {
                sortViewAction = sortViewAction.copy(sub = sub)
                actionsAdapter.replace(pos, sortViewAction)
            }
        }
    }

    /** Live subtitle on the "Sync across devices" card. */
    private fun syncSyncCard() {
        val activity = activity ?: return
        val sub = if (Credentials.syncOn(activity)) {
            "On — continue on any device"
        } else {
            "Off — this device only"
        }
        if (syncAction.sub != sub) {
            val pos = actionsAdapter.indexOf(syncAction)
            if (pos >= 0) {
                syncAction = syncAction.copy(sub = sub)
                actionsAdapter.replace(pos, syncAction)
            }
        }
    }

    /**
     * Settings -> Sync across devices: pushes this device's prefs, My List
     * and watch progress into Saved Messages and pulls anything newer back,
     * so a video left half-watched on the TV resumes on the phone (and the
     * other way). Automatic sync is on by default; this also toggles it.
     */
    private fun showSyncDialog(activity: Activity) {
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("Sync across devices")
                .setItems(
                    arrayOf(
                        "Sync now",
                        "Automatic sync: ${if (Credentials.syncOn(activity)) "On" else "Off"}",
                        Language.t("Close", "Закрыть"),
                    ),
                ) { _, which ->
                    when (which) {
                        0 -> {
                            Toast.makeText(activity, "Syncing via Saved Messages...", Toast.LENGTH_SHORT).show()
                            CloudBackup.restore(activity, force = true)
                            CloudBackup.request(activity, force = true)
                        }

                        1 -> {
                            Credentials.setSyncOn(activity, !Credentials.syncOn(activity))
                            syncSyncCard()
                        }

                        else -> return@setItems
                    }
                }
                .show()
        }
    }

    private fun subsLanguagesInput(activity: Activity) {        val input = android.widget.EditText(activity).apply {
            hint = "en, hi, ml"
            setSingleLine()
            setText(Credentials.subsLanguages(activity))
        }
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(Language.t("Subtitle languages", "Языки субтитров"))
                .setMessage(Language.t("Comma-separated ISO language codes, in priority order.", "Коды языков через запятую, в порядке приоритета."))
                .setView(input)
                .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                    Credentials.setSubsLanguages(activity, input.text.toString())
                }
                .setNegativeButton(Language.t("Cancel", "Отмена"), null)
                .show()
        }
    }

    private fun showTmdbDialog(activity: Activity) {
        val on = com.tgtv.videotv.td.TmdbClient.enabled(activity.applicationContext)
        val override = Credentials.tmdbKey(activity)
        val stateLine = when {
            on && override == null -> "On, using the built-in key." +
                " Cards show the TMDB title, year and rating."
            on -> "On, using your custom key (${override!!.take(4)}…${override.takeLast(4)})."
            else -> "Off."
        }
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("TMDB metadata")
                .setMessage(stateLine)
                .setPositiveButton(if (on) "Turn off" else "Turn on") { _, _ ->
                    Credentials.setTmdbDisabled(activity, on)
                    refreshRows()
                }
                .setNegativeButton("Custom key") { _, _ -> tmdbKeyInput(activity) }
                .setNeutralButton(Language.t("Cancel", "Отмена"), null)
                .show()
        }
    }

    private fun tmdbKeyInput(activity: Activity) {
        val input = android.widget.EditText(activity).apply {
            hint = "32-character API key"
            setSingleLine()
        }
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle("Custom TMDB key")
                .setMessage(
                    "Optional: use your own key from themoviedb.org (Settings -> API) " +
                        "instead of the built-in one.",
                )
                .setView(input)
                .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                    Credentials.setTmdbKey(activity, input.text.toString())
                    Credentials.setTmdbDisabled(activity, false)
                    refreshRows()
                }
                .setNeutralButton(Language.t("Back", "Назад"), null)
                .show()
        }
    }

    private fun refreshRows() {
        rowsAdapter.clear()
        loading = false
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { loadContent() }
    }

    /** Close button on a Continue Watching card: hide the card, keep progress. */
    private fun dismissContinue(item: VideoItem) {
        val activity = activity ?: return
        ContinueDismissals.dismiss(
            activity,
            item.chatId,
            item.messageId,
            item.fileName.ifBlank { item.title },
        )
        Toast.makeText(activity, Language.t("Removed from Continue Watching", "Удалено из списка продолжения просмотра"), Toast.LENGTH_SHORT).show()
        forceRebuild = true
        rebuildJob?.cancel()
        rebuildJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            delay(200)
            activity.let { buildRows(it) }
        }
    }

    private fun showVideoMenu(item: VideoItem) {
        val activity = activity ?: return
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(item.title)
                .setItems(
                    arrayOf(
                        Language.t("▶  Play (stream)", "▶  Смотреть"),
                        Language.t("⬇  Download to device", "⬇  Скачать на устройство"),
                        Language.t("✕  Remove from TonyPro", "✕  Убрать из TonyPro"),
                        Language.t("Cancel", "Отмена"),
                    ),
                ) { _, which ->
                    when (which) {
                        0 -> startActivity(PlayerActivity.intent(requireContext(), item))
                        1 -> {
                            DownloadService.start(activity, item)
                            Toast.makeText(
                                activity,
                                Language.t("Downloading \"${item.title}\"...", "Загрузка \"${item.title}\"…"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        2 -> {
                            forceRebuild = true
                            VideoLibrary.hide(activity, item.chatId, item.messageId)
                            Toast.makeText(
                                activity,
                                Language.t("Removed from TonyPro (stays in Telegram)", "Убрано из TonyPro (в Telegram сохранено)"),
                                Toast.LENGTH_SHORT,
                            ).show()
                            rebuildJob?.cancel()
                            rebuildJob = lifecycleScope.launch(Dispatchers.IO) {
                                delay(300)
                                buildRows(activity)
                            }
                        }
                    }
                }
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        // If the user just granted "Install unknown apps" for us, the pending
        // installer launches right away (phone-app behavior)
        // Upstream APK installation disabled.
        viewLifecycleOwner.lifecycleScope.launch {
            TdLib.authErrors.collect { message -> activity?.let { status(it, message) } }
        }
        // Rows must be rebuilt after a Remove / Watchlist change on the
        // details screen; the DB makes the rebuild instant.
        if (forceRebuild) {
            forceRebuild = false
            rebuildJob?.cancel()
            rebuildJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                if (loading) return@launch
                loading = true
                try {
                    activity?.let { buildRows(it) }
                } finally {
                    loading = false
                }
            }
        } else if (!loading && rowsAdapter.size() <= 1) {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { loadContent() }
        }
    }

    private suspend fun waitForReady(): Boolean =
        withTimeoutOrNull(30_000L) {
            while (TdLib.authState.value !is TdApi.AuthorizationStateReady) delay(250)
            true
        } ?: false

    private suspend fun loadContent() {
        val activity = activity ?: return
        if (!TdLib.isStarted) {
            if (!Credentials.hasApi(activity)) {
                if (!sentToLogin) {
                    sentToLogin = true
                    activity.runOnUiThread {
                        startActivity(Intent(activity, LoginActivity::class.java))
                    }
                }
                return
            }
            TdLib.start(activity.applicationContext)
        }
        if (TdLib.authState.value !is TdApi.AuthorizationStateReady) {
            if (!sentToLogin) {
                sentToLogin = true
                activity.runOnUiThread {
                    startActivity(Intent(activity, QrLoginActivity::class.java))
                    activity.finish()
                }
            }
            return
        }
        if (loading) return
        loading = true
        status(activity, Language.t("Loading your library...", "Загрузка библиотеки…"))
        try {
            buildRows(activity)
            // One cloud restore per process: merges the newest Saved
            // Messages backup (prefs + watchlist + progress from the phone)
            // Local library only.
        } catch (e: TdError) {
            status(activity, Language.t("Telegram error: ${e.message}", "Ошибка Telegram: ${e.message}"))
        } catch (e: Exception) {
            status(activity, Language.t("Failed to load: ${e.message}", "Ошибка загрузки: ${e.message}"))
        } finally {
            loading = false
        }
    }

    private suspend fun buildRows(activity: Activity) {
        TdLib.ensureMe()
        // Fast paint (mobile app's strategy): the local SQLite index puts
        // the library on screen instantly - no Telegram round trips - while
        // the full scan below runs; it repaints with anything newer.
        if (rowsAdapter.size() <= 1) {
            val quick = quickRows(activity)
            if (quick.isNotEmpty()) paintRows(activity, quick, emptyState = false)
        }
        val rows = mutableListOf<VideoRow>()
        // Active search results lead the screen until cleared
        searchResults?.filter { personalAllowed(activity, it.chatId) }?.takeIf { it.isNotEmpty() && searchQuery != null }?.let {
            rows.add(VideoRow(-2L, Language.t("Search: \"$searchQuery\"", "Поиск: \"$searchQuery\""), it, hasMore = false))
        }
        val chatRows = collectChats()
            .mapNotNull { chat ->
                val videos = videosFor(chat)
                if (videos.isEmpty()) null else VideoRow.from(chat, videos, hasMore = false)
            }
        // "Continue Watching" leads the library (after search), Netflix style
        continueRow(chatRows.flatMap { it.items })?.let { rows.add(it) }
        // The whole watchlist leads the screen like a Netflix "My List" row
        val saved = Watchlist.all(activity).filter { personalAllowed(activity, it.chatId) }
        if (saved.isNotEmpty()) {
            rows.add(VideoRow(-1L, Language.t("My List", "Мой список"), saved, hasMore = false))
        }
        rows.addAll(chatRows)
        paintRows(activity, rows, emptyState = true)
    }

    /**
     * "Continue Watching": titles with resumable local progress (played
     * past 10 s, not yet at the 97% watched mark), most recently watched
     * first - the phone app's row, ported. Progress entries that reference
     * titles absent from this scan (fresh sync bookmark whose video has not
     * been indexed yet) are skipped until the scan picks them up.
     */
    private fun continueRow(allItems: List<VideoItem>): VideoRow? {
        val context = context ?: return null
        val progress = VideoLibrary.progressAll(context)
        progressMap = progress
        if (progress.isEmpty()) return null
        val byKey = allItems.associateBy { "${it.chatId}:${it.messageId}" }
        val stamp = HashMap<VideoItem, Long>()
        val items = progress.entries.mapNotNull { (key, p) ->
            val (posMs, durMs, updatedMs) = p
            if (posMs <= 10_000L) return@mapNotNull null
            if (durMs > 0L && posMs >= durMs * 97 / 100) return@mapNotNull null
            val item = byKey[key] ?: return@mapNotNull null
            if (ContinueDismissals.isDismissed(
                context,
                item.chatId,
                item.messageId,
                item.fileName.ifBlank { item.title },
            )) return@mapNotNull null
            stamp[item] = updatedMs
            item
        }.sortedByDescending { stamp[it] ?: 0L }.take(12)
        if (items.isEmpty()) return null
        return VideoRow(-3L, Language.t("Continue Watching", "Продолжить просмотр"), items, hasMore = false)
    }

    /** Pushes [rows] into the adapter on the UI thread. */
    private fun paintRows(activity: Activity, rows: List<VideoRow>, emptyState: Boolean) {
        activity.runOnUiThread {
            updatePersonalAction(activity)
            updatePreviewAction(activity)
            rowsAdapter.clear()
            if (rows.isEmpty()) {
                if (emptyState) {
                    val isUser = TdLib.sessionIsUser
                    status(
                        activity,
                        if (isUser) {
                            Language.t("No videos yet. Open Settings → Add chats to choose channels and groups, or enable Personal media.", "Пока нет видео. В настройках добавьте каналы и группы или включите «Личные медиафайлы».")
                        } else {
                            Language.t("Bots cannot read chat history, but what you have seen\n", "Боты не могут читать историю чатов, но ранее просмотренное\n") +
                                Language.t("is already saved here - forward or post a new video too.\n", "уже сохранено здесь. Можно переслать новое видео.\n") +
                                Language.t("For the full history use \"Pair via phone\" and sign in with QR.", "Для доступа к истории войдите через телефон по QR.")
                        },
                    )
                }
            } else {
                status(activity, null)
            }
            for (row in rows) {
                // Continue cards carry art + progress bar regardless of view mode
                if (row.chatId == -3L) {
                    val cards = ArrayObjectAdapter(continueCardPresenter)
                    row.items.forEach { cards.add(it) }
                    rowsAdapter.add(ListRow(HeaderItem(row.title), cards))
                    continue
                }

                // Series grouping: phone and TV both fold files carrying
                // SxxExx markers into one show card with episodes inside.
                // Both carousels sit under the chat's name (series first,
                // movies second) instead of becoming a separate chat row.
                // Detailed view keeps a flat file list, like mobile.
                if (Credentials.homeView(activity) != Credentials.VIEW_DETAILED) {
                    val folded = SeriesEntry.group(row.items)
                    val series = folded.filterIsInstance<SeriesEntry>()
                    val singles = folded.filterIsInstance<VideoItem>()
                    if (series.isNotEmpty()) {
                        val seriesCards = ArrayObjectAdapter(seriesCardPresenter)
                        series.forEach { seriesCards.add(it) }
                        rowsAdapter.add(ListRow(HeaderItem(row.title), seriesCards))
                    }
                    if (singles.isEmpty()) continue
                    val cards = ArrayObjectAdapter(videoCardPresenter)
                    singles.forEach { cards.add(it) }
                    rowsAdapter.add(ListRow(HeaderItem(row.title), cards))
                } else {
                    val cards = ArrayObjectAdapter(detailRowPresenter)
                    row.items.forEach { cards.add(it) }
                    rowsAdapter.add(ListRow(HeaderItem(row.title), cards))
                }
            }
            rowsAdapter.add(ListRow(HeaderItem(Language.t("Settings", "Настройки")), actionsAdapter))
            if (activity.intent.getBooleanExtra("restore_language_settings", false)) {
                if (emptyState) activity.intent.removeExtra("restore_language_settings")
                val index = (0 until actionsAdapter.size()).firstOrNull { (actionsAdapter.get(it) as? ActionItem)?.id == ACTION_LANGUAGE } ?: 0
                setSelectedPosition(rowsAdapter.size() - 1, false, ListRowPresenter.SelectItemViewHolderTask(index))
            }
        }
    }

    /**
     * Rows built purely from the local SQLite index - zero Telegram calls.
     * Painted first so a cold start with a warm index never shows
     * "Loading your library..."; the live scan refreshes right after.
     */
    private fun quickRows(activity: Activity): List<VideoRow> {
        val context = context ?: return emptyList()
        val rows = mutableListOf<VideoRow>()
        val chatRows = VideoLibrary.chatIds(context).filter { isLibraryChat(context, it.first) }.mapNotNull { (id, title, _) ->
            val items = sortItems(VideoLibrary.chatItems(context, id))
            if (items.isEmpty()) null else VideoRow(id, title.ifBlank { Language.t("Chat $id", "Чат $id") }, items, hasMore = false)
        }
        continueRow(chatRows.flatMap { it.items })?.let { rows.add(it) }
        val saved = Watchlist.all(activity).filter { personalAllowed(activity, it.chatId) }
        if (saved.isNotEmpty()) {
            rows.add(VideoRow(-1L, Language.t("My List", "Мой список"), saved, hasMore = false))
        }
        rows.addAll(chatRows)
        return rows
    }

    /** Orders a row's videos per Settings -> Sort & view. */
    private fun sortItems(items: List<VideoItem>): List<VideoItem> {
        val context = context ?: return items
        return when (Credentials.homeSort(context)) {
            Credentials.SORT_OLDEST -> items.sortedBy { it.messageId }
            Credentials.SORT_TITLE -> items.sortedBy { it.title.lowercase() }
            Credentials.SORT_LARGEST -> items.sortedByDescending { it.fileSize }
            else -> items.sortedByDescending { it.messageId }
        }
    }

    /**
     * The library's chat list.
     * - User sessions (phone QR): pinned to Saved Messages only — the whole
     *   account stays private on a shared TV.
     * - Bots cannot call LoadChats/GetChats (TDLib 1.8+: "not available to
     *   bots"), so wait for the UpdateNewChat stream TDLib delivers after
     *   Ready and use the cached chats.
     */
    private suspend fun collectChats(): List<TdApi.Chat> {
        // Trust the live session type (GetMe) - the login-mode pref can be
        // stale after pairing via phone QR without passing LoginActivity
        val isUser = TdLib.ensureMe()
        // Fail closed until the account identity is known: never scan every
        // chat on an account just because GetMe has not resolved yet.
        if (!isUser) return emptyList()
        if (isUser) {
            val ctx = context ?: return emptyList()
            val savedId = TdLib.me?.id ?: return emptyList()
            val chats = mutableListOf<TdApi.Chat>()
            if (Credentials.personalMedia(ctx)) TdLib.ownChat()?.let { chats.add(it) }
            pinnedChatIds().filter { it != savedId }.forEach { id ->
                runCatching { TdLib.send(TdApi.GetChat(id)) as? TdApi.Chat }
                    .getOrNull()?.let { chats.add(it) }
            }
            return chats
        }
        // Chats stored in the local index let the library paint right away;
        // only when there is NOTHING stored yet (fresh bot install) wait for
        // the UpdateNewChat stream - bots learn chats only as messages land.
        val ctx = context
        val storedChats = ctx?.let { VideoLibrary.chatIds(it) } ?: emptyList()
        if (TdLib.chatCache.isEmpty() && storedChats.isEmpty()) {
            val deadline = withTimeoutOrNull(10_000L) {
                while (TdLib.chatCache.isEmpty()) delay(250)
                true
            }
            if (deadline == null) {
                // No UpdateNewChat arrived within 10 s: bots only learn chats
                // as they are added - surface that instead of failing silently
                TdLib.log("no chats received from update stream")
            }
        }
        val chats = TdLib.chatCache.values
            .filter { it.title.isNotBlank() }
            .toMutableList()
        val known = chats.map { it.id }.toMutableSet()

        // Chats stored in the local index reappear instantly on restart.
        // This is what makes bot sessions survive cold starts: TDLib 1.8
        // announces a group to the bot only when a NEW message lands there,
        // so without this the library would stay empty until one does.
        val storedDates = mutableMapOf<Long, Int>()
        storedChats.forEach { (id, title, newest) ->
            if (!known.add(id)) return@forEach
            storedDates[id] = newest
            val live = runCatching {
                TdLib.send(TdApi.GetChat(id)) as? TdApi.Chat
            }.getOrNull()
            chats.add(
                live ?: TdApi.Chat().apply {
                    this.id = id
                    this.title = title
                },
            )
        }
        return chats.sortedByDescending { it.lastMessage?.date ?: storedDates[it.id] ?: 0 }
    }

    private fun personalAllowed(ctx: android.content.Context, chatId: Long): Boolean {
        if (Credentials.personalMedia(ctx)) return true
        val own = TdLib.me?.id ?: return false
        return chatId != own
    }

    private fun isLibraryChat(ctx: android.content.Context, chatId: Long): Boolean {
        val own = TdLib.me?.id ?: return false
        if (chatId == own) return Credentials.personalMedia(ctx)
        return chatId.toString() in Credentials.libraryChats(ctx)
    }

    private fun showLanguageDialog(activity: Activity) {
        val original = Language.code(activity)
        var selected: String? = original
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val en = android.widget.CheckBox(activity).apply { text = "English" }
        val ru = android.widget.CheckBox(activity).apply { text = "Русский" }
        for (box in listOf(en, ru)) {
            box.isFocusable = true
            box.minHeight = (48 * resources.displayMetrics.density).toInt()
            container.addView(box, android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(Language.t("Select language", "Выберите язык"))
            .setView(container)
            .setNegativeButton(Language.t("Cancel", "Отмена"), null)
            .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                val code = selected ?: return@setPositiveButton
                if (code != original) {
                    Language.set(activity, code)
                    activity.intent.putExtra("restore_language_settings", true)
                    activity.recreate()
                }
            }.create()
        fun paint() {
            en.isChecked = selected == "en"
            ru.isChecked = selected == "ru"
            en.isEnabled = selected == null || selected == "en"
            ru.isEnabled = selected == null || selected == "ru"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = selected != null
        }
        en.setOnClickListener { selected = if (selected == "en") null else "en"; paint() }
        ru.setOnClickListener { selected = if (selected == "ru") null else "ru"; paint() }
        dialog.setOnShowListener {
            paint()
            if (selected == "ru") ru.requestFocus() else en.requestFocus()
        }
        dialog.show()
    }

    private fun updatePreviewAction(activity: Activity) {
        val sub = if (Credentials.previewDetails(activity)) Language.t("On — size and duration", "Включено — размер и время") else Language.t("Off", "Выключено")
        if (previewAction.sub != sub) {
            val pos = actionsAdapter.indexOf(previewAction)
            if (pos >= 0) {
                previewAction = previewAction.copy(sub = sub)
                actionsAdapter.replace(pos, previewAction)
            }
        }
    }

    private fun updatePersonalAction(activity: Activity) {
        val sub = if (Credentials.personalMedia(activity)) Language.t("On — Saved Messages", "Включено — Избранное") else Language.t("Off", "Выключено")
        if (personalAction.sub != sub) {
            val pos = actionsAdapter.indexOf(personalAction)
            if (pos >= 0) {
                personalAction = personalAction.copy(sub = sub)
                actionsAdapter.replace(pos, personalAction)
            }
        }
    }

    /** Chat ids pinned from Settings -> Add chats, as Longs. */
    private fun pinnedChatIds(): List<Long> =
        context?.let { Credentials.libraryChats(it).mapNotNull { s -> s.toLongOrNull() } }
            ?: emptyList()

    /**
     * Settings -> Add chats: a searchable multi-select of every chat this
     * session knows (chat list for user sessions, chat cache + local index
     * for bots). Pinned chats sit at the top, the rest follows chat recency;
     * typing in the search box narrows the list live. Titles come from the
     * live cache, falling back to the local index so never-opened chats
     * still read sensibly.
     */
    private fun showLibraryChatsDialog(activity: Activity) {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val isUser = TdLib.ensureMe()
            if (isUser) TdLib.loadChatsBlocking()
            val context = context
            val storedTitles = context
                ?.let { VideoLibrary.chatIds(it).associate { (id, title, _) -> id to title } }
                ?: emptyMap()
            // Newest activity per chat: live last message, else the newest
            // video seen in the local index - recency order for both.
            val recency = context
                ?.let { VideoLibrary.chatIds(it).associate { (id, _, newest) -> id to newest } }
                ?: emptyMap()
            val candidates = (TdLib.chatCache.values.map { it.id } + storedTitles.keys)
                .distinct()
                .filter { it != TdLib.me?.id }
                .map { id ->
                    TdLib.chatCache[id]
                        ?: TdApi.Chat().apply {
                            this.id = id
                            title = storedTitles[id] ?: Language.t("Chat $id", "Чат $id")
                        }
                }
            if (candidates.isEmpty()) {
                activity.runOnUiThread {
                    Toast.makeText(activity, Language.t("No chats seen yet - press Refresh first", "Нет доступных чатов — сначала обновите список"), Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            val pinned = Credentials.libraryChats(activity).toMutableSet()
            // Pinned chats lead (they are the active library), then recency
            val ordered = candidates.sortedWith(
                compareByDescending<TdApi.Chat> { it.id.toString() in pinned }
                    .thenByDescending { it.lastMessage?.date ?: recency[it.id] ?: 0 }
                    .thenBy { it.title.lowercase() },
            )
            activity.runOnUiThread {
                val container = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    val pad = (16 * resources.displayMetrics.density).toInt()
                    setPadding(pad, pad / 2, pad, 0)
                }
                val search = android.widget.EditText(activity).apply {
                    hint = Language.t("Search chats...", "Поиск чатов…")
                    setSingleLine()
                }
                val list = android.widget.ListView(activity).apply {
                    choiceMode = android.widget.AbsListView.CHOICE_MODE_MULTIPLE
                }
                container.addView(
                    search,
                    android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
                container.addView(
                    list,
                    android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    ),
                )

                fun render(query: String) {
                    val filtered = ordered.filter {
                        it.title.lowercase().contains(query.trim().lowercase())
                    }
                    list.tag = filtered
                    list.adapter = android.widget.ArrayAdapter(
                        activity,
                        android.R.layout.simple_list_item_multiple_choice,
                        filtered.map { it.title.ifBlank { Language.t("Chat ${it.id}", "Чат ${it.id}") } },
                    )
                    filtered.indices.forEach { i ->
                        list.setItemChecked(i, filtered[i].id.toString() in pinned)
                    }
                }
                render("")
                search.addTextChangedListener(
                    object : android.text.TextWatcher {
                        override fun beforeTextChanged(
                            s: CharSequence?,
                            start: Int,
                            count: Int,
                            after: Int,
                        ) = Unit

                        override fun onTextChanged(
                            s: CharSequence?,
                            start: Int,
                            before: Int,
                            count: Int,
                        ) = Unit

                        override fun afterTextChanged(s: android.text.Editable?) =
                            render(s?.toString() ?: "")
                    },
                )
                list.setOnItemClickListener { _, _, which, _ ->
                    val filtered = list.tag as? List<TdApi.Chat> ?: return@setOnItemClickListener
                    val chat = filtered.getOrNull(which) ?: return@setOnItemClickListener
                    val id = chat.id.toString()
                    if (id in pinned) pinned.remove(id) else pinned.add(id)
                    list.setItemChecked(which, id in pinned)
                }

                AlertDialog.Builder(activity)
                    .setTitle(Language.t("Library chats", "Каналы и группы"))
                    .setView(container)
                    .setPositiveButton(Language.t("Save", "Сохранить")) { _, _ ->
                        Credentials.setLibraryChats(activity, pinned)
                        refreshRows()
                    }
                    .setNegativeButton(Language.t("Cancel", "Отмена"), null)
                    .show()
            }
        }
    }

    /**
     * Videos per chat.
     * - User session (phone QR): full history + media search filters.
     * - Bot session: TDLib 1.8 forbids history/search for bots, so use the
     *   live-captured messages instead.
     */
    private suspend fun videosFor(chat: TdApi.Chat): List<VideoItem> {
        val context = context ?: return emptyList()
        val scanned = mutableListOf<VideoItem>()
        val isUser = TdLib.sessionIsUser ||
            Credentials.loginMode(context) == Credentials.MODE_USER

        if (isUser) {
            val found = mutableListOf<Pair<TdApi.Message, VideoItem>>()
            runCatching {
                TdLib.send(TdApi.GetChatHistory(chat.id, 0, 0, LIMIT, false))
            }.onSuccess { hist ->
                hist.messages?.forEach {
                    // Sync bookmarks from the other device merge into the
                    // local store here; they are never shown as videos
                    // No remote progress import.
                    VideoMapper.mapMessage(it, chat.title)?.let { v -> found.add(it to v) }
                }
            }

            if (found.size < LIMIT) {
                for (filter in VideoMapper.filters) {
                    runCatching {
                        TdLib.send(
                            TdApi.SearchChatMessages(chat.id, null, "", null, 0L, 0, LIMIT, filter),
                        )
                    }.onSuccess { res ->
                        res.messages?.forEach {
                            VideoMapper.mapMessage(it, chat.title)?.let { v -> found.add(it to v) }
                        }
                    }
                }
            }
            found.forEach { (msg, item) ->
                scanned.add(item)
                VideoLibrary.upsert(context, item, msg.date)
            }
        }

        // Live-captured messages from this session (both modes)
        TdLib.liveMessages[chat.id]?.forEach {
            VideoMapper.mapMessage(it, chat.title)?.let { v ->
                scanned.add(v)
                VideoLibrary.upsert(context, v, it.date)
            }
        }

        // Then the stored index (main source for bots; fast-start for users)
        val seen = scanned.map { it.chatId to it.messageId }.toMutableSet()
        VideoLibrary.chatItems(context, chat.id).forEach { stored ->
            val key = stored.chatId to stored.messageId
            if (!seen.add(key)) return@forEach
            scanned.add(stored)
        }
        // Sorted per Settings -> Sort & view, hidden entries filtered out
        return sortItems(
            scanned
                .distinctBy { it.chatId to it.messageId }
                .filter { !VideoLibrary.isHidden(context, it.chatId, it.messageId) },
        ).take(LIMIT + 40)
    }

    private fun status(activity: Activity, message: String?) {
        activity.runOnUiThread { (activity as? MainActivity)?.setStatus(message) }
    }

    // ---------------------------------------------------------------- search

    /** Current search results (in-memory only - the index stays untouched). */
    private var searchResults: List<VideoItem>? = null
    private var searchQuery: String? = null

    private fun showSearchInput(activity: Activity) {
        val input = android.widget.EditText(activity).apply {
            hint = Language.t("Movie, series, channel file...", "Название видео или файла…")
            setSingleLine()
            setText(searchQuery)
        }
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(Language.t("Search all of Telegram", "Поиск в Telegram"))
                .setMessage(
                    Language.t("Searches every chat, channel and group on this account ", "Поиск во всех чатах, каналах и группах аккаунта ") +
                        Language.t("plus the local library - not just your pinned chats.", "и в локальной библиотеке, а не только в выбранных каналах."),
                )
                .setView(input)
                .setPositiveButton(Language.t("Search", "Поиск")) { _, _ ->
                    runSearch(activity, input.text.toString())
                }
                .setNeutralButton(Language.t("Clear", "Очистить")) { _, _ ->
                    searchResults = null
                    searchQuery = null
                    refreshRows()
                }
                .setNegativeButton(Language.t("Cancel", "Отмена"), null)
                .show()
        }
    }

    /** Local index first (instant), then Telegram's global account search. */
    private fun runSearch(activity: Activity, raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val context = context ?: return@launch
            TdLib.ensureMe()
            val results = LinkedHashMap<Pair<Long, Long>, VideoItem>()
            VideoLibrary.search(context, q).filter { personalAllowed(context, it.chatId) }.forEach { results[it.chatId to it.messageId] = it }
            if (TdLib.sessionIsUser) {
                // Global search covers every chat the account can see,
                // including broadcast channels you never pinned to the TV
                val filters = listOf(
                    TdApi.SearchMessagesFilterVideo(),
                    TdApi.SearchMessagesFilterDocument(),
                )
                for (filter in filters) {
                    runCatching {
                        TdLib.send(TdApi.SearchMessages(null, q, "", 50, filter, null, 0, 0))
                    }.onSuccess { found ->
                        found.messages?.filter { personalAllowed(context, it.chatId) }?.forEach { msg ->
                            val title = TdLib.chatCache[msg.chatId]?.title
                                ?: runCatching {
                                    (TdLib.send(TdApi.GetChat(msg.chatId)) as? TdApi.Chat)?.title
                                }.getOrNull() ?: Language.t("Chat", "Чат")
                            VideoMapper.mapMessage(msg, title)?.let { v ->
                                results.putIfAbsent(v.chatId to v.messageId, v)
                            }
                        }
                    }
                }
            }
            searchQuery = q
            searchResults = results.values.toList()
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                activity?.let { buildRows(it) }
            }
            if (searchResults?.isEmpty() == true) {
                activity.runOnUiThread {
                    Toast.makeText(activity, Language.t("No videos found for \"$q\"", "Видео по запросу \"$q\" не найдены"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- updates

    /** True while the running check was started silently at launch (no toasts). */
    private var silentUpdates = true

    /** The check-for-updates offer/progress dialog, when one is on screen. */
    private var updateDialog: AlertDialog? = null

    /** Tag already offered in a dialog - avoids re-popping it on every emission. */
    private var offeredTag: String? = null

    /** Renders every [UpdateManager.state] change: dialogs, toasts, card subtitle. */
    private fun observeUpdates() {
        viewLifecycleOwner.lifecycleScope.launch {
            UpdateManager.state.collect { st ->
                val activity = activity ?: return@collect
                updateUpdateCard(st)
                when (st.phase) {
                    UpdateManager.Phase.AVAILABLE -> showUpdateOffer(activity, st)

                    UpdateManager.Phase.DOWNLOADING -> showDownloadProgress(activity, st)

                    UpdateManager.Phase.READY -> {
                        dismissUpdateDialog()
                        tryInstall(activity)
                    }

                    UpdateManager.Phase.UP_TO_DATE -> {
                        dismissUpdateDialog()
                        if (!silentUpdates) {
                            Toast.makeText(
                                activity,
                                "You're on the latest version (v${st.tag})",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }

                    UpdateManager.Phase.FAILED -> {
                        dismissUpdateDialog()
                        if (!silentUpdates) {
                            Toast.makeText(
                                activity,
                                "Update check failed - check your connection and try again",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    /** Tap on the "Check for updates" card: resume/advance the current flow. */
    private fun onUpdateCardTap(activity: Activity) {
        silentUpdates = false
        when (UpdateManager.state.value.phase) {
            UpdateManager.Phase.AVAILABLE -> showUpdateOffer(activity, UpdateManager.state.value)
            UpdateManager.Phase.DOWNLOADING ->
                showDownloadProgress(activity, UpdateManager.state.value)

            UpdateManager.Phase.READY -> tryInstall(activity)

            UpdateManager.Phase.CHECKING ->
                Toast.makeText(activity, "Checking for updates...", Toast.LENGTH_SHORT).show()

            else -> UpdateManager.check(activity)
        }
    }

    private fun showUpdateOffer(activity: Activity, st: UpdateManager.UpdateState) {
        if (offeredTag == st.tag && updateDialog?.isShowing == true) return
        offeredTag = st.tag
        updateDialog = AlertDialog.Builder(activity)
            .setTitle("Update available${if (st.prerelease) " (beta)" else ""}")
            .setMessage("TGTV v${st.tag} is ready to install.")
            .setPositiveButton("Download") { _, _ -> UpdateManager.download(activity) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun showDownloadProgress(activity: Activity, st: UpdateManager.UpdateState) {
        val existing = updateDialog
        if (existing != null && existing.isShowing) {
            existing.setTitle("Downloading update")
            existing.setMessage("TGTV v${st.tag} — ${st.progress}%")
            return
        }
        updateDialog = AlertDialog.Builder(activity)
            .setTitle("Downloading update")
            .setMessage("TGTV v${st.tag} — ${st.progress}%")
            .setNegativeButton("Hide", null)
            .show()
    }

    private fun tryInstall(activity: Activity) {
        when (UpdateManager.install(activity)) {
            Updater.InstallResult.NEEDS_PERMISSION ->
                Toast.makeText(
                    activity,
                    "Allow \"Install unknown apps\" for TGTV, then try again",
                    Toast.LENGTH_LONG,
                ).show()

            Updater.InstallResult.FAILED ->
                Toast.makeText(activity, "Could not start the installer - try again", Toast.LENGTH_SHORT)
                    .show()

            else -> Unit
        }
    }

    private fun dismissUpdateDialog() {
        updateDialog?.dismiss()
        updateDialog = null
    }

    /** Live subtitle on the "Check for updates" card as the flow advances. */
    private fun updateUpdateCard(st: UpdateManager.UpdateState) {
        val sub = when (st.phase) {
            UpdateManager.Phase.AVAILABLE ->
                "v${st.tag}${if (st.prerelease) " (beta)" else ""} available"
            UpdateManager.Phase.DOWNLOADING -> "Downloading v${st.tag} — ${st.progress}%"
            UpdateManager.Phase.READY -> "v${st.tag} ready — select to install"
            UpdateManager.Phase.UP_TO_DATE -> "Up to date (v${st.tag})"
            UpdateManager.Phase.FAILED -> "Check failed — select to retry"
            else -> "Install the newest TGTV in-app"
        }
        if (updateAction.sub != sub) {
            val pos = actionsAdapter.indexOf(updateAction)
            if (pos >= 0) {
                updateAction = updateAction.copy(sub = sub)
                actionsAdapter.replace(pos, updateAction)
            }
        }
    }

    /** Beta opt-in dialog, matching the TMDB dialog's on/off pattern. */
    private fun showBetaUpdatesDialog(activity: Activity) {
        val on = Credentials.betaUpdates(activity)
        AlertDialog.Builder(activity)
            .setTitle("Beta updates")
            .setMessage(
                if (on) {
                    "On - beta (pre-release) versions are offered in-app as soon as they publish."
                } else {
                    "Off - only stable versions are offered in-app."
                },
            )
            .setPositiveButton(if (on) "Stable only" else "Include betas") { _, _ ->
                Credentials.setBetaUpdates(activity, !on)
                updateBetaCard(activity)
                UpdateManager.check(activity, !on)
            }
            .setNeutralButton(Language.t("Cancel", "Отмена"), null)
            .show()
    }

    private fun updateBetaCard(activity: Activity) {
        val sub = if (Credentials.betaUpdates(activity)) "On — betas offered too" else "Off — stable versions only"
        if (betaAction.sub != sub) {
            val pos = actionsAdapter.indexOf(betaAction)
            if (pos >= 0) {
                betaAction = betaAction.copy(sub = sub)
                actionsAdapter.replace(pos, betaAction)
            }
        }
    }

    companion object {
        const val LIMIT = 60
        const val ACTION_REFRESH = 1
        const val ACTION_PAIR_VIA_PHONE = 2
        const val ACTION_SIGN_OUT = 3
        const val ACTION_TMDB = 4
        const val ACTION_SUBS = 5
        const val ACTION_ADD_CHATS = 6
        const val ACTION_CHECK_UPDATES = 7
        const val ACTION_BETA_UPDATES = 8
        const val ACTION_SEARCH = 9
        const val ACTION_BACKUP = 10
        const val ACTION_SORT_VIEW = 11
        const val ACTION_APP_ICON = 12
        const val ACTION_REQUESTS = 13
        const val ACTION_LANGUAGE = 14
        const val ACTION_PERSONAL_MEDIA = 15
        const val ACTION_PREVIEW_DETAILS = 16

        /** Set when a Remove happens elsewhere; guarantees a row rebuild. */
        var forceRebuild = false

        /** The silent update check runs once per process, not per fragment. */
        var autoUpdateChecked = false

        /** The cloud-backup restore runs once per process. */
        var cloudRestored = false
    }
}
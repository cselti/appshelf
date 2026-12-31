package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.EdgeBlur
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        /** Открытый экран — чтобы после установки APK обновить список. */
        var current: java.lang.ref.WeakReference<MainActivity>? = null
        /** The APK copies there are (package → file). Here, so that the marks in detailed rows stay when the screen is rotated. */
        private var backups: Map<String, String> = emptyMap()

        internal const val REQ_SAVE = 1
        internal const val REQ_AUTOSAVE = 2
        internal const val REQ_OPEN = 3
        internal const val REQ_LINKS = 4
        internal const val REQ_APK_FOLDER = 5
        internal const val REQ_SETTINGS_SAVE = 6
        internal const val REQ_SETTINGS_OPEN = 7
        internal const val REQ_NOTIFY = 8
        internal const val REQ_EDIT_SAVE = 9
        internal const val REQ_LOCAL_FOLDER = 10
        internal const val REQ_SAVE_SELECTED = 11
        internal const val REQ_PLAY_ACCOUNT = 12
        internal const val REQ_PLAY_APPROVAL = 13
    }

    internal lateinit var prefs: Prefs
    private lateinit var list: ListView
    private lateinit var topBar: View
    private lateinit var topScrim: View
    /** Мягкие края списка: сверху (под панелью) и снизу (у края экрана) — плавное размытие. */
    private lateinit var edges: EdgeBlur
    private lateinit var searchField: EditText
    private lateinit var summary: LinearLayout
    internal lateinit var chipsBox: LinearLayout
    /** All rows of filters: by source, by tag, by favourite, note and rating. */
    private lateinit var chipsScroll: View
    internal lateinit var tagsRow: HorizontalScrollView
    internal lateinit var reviewsRow: HorizontalScrollView

    /** Открыт поиск: сводка и фильтры скрыты, найденное — сразу под строкой поиска. */
    private val searching get() = searchOpen
    private val adapter = Adapter()
    internal val io = Executors.newSingleThreadExecutor()
    internal val main = Handler(Looper.getMainLooper())

    /** Все установленные приложения (null — ещё загружаются). */
    internal var installed: List<AppInfo>? = null
        private set
    private var installedPkgs = emptySet<String>()
    /** Открытый сохранённый список — режим восстановления. */
    internal var restore: Snapshot? = null
        private set
    /** Where the opened list came from (null: unknown) and whether it has edits that are not written there yet. */
    internal var restoreOrigin: ListOrigin? = null
        private set
    internal var restoreDirty = false
        private set
    /** When it was opened: later changes of tags are meant for it too. */
    internal var restoreOpened = 0L
        private set
    private var missingOnly = false
    /** Show system apps of the opened list even if they are hidden otherwise; the setting itself does not change. */
    private var restoreSystem = false
    internal var filter: Source? = null
    /** Filter by tags: apps with at least one of these; works together with [filter]. */
    internal var tagFilter: Set<String> = emptySet()
    /** Also, or only, apps without tags; adds up with [tagFilter]. */
    internal var untagged = false
    /** Filter by rating: apps with one of these; and only apps with a note. */
    internal var rateFilter: Set<Int> = emptySet()
    internal var onlyNotes = false
    /** Only apps marked as favourites. */
    internal var onlyFavorites = false
    /** Filter «Left out»: apps marked as left out of the saved list. */
    internal var onlyLeftOut = false
    /** Выбор нескольких приложений (долгое нажатие на строку): отмеченные пакеты. */
    private val selected = LinkedHashSet<String>()
    /** The selection was started from the menu ≡: it stays while nothing is ticked, until the user ends it. */
    private var selectMode = false
    private val selecting get() = selectMode || selected.isNotEmpty()
    private lateinit var selBar: LinearLayout
    private lateinit var selTitle: TextView
    private lateinit var selAll: TextView
    private lateinit var selHeart: ImageView
    private lateinit var selTags: TextView
    private lateinit var selExclude: TextView
    private lateinit var selHint: TextView
    private lateinit var selRow: LinearLayout
    private lateinit var selRestoreRow: LinearLayout
    private lateinit var selInstall: TextView
    /** Строки, видимые сейчас (для «Все»). */
    private var shownApps: List<AppInfo> = emptyList()

    /** Фильтр «Обновления»: приложения, для которых на GitHub есть версия новее. */
    internal var onlyUpdates = false

    /** Фильтр «APK без ссылки»: приложения из APK-файлов, для которых нет ни своей ссылки, ни ссылки из каталога. */
    internal var noLink = false
    private var query = ""
    /** What is being saved while the system file picker is open: the format and, for a selection, its apps and tag. */
    internal var pendingFormat = Format.JSON
    internal var pendingOnly: Set<String>? = null
    internal var pendingTag: String? = null
    private val labels = HashMap<String, String>()
    private var insetBottom = 0
    private var insetLeft = 0
    private var insetRight = 0

    internal fun dp(v: Float) = Ui.dp(this, v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        Kit.init(this)
        // тема может смениться и без нас: «как в системе» при переключении тёмного режима
        if (!Ui.isCurrent(this, prefs.theme())) Ui.apply(this, prefs.theme())
        setTheme(if (Ui.light) R.style.AppTheme_Light else R.style.AppTheme)
        super.onCreate(savedInstanceState)
        Ui.forgetDialogs()
        restoreState(savedInstanceState)
        // opened from the notification about updates; with a saved state it is an old intent that the system sends again
        if (savedInstanceState == null) showUpdatesFilter(intent)
        buildUi()
        savedInstanceState?.let { HistoryDialog.restore(this, it) }
    }

    // ---------- состояние при пересоздании экрана (поворот, язык, системная тема, нехватка памяти) ----------

    private val stateFile get() = File(cacheDir, "state-restore.json")

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", query)
        outState.putBoolean("searchOpen", searchOpen)
        outState.putString("filter", filter?.name)
        outState.putStringArrayList("tagFilter", ArrayList(tagFilter))
        outState.putBoolean("untagged", untagged)
        outState.putIntegerArrayList("rateFilter", ArrayList(rateFilter))
        outState.putBoolean("onlyNotes", onlyNotes)
        outState.putBoolean("onlyFavorites", onlyFavorites)
        outState.putBoolean("onlyLeftOut", onlyLeftOut)
        outState.putBoolean("noLink", noLink)
        outState.putBoolean("onlyUpdates", onlyUpdates)
        outState.putBoolean("missingOnly", missingOnly)
        outState.putStringArrayList("selected", ArrayList(selected))
        outState.putBoolean("selectMode", selectMode)
        outState.putString("format", pendingFormat.name)
        outState.putString("pendingTag", pendingTag)
        pendingOnly?.let { outState.putStringArrayList("pendingOnly", ArrayList(it)) }
        outState.putBoolean("restoreSystem", restoreSystem)
        outState.putBoolean("settingsWithPass", settingsWithPass)
        localBackupDraft?.let { outState.putBundle("lbDraft", it.toBundle()) }
        HistoryDialog.save(this, outState)
        // открытый сохранённый список слишком велик для Bundle — кладём в файл кэша
        val snap = restore
        if (snap != null) {
            runCatching { stateFile.writeText(ListFile.write(snap, Format.JSON)) }
            outState.putBoolean("restore", true)
            outState.putBoolean("restoreDirty", restoreDirty)
            outState.putLong("restoreOpened", restoreOpened)
            restoreOrigin?.let { outState.putStringArrayList("restoreOrigin", ArrayList(it.encode())) }
            outState.putStringArrayList("queue", ArrayList(queue.map { it.pkg }))
            outState.putInt("qIndex", qIndex)
            outState.putInt("qDone", qDone)
        } else stateFile.delete()
    }

    private fun restoreState(b: Bundle?) {
        if (b == null) { stateFile.delete(); return }
        query = b.getString("query").orEmpty()
        searchOpen = b.getBoolean("searchOpen")
        filter = b.getString("filter")?.let { n -> Source.entries.firstOrNull { it.name == n } }
        tagFilter = b.getStringArrayList("tagFilter").orEmpty().toSet()
        untagged = b.getBoolean("untagged")
        rateFilter = b.getIntegerArrayList("rateFilter").orEmpty().toSet()
        onlyNotes = b.getBoolean("onlyNotes")
        onlyFavorites = b.getBoolean("onlyFavorites")
        onlyLeftOut = b.getBoolean("onlyLeftOut")
        noLink = b.getBoolean("noLink")
        onlyUpdates = b.getBoolean("onlyUpdates")
        missingOnly = b.getBoolean("missingOnly")
        selected.addAll(b.getStringArrayList("selected").orEmpty())
        selectMode = b.getBoolean("selectMode")
        Format.entries.firstOrNull { it.name == b.getString("format") }?.let { pendingFormat = it }
        pendingOnly = b.getStringArrayList("pendingOnly")?.toSet()
        pendingTag = b.getString("pendingTag")
        restoreSystem = b.getBoolean("restoreSystem")
        settingsWithPass = b.getBoolean("settingsWithPass")
        b.getBundle("lbDraft")?.let { localBackupDraft = LocalBackupDialog.Draft.of(it) }
        if (!b.getBoolean("restore")) return
        val snap = runCatching { ListFile.read(stateFile.readText()) }.getOrNull() ?: return
        restore = snap
        restoreDirty = b.getBoolean("restoreDirty")
        restoreOpened = b.getLong("restoreOpened")
        restoreOrigin = ListOrigin.decode(b.getStringArrayList("restoreOrigin"))
        val byPkg = snap.apps.associateBy { it.pkg }
        queue = b.getStringArrayList("queue").orEmpty().mapNotNull { byPkg[it] }
        qIndex = b.getInt("qIndex"); qDone = b.getInt("qDone")
        // что было с установкой, неизвестно: после перечитывания списка queueReturned() сама решит, ставить дальше или спросить
        queueWaiting = queue.isNotEmpty()
        refreshBackups()
    }

    /** Весь экран заново в текущих цветах: при запуске и при смене темы (без пересоздания экрана — без вспышки). */
    internal fun buildUi() {
        setupWindow()
        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list)
        topBar = findViewById(R.id.topBar)
        topScrim = findViewById(R.id.topScrim)
        // вместо простого затемнения — мягкие края: список сам размывается у верхнего и нижнего края
        edges = EdgeBlur.wrap(list, 0f, Ui.withAlpha(Ui.base, 0.55f), Ui.withAlpha(Ui.base, 0.35f))!!
        edges.alwaysTop = true; edges.alwaysBottom = true   // размытие под шапкой и у края — всегда, и до прокрутки
        fab = FabMenu(this, findViewById(R.id.root))
        topScrim.visibility = View.GONE
        searchField = findViewById(R.id.searchField)
        val barFill = Ui.withAlpha(Ui.mix(Ui.base, Ui.surface, 0.6f), 0.9f)
        findViewById<View>(R.id.bar).background = GlassDrawable(this, 32f, barFill)
        topScrim.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.withAlpha(Ui.base, 0.94f), Ui.withAlpha(Ui.base, 0.7f), Ui.withAlpha(Ui.base, 0f)))

        applyThemeToViews()
        setupTopBar()
        buildHeader()
        setupInsets()
        list.adapter = adapter
        list.setOnItemClickListener { parent, view, pos, _ ->
            val r = parent.getItemAtPosition(pos) as? Row ?: return@setOnItemClickListener
            if (selecting) { if (selectable(r.app)) toggleSelected(r.app.pkg); return@setOnItemClickListener }
            Haptics.play(Haptics.Kind.TAP)
            DetailsDialog.show(this, r, sourceText(r.app))
        }
        // долгое нажатие — выбор нескольких приложений (не в режиме восстановления)
        list.setOnItemLongClickListener { parent, _, pos, _ ->
            val r = parent.getItemAtPosition(pos) as? Row ?: return@setOnItemLongClickListener false
            if (!selectable(r.app)) return@setOnItemLongClickListener false
            toggleSelected(r.app.pkg)
            true
        }
        buildSelectionBar()
        // при смене темы и пересоздании: поиск и панель очереди собираем заново из сохранённого состояния
        if (searchOpen) {
            searchInBar(true)
            summary.visibility = View.GONE
            chipsScroll.visibility = View.GONE
            searchField.setText(query)
        }
        if (queue.isNotEmpty()) { buildQueueBar(); showQueueBar(waitingFor = queueWaiting) }
        render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            prefs.updNotify = false
            Toast.makeText(this, R.string.nt_denied, Toast.LENGTH_LONG).show()
        }
    }

    /** Нажали на уведомление «Доступны обновления» — сразу показать фильтр «Обновления». */
    private fun showUpdatesFilter(i: Intent?) {
        if (i?.getBooleanExtra(UpdateNotifier.EXTRA_UPDATES, false) != true) return
        i.removeExtra(UpdateNotifier.EXTRA_UPDATES)
        leaving {
            stopQueue()
            restore = null; restoreOrigin = null; missingOnly = false; clearFilters(); onlyUpdates = true
            forgetSelection()
            if (!::list.isInitialized) return@leaving   // the screen is not built yet
            fab.close()
            showSearch(false)   // also draws the list; a search ignores the filters
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showUpdatesFilter(intent)
    }

    override fun onResume() {
        super.onResume()
        current = java.lang.ref.WeakReference(this)
        UpdateAll.attach(this)
        ApkBackupDialog.attach(this)
        PlayDialog.attach(this)
        // вернулись из настроек с разрешением на установку — продолжаем отложенную установку APK
        ApkInstaller.resume(this)

    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        UpdateAll.detach()
        ApkBackupDialog.detach(this)
        PlayDialog.detach(this)
        FdroidDialog.detach(this)
        HistoryDialog.detach(this)
        io.shutdown()   // фоновый поток этого экрана не должен жить после него
        super.onDestroy()
    }

    /** Приложение установлено — перечитать список (в режиме восстановления может закончиться восстановление). */
    fun onInstalled() { if (!isDestroyed) reload() }

    override fun onStart() {
        super.onStart()
        reload()
        refreshLinks()
        askCatalog()
        // Re-arm scheduled alarms and catch up any missed WebDAV or local backups
        Sync.ensure(this)
        LocalBackup.ensure(this)
        HistoryStore.ensure(this)
    }

    // ---------- окно и панель ----------

    @Suppress("DEPRECATION")
    private fun setupWindow() {
        window.setBackgroundDrawable(if (Ui.aurora) AuroraDrawable() else android.graphics.drawable.ColorDrawable(Ui.base))
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            (if (Ui.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
    }

    /** Цвета из разметки — под текущую тему; в светлой теме значки строки состояния тёмные. */
    private fun applyThemeToViews() {
        if (Build.VERSION.SDK_INT >= 30) {
            val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (Ui.light) light else 0, light)
        }
        val tint = android.content.res.ColorStateList.valueOf(Ui.TEXT)
        for (id in intArrayOf(R.id.btnSearch, R.id.btnMore, R.id.btnSearchClose))
            findViewById<ImageButton>(id).imageTintList = tint
        findViewById<TextView>(R.id.title).setTextColor(Ui.TEXT3)   // подсказка в строке поиска
        searchField.setTextColor(Ui.TEXT)
        searchField.setHintTextColor(Ui.TEXT3)
    }

    @Suppress("DEPRECATION")
    private fun setupInsets() {
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { _, ins ->
            val top: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top; insetBottom = bars.bottom; insetLeft = bars.left; insetRight = bars.right
            } else {
                top = ins.systemWindowInsetTop; insetBottom = ins.systemWindowInsetBottom
                insetLeft = ins.systemWindowInsetLeft; insetRight = ins.systemWindowInsetRight
            }
            topBar.setPadding(dp(12f) + insetLeft, top + dp(8f), dp(12f) + insetRight, 0)
            list.setPadding(insetLeft, list.paddingTop, insetRight, list.paddingBottom)
            fab.place(top, insetRight, insetBottom)
            updateListPadding()
            ins
        }
        // список начинается под плавающей панелью и прокручивается под неё
        topBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateListPadding() }
    }

    private lateinit var fab: FabMenu

    /** Шапка списка (сводка и чипы); отступ под панель — у неё, а не у самого списка. */
    private lateinit var headerBox: LinearLayout

    /** Keep a bar at the bottom clear of the system bars and the camera cutout, in landscape also at the sides. */
    private fun placeBar(bar: View) {
        val lp = bar.layoutParams as android.widget.FrameLayout.LayoutParams
        val gap = dp(12f)
        if (lp.leftMargin == insetLeft + gap && lp.rightMargin == insetRight + gap && lp.bottomMargin == insetBottom + gap) return
        lp.setMargins(insetLeft + gap, 0, insetRight + gap, insetBottom + gap)
        bar.layoutParams = lp
    }

    private fun updateListPadding() {
        if (::selBar.isInitialized) placeBar(selBar)
        if (::qBar.isInitialized) placeBar(qBar)
        // the button is for the usual list: not while restoring, selecting, searching or installing one by one
        fab.update(restore == null && !selecting && !searching && !(::qBar.isInitialized && qBar.visibility == View.VISIBLE))
        // сверху: под панелью — полное размытие, плавный переход — сразу под ней; снизу — плавно к краю экрана
        edges.topBand = topBar.height + dp(48f)
        edges.topRamp = dp(64f)
        edges.bottomBand = insetBottom + dp(64f)
        edges.bottomRamp = 0
        // by size there are no headings: in a search the first row would stand in the blur below the bar
        val top = topBar.height + dp(if (searching && model.order == AppOrder.SIZE) 40f else 10f)
        val bottom = insetBottom + dp(16f) + (if (::selBar.isInitialized && selBar.visibility == View.VISIBLE) selBar.height + dp(12f) else 0) +
            (if (::qBar.isInitialized && qBar.visibility == View.VISIBLE) qBar.height + dp(12f) else 0) +
            (if (fab.visible) dp(72f) else 0)
        // отступ под панель — внутри шапки: ListView при смене своего paddingTop держит первую строку на старом
        // месте, и сводка уезжала под панель при запуске (список с прошлого запуска показывается раньше раскладки)
        if (headerBox.paddingTop != top || list.paddingTop != 0 || list.paddingBottom != bottom) list.post {
            headerBox.setPadding(headerBox.paddingLeft, top, headerBox.paddingRight, headerBox.paddingBottom)
            list.setPadding(list.paddingLeft, 0, list.paddingRight, bottom)
        }
    }

    private fun setupTopBar() {
        // вся панель, кроме кнопки ⋮, — поиск приложений: название, пустое место и лупа (тема — в меню ⋮)
        val openSearch = View.OnClickListener { showSearch(true) }
        findViewById<View>(R.id.bar).apply {
            setOnClickListener(openSearch)
            foreground = Ui.ripple(this@MainActivity, 32f)
        }
        findViewById<TextView>(R.id.title).setOnClickListener(openSearch)
        findViewById<View>(R.id.btnSearch).setOnClickListener(openSearch)
        findViewById<View>(R.id.btnSearchClose).setOnClickListener { showSearch(false) }
        findViewById<View>(R.id.btnMore).setOnClickListener { showMenu(it) }
        // справка по удержанию
        Help.attach(findViewById(R.id.bar), R.string.search_apps, R.string.h_search)
        Help.attach(findViewById(R.id.title), R.string.search_apps, R.string.h_search)
        Help.attach(findViewById(R.id.btnSearch), R.string.search_apps, R.string.h_search)
        Help.attach(findViewById(R.id.btnMore), R.string.more, R.string.h_more)
        // щелчок вибрацией на кнопках панели
        for (id in intArrayOf(R.id.bar, R.id.title, R.id.btnSearch, R.id.btnSearchClose, R.id.btnMore))
            Haptics.onClick(findViewById(id))
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); render() }
        })
    }

    private var searchOpen = false

    /** The top bar is the search field itself: show the input and the cross in it, or the hint and the menu. */
    private fun searchInBar(on: Boolean) {
        for (id in intArrayOf(R.id.searchField, R.id.btnSearchClose)) findViewById<View>(id).visibility = if (on) View.VISIBLE else View.GONE
        for (id in intArrayOf(R.id.title, R.id.btnMore)) findViewById<View>(id).visibility = if (on) View.GONE else View.VISIBLE
    }

    /** Open the search or, if it is open already, only the keyboard for it; false — close it. */
    private fun showSearch(show: Boolean) {
        val was = searchOpen
        searchOpen = show
        val imm = getSystemService(InputMethodManager::class.java)
        /** Сводка и фильтры на время поиска прячутся (сам заголовок списка при этом сжимается до нуля). */
        fun layoutFor(searchOn: Boolean) {
            summary.visibility = if (searchOn) View.GONE else View.VISIBLE
            chipsScroll.visibility = summary.visibility
            render()
            list.setSelection(0)
        }
        if (show) {
            if (!was) { searchInBar(true); layoutFor(true) }
            searchField.requestFocus()
            imm.showSoftInput(searchField, 0)
        } else {
            imm.hideSoftInputFromWindow(searchField.windowToken, 0)
            searchInBar(false)
            searchField.setText("")
            layoutFor(false)
        }
    }

    private fun buildHeader() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerBox = box
        summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Expressive: сводка — «герой» в тональном контейнере акцента, с крупными скруглениями
            background = if (Ui.EXPRESSIVE) Expressive.pill(this@MainActivity, Ui.heroCard, 32f) else GlassDrawable(this@MainActivity, 28f)
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
        }
        box.addView(summary, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(12f); rightMargin = dp(12f); bottomMargin = dp(12f)
        })
        fun chipRow() = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply { setPadding(dp(12f), 0, dp(12f), 0) })
        }
        val sources = chipRow()
        chipsBox = sources.getChildAt(0) as LinearLayout
        tagsRow = chipRow()
        reviewsRow = chipRow()
        chipsScroll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sources)
            for (row in listOf(tagsRow, reviewsRow)) addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        }
        box.addView(chipsScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f) })
        Help.attach(summary, R.string.h_summary_t, R.string.h_summary)
        list.addHeaderView(box, null, false)
    }

    // ---------- данные ----------

    private var onLoaded: (() -> Unit)? = null

    /** Do [then] with the list of apps: now, or, on a screen that has just been made, as soon as the list is there. */
    internal fun whenLoaded(then: () -> Unit) { if (installed != null) then() else onLoaded = then }

    private fun loaded() { onLoaded?.let { onLoaded = null; it() } }

    private fun reload() {
        // первый показ — сразу список с прошлого запуска (сохранять и записывать журнал будем только по свежему)
        if (installed == null) Thread {
            val old = Apps.cached(this) ?: return@Thread
            main.post {
                if (isDestroyed || installed != null) return@post
                installed = old
                installedPkgs = old.mapTo(HashSet()) { it.pkg }
                render()
                loaded()
            }
        }.start()
        io.execute {
            val apps = Apps.load(this, reuse = true)
            Apps.saveCache(this, apps)
            HistoryStore.look(this, apps)
            main.post {
                if (isDestroyed) return@post
                val missingBefore = missingCount()
                installed = apps
                installedPkgs = apps.mapTo(HashSet()) { it.pkg }
                labels.clear()
                Icons.forgetMissing()
                render()
                loaded()
                localBackupOnLaunch()
                // обновления с GitHub (раз в 6 часов на репозиторий) — в фоне
                val app = applicationContext
                Thread { if (Updates.check(app, apps)) main.post { refresh() } }.start()
                // последнее недостающее приложение установлено — предлагаем вернуться к своему списку
                if (queueWaiting) queueReturned()
                else if (missingBefore != null && missingBefore > 0 && missingCount() == 0) restoredDialog()
            }
        }
    }

    // ---------- резервные копии APK ----------

    /** Has this screen asked which copies there are? That may be a request to the server, so only an opened list and detailed rows do it. */
    private var backupsRead = false

    fun backupFor(pkg: String): String? = backups[pkg]

    /** Установленные сейчас приложения (пусто — ещё читаются). */
    fun installedApps(): List<AppInfo> = installed.orEmpty()

    /** Read again which copies there are (in the background) and draw the list again; [done] gets false if that failed: then those known before stay. */
    fun refreshBackups(done: (Boolean) -> Unit = {}) {
        backupsRead = true
        val app = applicationContext
        Thread {
            val b = runCatching { ApkBackup.index(app) }
            main.post { if (!isDestroyed) { backups = b.getOrDefault(backups); render(); done(b.isSuccess) } }
        }.start()
    }

    /** Выбрать папку на телефоне для копий APK. */
    fun pickApkFolder() {
        pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_APK_FOLDER)
    }

    // ---------- установить все недостающие по очереди ----------

    private var queue: List<AppInfo> = emptyList()
    private var qIndex = 0
    private var qDone = 0
    /** Открыли магазин / ссылку и ждём возвращения, чтобы проверить, установилось ли. */
    private var queueWaiting = false
    private lateinit var qBar: LinearLayout
    private lateinit var qTitle: TextView
    private lateinit var qSub: TextView
    private lateinit var qRetry: TextView

    /** Поставить недостающее из открытого списка; [only] — только эти пакеты (отмеченные), иначе всё. */
    private fun startQueue(only: Set<String>? = null) {
        val snap = restore ?: return
        val missing = ListFile.sorted(visible(snap.apps).filter { it.pkg !in installedPkgs && (only == null || it.pkg in only) })
        if (missing.isEmpty()) return
        // сначала показываем план: откуда что поставится, и даём пропустить то, у чего нет источника
        RestorePlanDialog.show(this, missing) { chosen ->
            queue = chosen
            clearSelection()
            if (queue.isEmpty()) return@show
            qIndex = 0; qDone = 0
            if (!::qBar.isInitialized) buildQueueBar()
            openCurrent()
        }
    }

    /** Открыть, откуда ставить текущее: резервная копия, своя ссылка или из каталога, иначе магазин. */
    private fun openCurrent() {
        val a = queue.getOrNull(qIndex) ?: return finishQueue()
        if (a.pkg in installedPkgs) { qIndex++; return openCurrent() }   // уже поставили вручную
        showQueueBar(waitingFor = true)
        queueWaiting = true
        val link = LinkStore.forApp(this, a.pkg).firstOrNull()?.first
        val backup = backupToRestore(a)
        // APK copy (the very version, no network), unless it is outdated → own link or one from the catalog → store
        when {
            backup != null -> ApkInstaller.fromBackup(this, a.pkg, a.label, backup)
            link != null -> LinkStore.open(this, link, a.pkg, a.label)
            else -> Store.open(this, a)
        }
    }

    /** Вернулись в AppShelf (список перечитан): установилось — дальше, нет — предложить «ещё раз» или «пропустить». */
    private fun queueReturned() {
        queueWaiting = false
        val a = queue.getOrNull(qIndex) ?: return finishQueue()
        if (a.pkg in installedPkgs) {
            qDone++; qIndex++
            Haptics.play(Haptics.Kind.SUCCESS)
            if (qIndex >= queue.size) return finishQueue()
            showQueueBar(waitingFor = false, justInstalled = a)
            main.postDelayed({ if (::qBar.isInitialized && qBar.visibility == View.VISIBLE && !queueWaiting) openCurrent() }, 900)
        } else showQueueBar(waitingFor = false, notInstalled = a)
    }

    private fun finishQueue() {
        val total = queue.size
        stopQueue()
        if (total > 0) Toast.makeText(this, getString(R.string.q_done, qDone, total), Toast.LENGTH_LONG).show()
        render()
    }

    private fun stopQueue() {
        queueWaiting = false
        queue = emptyList()
        if (::qBar.isInitialized) { qBar.visibility = View.GONE; updateListPadding() }
    }

    /** Стеклянная панель снизу: «Установка 3 из 31 — Telegram» и «Ещё раз / Пропустить / Стоп». */
    private fun buildQueueBar() {
        val root = findViewById<android.widget.FrameLayout>(R.id.root)
        qBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
            background = GlassDrawable(this@MainActivity, 28f, Ui.withAlpha(Ui.mix(Ui.base, Ui.surface, 0.6f), 0.92f))
            elevation = Ui.dp(this@MainActivity, 8f)
            visibility = View.GONE
            isClickable = true
        }
        qTitle = text(16f, Ui.TEXT, Ui.medium)
        qSub = text(13.5f, Ui.TEXT2).apply { setPadding(0, dp(2f), 0, 0) }
        qBar.addView(qTitle)
        qBar.addView(qSub)
        val row = LinearLayout(this).apply { isBaselineAligned = false }
        fun act(label: String, filled: Boolean, block: () -> Unit) = button(label, filled, onClick = block).also {
            row.addView(it, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { if (row.childCount > 0) leftMargin = dp(8f) })
        }
        qRetry = act(getString(R.string.q_retry), true) { openCurrent() }
        act(getString(R.string.q_skip), false) { qIndex++; openCurrent() }
        act(getString(R.string.q_stop), false) { finishQueue() }
        qBar.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        root.addView(qBar, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        placeBar(qBar)
        qBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateListPadding() }
    }

    private fun showQueueBar(waitingFor: Boolean, justInstalled: AppInfo? = null, notInstalled: AppInfo? = null) {
        val a = queue.getOrNull(qIndex)
        qTitle.text = getString(R.string.q_progress, (qIndex + 1).coerceAtMost(queue.size), queue.size)
        qSub.setTextColor(if (notInstalled != null) Ui.WARN else Ui.TEXT2)
        qSub.text = when {
            justInstalled != null -> getString(R.string.q_installed_next, justInstalled.label, a?.label.orEmpty())
            notInstalled != null -> getString(R.string.q_not_installed, notInstalled.label)
            else -> a?.let { getString(R.string.q_installing, it.label) }.orEmpty()
        }
        qRetry.text = getString(if (notInstalled != null) R.string.q_retry else R.string.q_open)
        if (qBar.visibility != View.VISIBLE) { qBar.visibility = View.VISIBLE; updateListPadding() }
    }

    // ---------- выбор нескольких приложений ----------

    /** Что можно отметить: в обычном списке — любое приложение, в режиме восстановления — только недостающие (их и ставим). */
    private fun selectable(a: AppInfo) = if (restore == null) true else queue.isEmpty() && a.pkg !in installedPkgs

    private fun toggleSelected(pkg: String) {
        if (!selected.remove(pkg)) selected += pkg
        Haptics.play(Haptics.Kind.TICK)
        render()
    }

    /** «Select apps» in the menu ≡: as after a long press on a row, but nothing is ticked yet. */
    internal fun startSelection() {
        if (installed == null) return   // still loading: there is nothing to select
        selectMode = true
        render()
    }

    private fun forgetSelection() { selected.clear(); selectMode = false }

    private fun clearSelection() {
        forgetSelection()
        render()
    }

    /** Стеклянная панель снизу: «Выбрано: N» и действия с отмеченными приложениями. */
    private fun buildSelectionBar() {
        val root = findViewById<android.widget.FrameLayout>(R.id.root)
        selBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
            background = GlassDrawable(this@MainActivity, 28f, Ui.withAlpha(Ui.mix(Ui.base, Ui.surface, 0.6f), 0.92f))
            elevation = Ui.dp(this@MainActivity, 8f)
            visibility = View.GONE
            isClickable = true   // касания не проходят к списку под панелью
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        selTitle = text(16f, Ui.TEXT, Ui.medium).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1   // smaller rather than in two lines, see also Ui.fitText
            setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        head.addView(selTitle, LinearLayout.LayoutParams(0, dp(40f), 1f).apply { rightMargin = dp(4f) })
        selAll = button(getString(R.string.sel_all), false) { selected.addAll(ListFile.markAll(shownApps, prefs.excluded)); render() }
        selTags = button(getString(R.string.tg_title), false) { TagDialogs.pick(this, selected.toSet(), getString(R.string.sel_count, selected.size)) }
        for (b in listOf(selTags, selAll)) b.setPadding(dp(6f), 0, dp(6f), 0)
        selHeart = Heart.button(this) { selected.toSet() }
        head.addView(selHeart, LinearLayout.LayoutParams(dp(44f), dp(36f)).apply { rightMargin = dp(6f) })
        head.addView(selTags, LinearLayout.LayoutParams(dp(72f), dp(36f)).apply { rightMargin = dp(6f) })
        head.addView(selAll, LinearLayout.LayoutParams(dp(56f), dp(36f)).apply { rightMargin = dp(4f) })
        head.addView(TextView(this).apply {
            text = "✕"; textSize = 18f; setTextColor(Ui.TEXT2); gravity = Gravity.CENTER
            background = Ui.ripple(this@MainActivity, 100f)
            setOnClickListener { clearSelection() }
            Haptics.onClick(this)
        }, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        selBar.addView(head)
        selHint = text(14f, Ui.TEXT2).apply { setText(R.string.sel_hint) }
        selBar.addView(selHint)
        val row = LinearLayout(this).apply { isBaselineAligned = false }
        fun act(label: String, filled: Boolean, block: () -> Unit) = button(label, filled, onClick = block).also {
            it.setPadding(dp(4f), 0, dp(4f), 0)   // four in a row: longer labels do not fit with the usual padding and gaps
            row.addView(it, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { if (row.childCount > 0) leftMargin = dp(4f) })
        }
        Help.attach(act(getString(R.string.sv_save), true) { SaveDialog.saveSelected(this) }, R.string.sv_save, R.string.h_sel_save)
        selExclude = act(getString(R.string.sel_exclude), false) {
            val excl = prefs.excluded
            // все отмеченные уже убраны — возвращаем, иначе убираем
            setExcluded(if (selected.all { it in excl }) excl - selected else excl + selected)
        }
        act(getString(R.string.sel_share), false) { shareSelected() }
        act(getString(R.string.sel_uninstall), false) { uninstallSelected() }
        selBar.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        // в режиме восстановления у панели другие действия: отметить все недостающие и поставить отмеченные
        selRestoreRow = LinearLayout(this).apply { isBaselineAligned = false; visibility = View.GONE }
        selRestoreRow.addView(button(getString(R.string.sel_all_missing), false) {
            // those that the filters show
            selected.addAll(shownApps.map { it.pkg }.filter { it !in installedPkgs }); render()
        }, LinearLayout.LayoutParams(0, dp(42f), 1f))
        selInstall = button("", true) { startQueue(only = selected.toSet()) }
        selRestoreRow.addView(selInstall, LinearLayout.LayoutParams(0, dp(42f), 1f).apply { leftMargin = dp(8f) })
        selBar.addView(selRestoreRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        this.selRow = row
        root.addView(selBar, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        placeBar(selBar)
        selBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateListPadding() }
    }

    /** Показать или спрятать панель выбора и обновить её надписи. */
    private fun updateSelectionBar() {
        if (!::selBar.isInitialized) return
        val show = selecting
        if (show) {
            val restoring = restore != null
            val none = selected.isEmpty()
            selHint.visibility = if (none) View.VISIBLE else View.GONE
            selAll.visibility = if (restoring) View.GONE else View.VISIBLE
            selRow.visibility = if (restoring || none) View.GONE else View.VISIBLE
            selTags.visibility = selRow.visibility
            selHeart.visibility = selRow.visibility
            Heart.update(this, selHeart, selected)
            selRestoreRow.visibility = if (restoring) View.VISIBLE else View.GONE
            Ui.fitText(selTitle, getString(R.string.sel_count, selected.size), selected.size.toString())
            selInstall.text = getString(R.string.sel_install, selected.size)
            selExclude.text = getString(if (selected.all { it in prefs.excluded }) R.string.sel_include else R.string.sel_exclude)
        }
        if ((selBar.visibility == View.VISIBLE) != show) {
            selBar.visibility = if (show) View.VISIBLE else View.GONE
            updateListPadding()
        }
    }

    internal fun selectedApps() = installed.orEmpty().filter { it.pkg in selected }

    /** Удалить отмеченные: одно подтверждение здесь, дальше Android спрашивает про каждое по очереди. */
    private fun uninstallSelected() {
        val apps = ListFile.sorted(selectedApps()).filter { !it.system && it.pkg != packageName }
        if (apps.isEmpty()) { Toast.makeText(this, R.string.sel_nothing_to_remove, Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle(resources.getQuantityString(R.plurals.sel_uninstall_title, apps.size, apps.size))
            .setMessage(apps.joinToString(", ") { it.label } + "\n\n" + getString(R.string.sel_uninstall_text))
            .setPositiveButton(R.string.sel_uninstall) { _, _ ->
                Uninstaller.all(this, apps.map { it.pkg to it.label })
                clearSelection()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    private fun memo() = RenderMemo({ Updates.available(this, it) }, { LinkStore.forApp(this, it.pkg).isEmpty() })

    /** Обновить список и сводку (например, после изменения ссылок). */
    fun refresh() { if (!isDestroyed) render() }

    /** В фоне: каталог ссылок (раз в день или [catalogAge]) и свои ссылки с WebDAV; потом — перерисовать. */
    private fun refreshLinks(catalogAge: Long = 24 * 60 * 60 * 1000L, forceDav: Boolean = false) {
        val app = applicationContext
        Thread {
            val a = runCatching { LinkStore.refreshCatalog(app, catalogAge) }.getOrDefault(false)
            val p = Prefs(app)
            val b = if (p.davUrl.isNotEmpty() && (forceDav || p.linksDirty || System.currentTimeMillis() - p.linksSynced > 6 * 60 * 60 * 1000L))
                runCatching { LinkStore.syncDav(app); true }.getOrDefault(false) else false
            if (a || b) main.post { refresh() }
        }.start()
    }

    /** Сколько приложений из открытого списка не установлено; null — список не открыт. */
    private fun missingCount(): Int? = restore?.let { s -> visible(s.apps).count { it.pkg !in installedPkgs } }

    /** Do [then] now, or, if the opened list has unsaved edits, after the user agrees to discard them. */
    private fun leaving(then: () -> Unit) {
        if (!restoreDirty) return then()
        ListEditDialog.leave(this) { restoreDirty = false; then() }
    }

    /** Show the edited list; it is not written anywhere yet. */
    internal fun applyEdit(s: Snapshot) {
        restore = s; restoreDirty = true
        if (missingCount() == 0) missingOnly = false   // the switch is hidden then, and the list would look empty
        render()
    }

    /** The list [s] has been written to [to]; if it was edited again meanwhile, the newer edits are still unsaved. */
    internal fun editSaved(s: Snapshot, to: ListOrigin) {
        if (restore != s) return
        restoreOrigin = to; restoreDirty = false
        renderSummary()
    }

    internal fun clearFilters() { filter = null; tagFilter = emptySet(); untagged = false; rateFilter = emptySet(); onlyNotes = false; onlyFavorites = false; onlyLeftOut = false; noLink = false; onlyUpdates = false }

    /** Is any filter on? */
    internal val filtered get() = filter != null || tagFilter.isNotEmpty() || untagged || rateFilter.isNotEmpty() || onlyNotes || onlyFavorites || onlyLeftOut || noLink || onlyUpdates

    private fun closeRestore() = leaving {
        stopQueue()
        restore = null; restoreOrigin = null; missingOnly = false; clearFilters()
        forgetSelection()
        list.setSelection(0)
        render()
    }

    private var catalogAsking = false

    /** Один раз спросить, нужен ли каталог ссылок: пока ответа нет, приложение не обращается к GitHub. */
    private fun askCatalog() {
        if (prefs.catalogChosen || catalogAsking) return
        catalogAsking = true
        AlertDialog.Builder(this)
            .setTitle(R.string.catalog_ask_title)
            .setMessage(R.string.catalog_ask_text)
            .setPositiveButton(R.string.catalog_ask_yes) { _, _ -> prefs.catalogUrl = LinkStore.DEFAULT_CATALOG; refreshLinks() }
            .setNegativeButton(R.string.catalog_ask_no) { _, _ -> prefs.catalogUrl = "" }
            .setCancelable(false)
            .show().also { Ui.glassDialog(it); it.setOnDismissListener { catalogAsking = false } }
    }

    private fun restoredDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.restored_title)
            .setMessage(getString(R.string.restored_text, current()?.size ?: 0))
            .setPositiveButton(R.string.back_to_mine) { _, _ -> closeRestore() }
            .setNegativeButton(R.string.stay, null)
            .show().also { Ui.glassDialog(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // the search first: it may have been opened to find apps for the selection, and the ticks must stay
        when {
            fab.close() -> {}   // the menu ≡ was open
            searching -> showSearch(false)
            selecting -> clearSelection()
            restore != null -> closeRestore()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** The apps we show: without system ones if they are hidden (for an opened list see [restoreSystem]). */
    internal fun visible(apps: List<AppInfo>) =
        if (prefs.showSystem || (restore != null && restoreSystem)) apps else apps.filter { !it.system }

    internal fun current(): List<AppInfo>? = restore?.apps?.let { visible(it) } ?: installed?.let { visible(it) }

    /** The same as [current], in the chosen order: the sorting is kept, and the filters do not change it. */
    private fun currentSorted(): List<AppInfo>? =
        (restore?.apps ?: installed)?.let { visible(model.sorted(it, prefs.appOrder, prefs.appOrderReversed)) }

    internal val model = ListModel()

    internal fun render() {
        renderSummary()
        val apps = currentSorted() ?: run { adapter.update(emptyList()); renderChips(emptyList(), memo()); return }
        val memo = memo()
        val tags = TagStore.book(this)
        val reviews = ReviewStore.book(this)
        if (ReviewStore.tellDamaged(this)) NoteDialog.damaged(this)
        renderChips(apps, memo)
        val restoring = restore != null
        val excl = prefs.excluded
        var shown = apps
        // при поиске фильтры не видны — ищем среди всех
        if (!searching) {
            filter?.let { f -> shown = shown.filter { it.source == f } }
            shown = shown.filter { tags.matches(it.pkg, tagFilter, untagged) }
            shown = shown.filter { reviews.matches(it.pkg, rateFilter, onlyNotes, onlyFavorites) }
            if (!restoring && onlyLeftOut) shown = shown.filter { it.pkg in excl }
            if (!restoring && noLink) shown = shown.filter { memo.needsLink(it) }
            if (!restoring && onlyUpdates) shown = shown.filter { memo.update(it) != null }
        }
        if (restoring && missingOnly && !searching) shown = shown.filter { it.pkg !in installedPkgs }
        if (query.isNotEmpty()) {
            val q = query.lowercase()
            // ищем и по названию, и по пакету, и по своим заметкам
            shown = shown.filter { model.matches(it, q) { reviews.note(it.pkg) } }
        }
        shownApps = shown
        // отмеченные, которых больше нет, из выбора убираем (в режиме восстановления — которых нет в открытом списке)
        val have = (restore?.apps ?: installed)?.mapTo(HashSet()) { it.pkg }
        if (have != null) selected.retainAll(have)
        updateSelectionBar()
        updateListPadding()
        val items = ArrayList<Any>()
        val style = prefs.rowStyle
        if (style == RowStyle.DETAILED && !backupsRead) refreshBackups()
        val headings = AppSort.headings(shown, model.order, getString(R.string.so_unknown))
        for ((n, a) in shown.withIndex()) {
            headings[n]?.let { items += it }
            val missing = restoring && a.pkg !in installedPkgs
            items += Row(a, sourceText(a), if (style == RowStyle.DETAILED) "" else orderText(a), if (restoring) !missing else null,
                excluded = !restoring && a.pkg in excl, selected = a.pkg in selected,
                update = if (restoring) null else memo.update(a)?.let { Updates.numbers(it.tag).joinToString(".").ifEmpty { it.tag } },
                link = if (missing) LinkStore.forApp(this, a.pkg).firstOrNull()?.let { getString(Links.kind(it.first.url).title) }
                    ?: backupToRestore(a)?.let { getString(R.string.bk_row) } else null,
                note = reviews.note(a.pkg), tags = tags.of(a.pkg), rate = reviews.rate(a.pkg), favorite = reviews.favorite(a.pkg),
                size = if (style == RowStyle.NORMAL && model.order != AppOrder.SIZE) Ui.apkSize(this, a) else "", order = model.order, style = style) { details(a) }
        }
        // Expressive: строки одной буквы — общая группа (первая и последняя — с крупными углами)
        for (i in items.indices) {
            val r = items[i] as? Row ?: continue
            r.groupTop = items.getOrNull(i - 1) !is Row
            r.groupBottom = items.getOrNull(i + 1) !is Row
        }
        if (items.isEmpty()) items += getString(
            if (restoring && missingOnly && query.isEmpty() && !filtered) R.string.all_installed else R.string.nothing_found)
        adapter.update(items)
    }

    /** Установленные приложения, для которых на GitHub есть версия новее с APK: пакет, название, ссылка. */
    private fun updatable(): List<UpdateItem> = ListFile.sorted(installed ?: emptyList()).mapNotNull { a ->
        Updates.available(this, a)?.let { rel ->
            rel.apkUrl?.let { UpdateItem(a.pkg, a.label, it, Ui.versionShort(a.versionName),
                Updates.numbers(rel.tag).joinToString(".").ifEmpty { rel.tag.removePrefix("v") }) }
        }
    }

    /** Перед «Обновить все» — что и до какой версии обновится. */
    private fun confirmUpdates(items: List<UpdateItem>) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24f), dp(4f), dp(24f), 0) }
        for (u in items) box.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40f)
            addView(TextView(this@MainActivity).apply {
                text = u.label; textSize = 15f; setTextColor(Ui.TEXT); maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@MainActivity).apply {
                text = u.from + " → " + u.to; textSize = 14f; typeface = Ui.medium; setTextColor(Ui.primary)
                setPadding(dp(12f), 0, 0, 0)
            })
        })
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.upd_all_confirm, items.size))
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.upd_all_go) { _, _ -> UpdateAll.start(this, items) }
            .setNegativeButton(android.R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /** Источник словами: «Google Play», «APK · через Telegram», название чужого установщика. */
    fun sourceText(a: AppInfo): String = when (a.source) {
        Source.APK -> if (a.initiator.isNotEmpty()) getString(R.string.src_apk_via, label(a.initiator)) else getString(R.string.src_apk)
        Source.OTHER -> if (a.installer == Source.SOME_STORE) getString(R.string.src_other) else label(a.installer)
        else -> getString(a.source.title)
    }

    private fun label(pkg: String) = labels.getOrPut(pkg) { Apps.labelOf(this, pkg) }

    private val dayFmt by lazy { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    private val timeFmt by lazy { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()) }
    fun dateText(ms: Long) = if (ms <= 0) "" else dayFmt.format(Date(ms))

    // ---------- шапка: сводка и фильтры ----------

    private fun text(size: Float, color: Int, face: android.graphics.Typeface = Ui.regular) = TextView(this).apply {
        textSize = size; setTextColor(color); typeface = face; setLineSpacing(0f, 1.1f)
    }

    internal fun button(label: String, filled: Boolean, color: Int = Ui.primary, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = if (Ui.EXPRESSIVE) 15f else 14f
        typeface = Ui.medium
        gravity = Gravity.CENTER
        setPadding(dp(14f), 0, dp(14f), 0)
        // одна строка: если не влезает — шрифт уменьшается, а не переносится и обрезается
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        setTextColor(if (filled) Ui.ON_ACCENT else color)
        background = if (filled) Ui.pill(this@MainActivity, Ui.primary)
        else Ui.pill(this@MainActivity, Ui.withAlpha(Ui.primary, 0.12f), Ui.withAlpha(Ui.primary, 0.35f))
        foreground = Ui.ripple(this@MainActivity, 100f)
        setOnClickListener { onClick() }
        Haptics.onClick(this)
    }

    internal fun renderSummary() {
        summary.removeAllViews()
        val snap = restore
        val apps = current()
        if (apps == null) {
            summary.addView(text(15f, Ui.onHero2).apply { setText(R.string.loading) })
            return
        }
        val n = apps.size
        val big = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        if (snap == null) {
            big.addView(if (Ui.EXPRESSIVE) text(40f, Ui.onPrimaryContainer, Ui.heavy).apply { text = n.toString(); includeFontPadding = false }
                else text(44f, Ui.primary, Ui.bold).apply { text = n.toString() })
            big.addView(text(18f, Ui.onHero2, Ui.medium).apply {
                text = resources.getQuantityString(R.plurals.apps, n)
                setPadding(dp(8f), 0, 0, 0)
            })
            summary.addView(big, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12f) })
            SaveChoice.row(this)?.let { summary.addView(it) }
            val saved = prefs.lastSaved
            val syncInfo = syncLine()
            val localInfo = localBackupLine()
            summary.addView(text(13.5f, if (saved > 0) Ui.onHero2 else Ui.hintText).apply {
                text = if (saved > 0) getString(R.string.saved_at, timeFmt.format(Date(saved)), prefs.lastSavedName)
                else getString(R.string.never_saved)
                if (saved <= 0) {
                    background = GlassDrawable(this@MainActivity, 16f, Ui.hintFill)
                    setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (syncInfo != null || localInfo != null) 6f else 14f) })
            // обновления с GitHub, для которых есть APK, — одной кнопкой
            val upd = updatable()
            if (upd.isNotEmpty()) summary.addView(button(getString(R.string.upd_all, upd.size), true) {
                confirmUpdates(upd)
            }, LinearLayout.LayoutParams(-1, dp(Ui.buttonDp)).apply { bottomMargin = dp(14f) })
            syncInfo?.let { (line, bad) ->
                summary.addView(text(13.5f, if (bad) Ui.heroWarn else Ui.onHero2).apply {
                    text = line
                    setOnClickListener { SyncDialog.show(this@MainActivity) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (localInfo != null) 6f else 14f) })
            }
            localInfo?.let { (line, bad) ->
                summary.addView(text(13.5f, if (bad) Ui.heroWarn else Ui.onHero2).apply {
                    text = line
                    setOnClickListener { LocalBackupDialog.show(this@MainActivity) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14f) })
            }
        } else {
            val missing = apps.count { it.pkg !in installedPkgs }
            summary.addView(text(13f, Ui.primary, Ui.medium).apply { setText(R.string.restore_title) })
            big.addView(text(40f, if (missing > 0) Ui.heroWarn else Ui.OK, Ui.bold).apply { text = missing.toString() })
            big.addView(text(17f, Ui.onHero2, Ui.medium).apply {
                text = getString(R.string.restore_missing, n)
                setPadding(dp(8f), 0, 0, dp(7f))
            })
            summary.addView(big)
            summary.addView(text(13.5f, Ui.onHero2).apply {
                text = listOfNotNull(
                    snap.created.takeIf { it > 0 }?.let { getString(R.string.restore_from, dayFmt.format(Date(it))) },
                    snap.device.takeIf { it.isNotEmpty() },
                ).joinToString(" · ").ifEmpty { getString(R.string.restore_hint) }
                setPadding(0, dp(2f), 0, dp(14f))
            })
            val hidden = snap.apps.size - n
            if (hidden > 0) summary.addView(DialogKit(this).action(getString(R.string.restore_hidden, hidden), Ui.onHero, R.string.show,
                R.string.show_system, R.string.h_restore_hidden) { restoreSystem = true; missingOnly = missingCount() != 0; render() },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f) })
            // без выравнивания по тексту: у кнопки с уменьшенным шрифтом базовая линия ниже, и её бы сдвинуло и обрезало
            if (missing == 0) {
                // всё восстановлено — одна понятная кнопка обратно
                summary.addView(button(getString(R.string.back_to_mine), true) { closeRestore() }, LinearLayout.LayoutParams(-1, dp(Ui.buttonDp)))
                addEditRow()
                return
            }
            // главное — поставить всё недостающее по очереди
            summary.addView(button(getString(R.string.q_start, missing), true) { startQueue() },
                LinearLayout.LayoutParams(-1, dp(Ui.buttonDp)).apply { bottomMargin = dp(10f) })
            val buttons = LinearLayout(this).apply { isBaselineAligned = false }
            buttons.addView(button(getString(if (missingOnly) R.string.show_all else R.string.show_missing), false, Ui.onHero) {
                missingOnly = !missingOnly; render()
            }, LinearLayout.LayoutParams(0, dp(Ui.buttonDp), 1f))
            buttons.addView(button(getString(R.string.close_list), false, Ui.onHero) { closeRestore() },
                LinearLayout.LayoutParams(0, dp(Ui.buttonDp), 1f).apply { leftMargin = dp(10f) })
            summary.addView(buttons)
            addEditRow()
        }
    }

    /** «Edit list» under the other buttons of an opened list; not while its apps are being installed. */
    private fun addEditRow() {
        if (queue.isEmpty()) summary.addView(ListEditDialog.row(this), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
    }

    /** Строка про WebDAV в сводке: ошибка последней отправки или когда следующая; null — расписания нет. */
    fun syncLine(): Pair<String, Boolean>? {
        if (prefs.syncLast > 0 && !prefs.syncOk && prefs.davUrl.isNotEmpty())
            return getString(R.string.dav_line_fail, timeFmt.format(Date(prefs.syncLast)), prefs.syncMsg) to true
        if (prefs.syncPending && Sync.enabled(prefs)) return getString(R.string.dav_line_pending) to false
        val next = prefs.syncNext.takeIf { Sync.enabled(prefs) && it > 0 } ?: return null
        return getString(R.string.dav_line_next, nextFmt.format(Date(next))) to false
    }

    /** Summary line for local backup: last error or next scheduled time; null when idle. */
    fun localBackupLine(): Pair<String, Boolean>? = LocalBackup.statusLine(this, prefs, timeFmt, nextFmt)

    private val nextFmt by lazy { SimpleDateFormat("EEE, d MMM, HH:mm", Locale.getDefault()) }

    fun refreshSummary() { if (!isDestroyed) renderSummary() }

    /** Открыть список (из файла или с сервера) в режиме восстановления; [origin] — where to write its edits. */
    fun showSnapshot(s: Snapshot, origin: ListOrigin? = null) = leaving {
        // ссылки из списка — к своим; и свежий каталог / ссылки с сервера, раз уж настраиваем телефон
        LinkStore.opened(s)
        LinkStore.import(this, s.links)
        if (!ReviewStore.import(this, s.reviews)) NoteDialog.notSaved(this)
        TagDialogs.load(this, s.tags)
        refreshLinks(catalogAge = 60 * 60 * 1000L, forceDav = true)
        refreshBackups()   // для каких недостающих есть резервные копии APK
        restore = s; restoreOrigin = origin; restoreOpened = System.currentTimeMillis()
        forgetSelection()
        restoreSystem = s.apps.all { it.system }   // otherwise a selection of system apps would look empty
        missingOnly = missingCount() != 0
        clearFilters()
        list.setSelection(0)
        render()
    }

    // ---------- сохранение ----------

    internal fun snapshot(): Snapshot? = installed?.let { Apps.snapshot(this, it, prefs) }

    fun isExcluded(pkg: String) = pkg in prefs.excluded

    fun toggleExcluded(pkg: String) {
        val excl = prefs.excluded
        setExcluded(if (pkg in excl) excl - pkg else excl + pkg)
    }

    /** Включить или исключить приложение из сохраняемого списка; файл автосохранения сразу обновляется. */
    fun setExcluded(pkgs: Set<String>) {
        prefs.excluded = pkgs
        render()
        localBackupOnLaunch()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (PlayDialog.result(this, requestCode, resultCode, data)) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            pickCancelled(requestCode)
            return
        }
        handleFileResult(requestCode, uri)
    }

    /** Unsaved LocalBackupDialog state kept across the system SAF file/folder picker round-trip. */
    internal var localBackupDraft: LocalBackupDialog.Draft? = null

    /** Фраза для пароля в файле настроек, пока открыт системный выбор файла; не сохраняется нигде. */
    internal var settingsPassphrase: String? = null
    /** Whether there was such a phrase; unlike the phrase, this survives recreation of the screen. */
    internal var settingsWithPass = false

    // ---------- список ----------

    private inner class Adapter : BaseAdapter() {
        private var items: List<Any> = emptyList()

        fun update(newItems: List<Any>) { items = newItems; notifyDataSetChanged() }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (items[position] is Row) 1 else 0
        override fun isEnabled(position: Int) = items[position] is Row

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = items[position]
            if (item is Row) {
                val v = convertView as? AppItemView ?: AppItemView(this@MainActivity)
                v.row = item
                v.alpha = if (item.excluded) 0.5f else 1f   // не входит в сохраняемый список
                return v
            }
            val v = convertView as? TextView ?: TextView(this@MainActivity).apply {
                textSize = if (Ui.EXPRESSIVE) 22f else 15f
                typeface = if (Ui.EXPRESSIVE) Ui.heavy else Ui.bold
                setTextColor(Ui.primary)
                setPadding(dp(28f), dp(if (Ui.EXPRESSIVE) 18f else 14f), dp(28f), dp(6f))
            }
            v.text = item as String
            return v
        }
    }
}

package com.oledtv.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.oledtv.launcher.databinding.ActivityMainBinding
import com.oledtv.launcher.databinding.ItemAppTileBinding
import com.oledtv.launcher.databinding.ItemConsoleTileBinding
import com.oledtv.launcher.databinding.ItemSettingsRowBinding
import com.oledtv.launcher.databinding.ItemWatchNextTileBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), LocalUploadServer.Listener {

    private enum class Screen { HOME, DRAWER, SETTINGS, IMPORT }

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: LauncherPrefs
    private lateinit var hdmiController: HdmiController
    private lateinit var drawerAdapter: AppDrawerAdapter
    private lateinit var weatherWidget: WeatherWidget

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentScreen = Screen.HOME
    private var installedApps: List<LauncherConfig.InstalledApp> = emptyList()
    private var homeAppEntries: List<AppRepository.HomeAppEntry> = emptyList()
    private var hdmiSources: List<HdmiController.HdmiSource> = emptyList()
    private var watchNextItems: List<WatchNextRepository.WatchNextItem> = emptyList()

    private var auroraBitmap: Bitmap? = null
    private var customPhotoBitmap: Bitmap? = null
    private var lastFocusedAppView: View? = null
    private var lastFocusedHomeView: View? = null

    private var uploadServer: LocalUploadServer? = null
    private var importBusy = false
    private var importDone = false
    private var currentSettingsFocusKey: String? = null

    private val toastHideRunnable = Runnable {
        b.toastView.animate().alpha(0f).setDuration(180).withEndAction {
            b.toastView.visibility = View.GONE
        }.start()
    }

    private val hdmiRefreshRunnable = Runnable {
        executor.execute {
            val sources = hdmiController.getHdmiSources(prefs.hideHdmi2Earc)
            mainHandler.post {
                if (sources != hdmiSources) {
                    hdmiSources = sources
                    renderConsoles()
                    if (currentScreen == Screen.SETTINGS) {
                        rebuildSettingsList(currentSettingsFocusKey)
                    }
                }
            }
        }
    }

    private val importTicker = object : Runnable {
        override fun run() {
            if (currentScreen != Screen.IMPORT || importDone || importBusy) return
            val srv = uploadServer ?: return
            if (srv.isExpired()) {
                b.importView.qrExpiredOverlay.visibility = View.VISIBLE
                b.importView.importSpinner.visibility = View.GONE
                b.importView.importStatus.text = "Code expiré — OK pour en générer un nouveau"
                b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
                b.importView.importMeta.text = ""
                return
            }
            val leftSec = ((srv.expiresAt - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            val min = leftSec / 60
            val sec = leftSec % 60
            b.importView.importMeta.text =
                "Code à usage unique · valable %d:%02d · serveur local, aucune donnée ne quitte le réseau"
                    .format(min, sec)
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateDateText()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        prefs = LauncherPrefs(this)
        hdmiController = HdmiController(this)
        weatherWidget = WeatherWidget(
            prefs = prefs,
            pillContainer = b.weatherPill,
            iconView = b.weatherIcon,
            tempView = b.weatherTemp,
            cityView = b.weatherCity
        )

        setupGear()
        setupDrawer()
        updateDateText()
        applyBackground()
        renderHomeApps()
        renderWatchNext()
        renderConsoles()
        setScreen(Screen.HOME)

        // Affiche immédiatement le cache météo local s'il existe
        prefs.getCachedWeather()?.let { cached ->
            if (cached.queryCity.equals(prefs.weatherCity, ignoreCase = true)) {
                weatherWidget.render(
                    WeatherWidget.WeatherSnapshot(
                        cityLabel = cached.cityLabel,
                        tempC = cached.tempC,
                        weatherCode = cached.weatherCode,
                        isDay = cached.isDay
                    )
                )
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        refreshAllHomeData()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        registerReceiver(clockReceiver, filter)
        hdmiController.startListening(mainHandler) {
            scheduleHdmiRefresh()
        }
        updateDateText()
    }

    override fun onResume() {
        super.onResume()
        refreshAllHomeData()
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(clockReceiver) }
        hdmiController.stopListening()
        mainHandler.removeCallbacks(hdmiRefreshRunnable)
        stopImportServer()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        hdmiController.stopListening()
        stopImportServer()
        executor.shutdownNow()
    }

    private fun scheduleHdmiRefresh() {
        mainHandler.removeCallbacks(hdmiRefreshRunnable)
        mainHandler.postDelayed(hdmiRefreshRunnable, 150L)
    }

    // ---------- Horloge & Date ----------

    private fun updateDateText() {
        val locale = Locale.getDefault()
        val fmt = SimpleDateFormat("EEEE d MMMM", locale)
        val raw = fmt.format(Date())
        b.clockDate.text = raw.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(locale) else it.toString()
        }
    }

    // ---------- Météo (Open-Meteo à l'ouverture, cache 30 min) ----------

    private fun refreshWeather(forceRefresh: Boolean = false, notifyResult: Boolean = false) {
        executor.execute {
            val snapshot = weatherWidget.fetchIfNeeded(forceRefresh = forceRefresh)
            mainHandler.post {
                weatherWidget.render(snapshot)
                if (notifyResult) {
                    if (snapshot != null) {
                        showToast("Météo : ${snapshot.cityLabel} (${Math.round(snapshot.tempC)}°C)")
                    } else {
                        showToast("Ville introuvable ou réseau indisponible")
                    }
                }
            }
        }
    }

    // ---------- Fonds d'écran ----------

    private fun applyBackground() {
        var mode = prefs.bgMode
        if (mode == LauncherPrefs.BG_PHOTO && !prefs.hasCustomPhoto(this)) {
            mode = LauncherPrefs.BG_AURORA
            prefs.bgMode = mode
        }

        when (mode) {
            LauncherPrefs.BG_BLACK -> {
                b.bgImage.setImageDrawable(null)
                b.bgImage.visibility = View.GONE
                b.bgVeil.visibility = View.GONE
            }
            LauncherPrefs.BG_STARS -> {
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                b.bgImage.setImageResource(R.drawable.bg_milky_way)
            }
            LauncherPrefs.BG_PHOTO -> {
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                loadCustomPhotoAsync()
            }
            else -> {
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                val cached = auroraBitmap
                if (cached != null) {
                    b.bgImage.setImageBitmap(cached)
                } else {
                    executor.execute {
                        val bmp = AuroraRenderer.loadOrGenerate(applicationContext)
                        auroraBitmap = bmp
                        mainHandler.post {
                            if (prefs.bgMode == LauncherPrefs.BG_AURORA) {
                                b.bgImage.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadCustomPhotoAsync(forceReload: Boolean = false) {
        val cached = customPhotoBitmap
        if (!forceReload && cached != null && !cached.isRecycled) {
            b.bgImage.setImageBitmap(cached)
            return
        }
        val file = prefs.customPhotoFile(this)
        if (!file.exists()) return
        executor.execute {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
                inSampleSize = 2 // 1920x1080 sur dalle Google TV UI (~4 Mo au lieu de ~16 Mo)
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            mainHandler.post {
                if (bmp != null) {
                    val prev = customPhotoBitmap
                    customPhotoBitmap = bmp
                    if (prefs.bgMode == LauncherPrefs.BG_PHOTO) {
                        b.bgImage.setImageBitmap(bmp)
                    }
                    if (prev != null && prev !== bmp && !prev.isRecycled) {
                        prev.recycle()
                    }
                }
            }
        }
    }

    // ---------- Rangées APPS, REPRENDRE LA LECTURE & SOURCES HDMI ----------

    private fun setupGear() {
        b.btnGear.setOnClickListener { openSettings() }
        b.btnGear.setOnFocusChangeListener { v, hasFocus ->
            v.animate().scaleX(if (hasFocus) 1.05f else 1f).scaleY(if (hasFocus) 1.05f else 1f)
                .setDuration(100).start()
            b.btnGear.setColorFilter(if (hasFocus) Color.BLACK else 0x99F4F5F7.toInt())
            if (hasFocus) {
                lastFocusedHomeView = v
                b.homeSectionsScroll.smoothScrollTo(0, 0)
            }
        }
        b.btnGear.setColorFilter(0x99F4F5F7.toInt())
    }

    private fun refreshAllHomeData() {
        executor.execute {
            val apps = AppRepository.loadInstalledApps(applicationContext)
            val entries = AppRepository.resolveHomeApps(apps)
            val sources = hdmiController.getHdmiSources(prefs.hideHdmi2Earc)
            val watchNext = WatchNextRepository.loadWatchNextPrograms(applicationContext)
            val weather = weatherWidget.fetchIfNeeded(forceRefresh = false)
            mainHandler.post {
                installedApps = apps
                homeAppEntries = entries
                drawerAdapter.submit(apps)
                b.drawerView.drawerCount.text = "${apps.size} applis"
                updateAppLaunchTargets()

                if (watchNext != watchNextItems) {
                    watchNextItems = watchNext
                    renderWatchNext()
                }
                if (sources != hdmiSources) {
                    hdmiSources = sources
                    renderConsoles()
                }
                weatherWidget.render(weather)
            }
        }
    }

    private fun updateAppLaunchTargets() {
        val byKey = homeAppEntries.associateBy { it.spec.key }
        for (i in 0 until b.appsRow.childCount) {
            val child = b.appsRow.getChildAt(i)
            val key = child.tag as? String ?: continue
            val entry = byKey[key] ?: continue
            child.setOnClickListener {
                if (!AppRepository.launchApp(this, entry.packageName)) {
                    showToast("${entry.spec.label} non installée sur la TV")
                }
            }
        }
    }

    private fun renderHomeApps() {
        b.appsRow.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val byKey = homeAppEntries.associateBy { it.spec.key }

        LauncherConfig.CURATED_APPS.forEachIndexed { index, spec ->
            val item = ItemAppTileBinding.inflate(inflater, b.appsRow, false)
            item.tileBox.background = AppDrawerAdapter.createUniformCardDrawable(density)
            item.tileBox.clipToOutline = true
            item.tileLabel.text = spec.label
            if (spec.wordmark != null) {
                item.tileIcon.visibility = View.GONE
                item.tileWordmark.visibility = View.VISIBLE
                item.tileWordmark.text = spec.wordmark
            } else {
                item.tileWordmark.visibility = View.GONE
                item.tileIcon.visibility = View.VISIBLE
                item.tileIcon.setImageResource(spec.iconRes)
                val padH = if (spec.wideIcon) 18 else 28
                val padV = if (spec.wideIcon) 15 else 24
                item.tileIcon.setPadding(
                    (padH * density).toInt(), (padV * density).toInt(),
                    (padH * density).toInt(), (padV * density).toInt()
                )
            }

            item.root.tag = spec.key
            item.root.setOnClickListener {
                val pkg = byKey[spec.key]?.packageName
                if (!AppRepository.launchApp(this, pkg)) {
                    showToast("${spec.label} non installée sur la TV")
                }
            }
            item.root.setOnFocusChangeListener { v, hasFocus ->
                item.tileBox.animate().scaleX(if (hasFocus) 1.05f else 1f)
                    .scaleY(if (hasFocus) 1.05f else 1f).setDuration(100).start()
                item.tileLabel.setTextColor(if (hasFocus) 0xFFF4F5F7.toInt() else 0x8CF4F5F7.toInt())
                if (hasFocus) {
                    lastFocusedAppView = v
                    lastFocusedHomeView = v
                    scrollRowToChild(b.appsScroll, v)
                    scrollSectionIntoView(b.appsSection)
                }
            }
            b.appsRow.addView(item.root)
            if (index == 0 && lastFocusedAppView == null) {
                lastFocusedAppView = item.root
            }
        }

        // Tuile « Toutes les applis » en fin de rangée
        val allTile = ItemAppTileBinding.inflate(inflater, b.appsRow, false)
        allTile.tileBox.setBackgroundResource(R.drawable.bg_tile_all_apps)
        allTile.tileBox.clipToOutline = true
        allTile.tileLabel.setText(R.string.all_apps_label)
        allTile.tileWordmark.visibility = View.GONE
        allTile.tileIcon.visibility = View.VISIBLE
        allTile.tileIcon.setImageResource(R.drawable.ic_all_apps)
        val pad = (28 * density).toInt()
        allTile.tileIcon.setPadding(pad, pad, pad, pad)
        allTile.root.setOnClickListener { openDrawer() }
        allTile.root.setOnFocusChangeListener { v, hasFocus ->
            allTile.tileBox.animate().scaleX(if (hasFocus) 1.05f else 1f)
                .scaleY(if (hasFocus) 1.05f else 1f).setDuration(100).start()
            allTile.tileLabel.setTextColor(if (hasFocus) 0xFFF4F5F7.toInt() else 0x8CF4F5F7.toInt())
            if (hasFocus) {
                lastFocusedAppView = v
                lastFocusedHomeView = v
                scrollRowToChild(b.appsScroll, v)
                scrollSectionIntoView(b.appsSection)
            }
        }
        b.appsRow.addView(allTile.root)
    }

    private fun renderWatchNext() {
        b.watchNextRow.removeAllViews()
        if (watchNextItems.isEmpty()) {
            b.watchNextSection.visibility = View.GONE
            return
        }

        val inflater = LayoutInflater.from(this)
        for (program in watchNextItems) {
            val item = ItemWatchNextTileBinding.inflate(inflater, b.watchNextRow, false)
            item.watchNextBox.clipToOutline = true
            item.watchNextTitle.text = program.title

            if (program.progressPercent in 1..100) {
                item.watchNextProgress.visibility = View.VISIBLE
                item.watchNextProgress.progress = program.progressPercent
            } else {
                item.watchNextProgress.visibility = View.GONE
            }

            val thumbUri = program.thumbnailUri
            item.watchNextThumb.tag = thumbUri
            if (!thumbUri.isNullOrBlank()) {
                executor.execute {
                    val bmp = WatchNextRepository.loadThumbnail(applicationContext, thumbUri)
                    if (bmp != null) {
                        mainHandler.post {
                            if (item.watchNextThumb.tag == thumbUri && !bmp.isRecycled) {
                                item.watchNextThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }

            item.root.setOnClickListener {
                if (!WatchNextRepository.launchItem(this, program)) {
                    showToast("Impossible de reprendre « ${program.title} »")
                }
            }
            item.root.setOnFocusChangeListener { v, hasFocus ->
                item.watchNextBox.animate().scaleX(if (hasFocus) 1.05f else 1f)
                    .scaleY(if (hasFocus) 1.05f else 1f).setDuration(100).start()
                if (hasFocus) {
                    lastFocusedHomeView = v
                    scrollRowToChild(b.watchNextScroll, v)
                    scrollSectionIntoView(b.watchNextSection)
                }
            }
            b.watchNextRow.addView(item.root)
        }
        b.watchNextSection.visibility = View.VISIBLE
    }

    private fun renderConsoles() {
        b.consolesRow.removeAllViews()
        if (hdmiSources.isEmpty()) {
            b.consolesSection.visibility = View.GONE
            return
        }

        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val radius = AppDrawerAdapter.CARD_CORNER_DP * density

        for (source in hdmiSources) {
            val item = ItemConsoleTileBinding.inflate(inflater, b.consolesRow, false)
            item.tileBox.background = source.bg.toDrawable(radius)
            item.tileBox.clipToOutline = true
            item.consoleIcon.setImageResource(source.iconRes)
            item.consoleName.text = source.displayName
            item.consolePort.text = source.portSubtitle
            item.statusDot.setBackgroundResource(
                when (source.state) {
                    HdmiController.HdmiState.CONNECTED -> R.drawable.bg_dot_connected
                    HdmiController.HdmiState.STANDBY -> R.drawable.bg_dot_standby
                    HdmiController.HdmiState.DISCONNECTED -> R.drawable.bg_dot_disconnected
                }
            )
            item.root.tag = source.inputId
            item.root.setOnClickListener {
                if (!hdmiController.switchToHdmi(source)) {
                    showToast("Entrée HDMI ${source.portNumber} indisponible (${source.displayName})")
                }
            }
            item.root.setOnFocusChangeListener { v, hasFocus ->
                item.tileBox.animate().scaleX(if (hasFocus) 1.05f else 1f)
                    .scaleY(if (hasFocus) 1.05f else 1f).setDuration(100).start()
                if (hasFocus) {
                    lastFocusedHomeView = v
                    scrollRowToChild(b.consolesScroll, v)
                    scrollSectionIntoView(b.consolesSection)
                }
            }
            b.consolesRow.addView(item.root)
        }
        b.consolesSection.visibility = View.VISIBLE
    }

    private fun scrollRowToChild(scroll: android.widget.HorizontalScrollView, child: View) {
        scroll.post {
            val edge = (60f * resources.displayMetrics.density).toInt()
            val cur = scroll.scrollX
            val viewW = scroll.width - edge * 2
            val left = child.left - edge
            val right = child.right - edge
            val target = when {
                left < cur -> left
                right > cur + viewW -> right - viewW
                else -> cur
            }
            if (target != cur) {
                scroll.smoothScrollTo(target.coerceAtLeast(0), 0)
            }
        }
    }

    private fun scrollSectionIntoView(section: View) {
        b.homeSectionsScroll.post {
            val pad = (12 * resources.displayMetrics.density).toInt()
            val top = (section.top - pad).coerceAtLeast(0)
            val bottom = section.bottom + pad
            val sy = b.homeSectionsScroll.scrollY
            val h = b.homeSectionsScroll.height
            if (top < sy) {
                b.homeSectionsScroll.smoothScrollTo(0, top)
            } else if (bottom > sy + h) {
                b.homeSectionsScroll.smoothScrollTo(0, (bottom - h).coerceAtLeast(0))
            }
        }
    }

    // ---------- Tiroir : Toutes les applis ----------

    private fun setupDrawer() {
        drawerAdapter = AppDrawerAdapter { app ->
            if (!AppRepository.launchApp(this, app.packageName)) {
                showToast("Impossible de lancer ${app.label}")
            }
        }
        b.drawerView.drawerGrid.layoutManager = GridLayoutManager(this, 5)
        b.drawerView.drawerGrid.adapter = drawerAdapter
    }

    private fun openDrawer() {
        setScreen(Screen.DRAWER)
        b.drawerView.drawerGrid.post {
            b.drawerView.drawerGrid.getChildAt(0)?.requestFocus()
        }
    }

    // ---------- Panneau Paramètres ----------

    private fun openSettings() {
        setScreen(Screen.SETTINGS)
        rebuildSettingsList("bg_${prefs.bgMode}")
    }

    private fun showCityInputDialog() {
        val density = resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padV = (12 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }
        val input = EditText(this).apply {
            setText(prefs.weatherCity)
            setSelection(text.length)
            hint = LauncherPrefs.DEFAULT_WEATHER_CITY
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
        }
        container.addView(input)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Ville météo")
            .setMessage("Saisis le nom de la ville (API Open-Meteo)")
            .setView(container)
            .setPositiveButton("Valider") { _, _ ->
                val entered = input.text?.toString()?.trim().orEmpty()
                if (entered.isNotEmpty()) {
                    prefs.weatherCity = entered
                    rebuildSettingsList("weather_city")
                    refreshWeather(forceRefresh = true, notifyResult = true)
                }
            }
            .setNegativeButton("Annuler", null)
            .create()

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val entered = input.text?.toString()?.trim().orEmpty()
                if (entered.isNotEmpty()) {
                    prefs.weatherCity = entered
                    rebuildSettingsList("weather_city")
                    refreshWeather(forceRefresh = true, notifyResult = true)
                }
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        dialog.show()
    }

    private fun rebuildSettingsList(focusKey: String? = currentSettingsFocusKey) {
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        fun addHeader(title: String) {
            val tv = TextView(this).apply {
                text = title.uppercase(Locale.getDefault())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(0x99F4F5F7.toInt())
                letterSpacing = 0.16f
                typeface = ResourcesCompat.getFont(this@MainActivity, R.font.manrope_semibold)
                setPadding((8 * density).toInt(), (14 * density).toInt(), 0, (6 * density).toInt())
            }
            list.addView(tv)
        }

        fun addBgRow(key: String, label: String, sub: String?, setupPreview: (ImageView) -> Unit) {
            val row = ItemSettingsRowBinding.inflate(inflater, list, false)
            val fullKey = "bg_$key"
            row.rowPreview.visibility = View.VISIBLE
            setupPreview(row.rowPreview)
            row.rowLabel.text = label
            if (sub != null) {
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = sub
            }
            val active = prefs.bgMode == key
            row.rowCheck.visibility = if (active) View.VISIBLE else View.GONE
            bindRowFocus(row, fullKey, isAction = false)
            row.root.setOnClickListener {
                prefs.bgMode = key
                applyBackground()
                rebuildSettingsList(fullKey)
            }
            list.addView(row.root)
        }

        addHeader("Fond d’écran")
        addBgRow(LauncherPrefs.BG_AURORA, "Aurore boréale", "Par défaut · bleu nuit et violet, grain subtil") { iv ->
            val cached = auroraBitmap
            if (cached != null) iv.setImageBitmap(cached)
            else iv.setImageDrawable(
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xFF18348C.toInt(), 0xFF4E1C8C.toInt(), 0xFF05050B.toInt())
                )
            )
        }
        addBgRow(LauncherPrefs.BG_BLACK, "Noir OLED pur", "Pixels éteints · #000000") { iv ->
            iv.setBackgroundColor(Color.BLACK)
        }
        addBgRow(LauncherPrefs.BG_STARS, "Espace étoilé", null) { iv ->
            iv.setImageResource(R.drawable.bg_milky_way)
        }
        if (prefs.hasCustomPhoto(this)) {
            addBgRow(LauncherPrefs.BG_PHOTO, "Photo importée", "3840×2160") { iv ->
                val bmp = customPhotoBitmap
                if (bmp != null && !bmp.isRecycled) iv.setImageBitmap(bmp)
                else iv.setBackgroundColor(0xFF252730.toInt())
            }
        }

        // Bouton Importer via QR code
        val importRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        importRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        importRow.rowPreview.visibility = View.VISIBLE
        importRow.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        importRow.rowPreview.setBackgroundColor(0x40818CF8)
        val p = (3 * density).toInt()
        importRow.rowPreview.setPadding(p, p, p, p)
        importRow.rowPreview.setImageResource(R.drawable.ic_phone_upload)
        importRow.rowLabel.text = "Importer une photo depuis mon téléphone"
        importRow.rowSub.visibility = View.VISIBLE
        importRow.rowSub.text = "QR code · Wi-Fi local, aucun cloud"
        bindRowFocus(importRow, "import", isAction = true)
        importRow.root.setOnClickListener { openImportModal() }
        list.addView(importRow.root)

        // Section Météo
        addHeader("Météo")
        val cityRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        cityRow.rowLabel.text = "Ville"
        cityRow.rowSub.visibility = View.VISIBLE
        cityRow.rowSub.text = "OK pour saisir · ◀ ▶ villes rapides"
        cityRow.rowArrowLeft.visibility = View.VISIBLE
        cityRow.rowValue.visibility = View.VISIBLE
        cityRow.rowArrowRight.visibility = View.VISIBLE
        cityRow.rowValue.text = prefs.weatherCity
        val cycleCity = { delta: Int ->
            val presets = WeatherWidget.PRESET_CITIES
            val idx = presets.indexOfFirst { it.equals(prefs.weatherCity, ignoreCase = true) }
            val nextIdx = if (idx < 0) 0 else (idx + delta + presets.size) % presets.size
            prefs.weatherCity = presets[nextIdx]
            rebuildSettingsList("weather_city")
            refreshWeather(forceRefresh = true)
        }
        cityRow.root.setOnClickListener { showCityInputDialog() }
        cityRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    cycleCity(-1)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycleCity(1)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(cityRow, "weather_city", isAction = false)
        list.addView(cityRow.root)

        // Section Sources HDMI dynamiques (HDMI-CEC)
        addHeader("Sources HDMI (CEC)")
        val earcRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        earcRow.rowLabel.text = "Masquer HDMI 2 (eARC)"
        earcRow.rowSub.visibility = View.VISIBLE
        earcRow.rowSub.text = "Barre de son audio uniquement"
        earcRow.rowValue.visibility = View.VISIBLE
        earcRow.rowValue.text = if (prefs.hideHdmi2Earc) "Masqué" else "Affiché"
        earcRow.rowCheck.visibility = if (prefs.hideHdmi2Earc) View.VISIBLE else View.GONE
        bindRowFocus(earcRow, "hdmi_hide_earc", isAction = false)
        earcRow.root.setOnClickListener {
            prefs.hideHdmi2Earc = !prefs.hideHdmi2Earc
            scheduleHdmiRefresh()
            rebuildSettingsList("hdmi_hide_earc")
        }
        list.addView(earcRow.root)

        if (hdmiSources.isNotEmpty()) {
            for (src in hdmiSources) {
                val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                val rowKey = "hdmi_src_${src.portNumber}"
                row.rowPreview.visibility = View.VISIBLE
                row.rowPreview.background = src.bg.toDrawable(4f * density)
                row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
                val cp = (3 * density).toInt()
                row.rowPreview.setPadding(cp, cp, cp, cp)
                row.rowPreview.setImageResource(src.iconRes)
                row.rowLabel.text = src.displayName
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = src.portSubtitle
                bindRowFocus(row, rowKey, isAction = false)
                row.root.setOnClickListener {
                    setScreen(Screen.HOME)
                    if (!hdmiController.switchToHdmi(src)) {
                        showToast("Entrée HDMI ${src.portNumber} indisponible")
                    }
                }
                list.addView(row.root)
            }
        }

        addHeader("Système")
        val allRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        allRow.rowLabel.text = "Toutes les applications"
        bindRowFocus(allRow, "sys_all", isAction = false)
        allRow.root.setOnClickListener { openDrawer() }
        list.addView(allRow.root)

        val tvSettingsRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        tvSettingsRow.rowLabel.text = "Paramètres Android TV"
        tvSettingsRow.rowValue.visibility = View.VISIBLE
        tvSettingsRow.rowValue.text = "Google TV"
        bindRowFocus(tvSettingsRow, "sys_android", isAction = false)
        tvSettingsRow.root.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                .onFailure { showToast("Paramètres système indisponibles") }
        }
        list.addView(tvSettingsRow.root)

        list.post {
            var target: View? = null
            for (i in 0 until list.childCount) {
                val v = list.getChildAt(i)
                if (v.tag == focusKey) {
                    target = v
                    break
                }
            }
            if (target == null) {
                for (i in 0 until list.childCount) {
                    val v = list.getChildAt(i)
                    if (v.isFocusable) {
                        target = v
                        break
                    }
                }
            }
            target?.requestFocus()
        }
    }

    private fun bindRowFocus(row: ItemSettingsRowBinding, key: String, isAction: Boolean) {
        row.root.tag = key
        row.root.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                currentSettingsFocusKey = key
                b.settingsView.settingsScroll.post {
                    val pad = (24 * resources.displayMetrics.density).toInt()
                    val top = row.root.top - pad
                    val bottom = row.root.bottom + pad
                    val sy = b.settingsView.settingsScroll.scrollY
                    val h = b.settingsView.settingsScroll.height
                    if (top < sy) b.settingsView.settingsScroll.smoothScrollTo(0, top.coerceAtLeast(0))
                    else if (bottom > sy + h) b.settingsView.settingsScroll.smoothScrollTo(0, bottom - h)
                }
            }
            row.rowLabel.setTextColor(if (hasFocus) Color.BLACK else 0xD9F4F5F7.toInt())
            row.rowSub.setTextColor(if (hasFocus) 0x99000000.toInt() else 0x99F4F5F7.toInt())
            row.rowValue.setTextColor(if (hasFocus) 0x99000000.toInt() else 0x99F4F5F7.toInt())
            row.rowArrowLeft.setTextColor(if (hasFocus) 0x99000000.toInt() else 0x8CF4F5F7.toInt())
            row.rowArrowRight.setTextColor(if (hasFocus) 0x99000000.toInt() else 0x8CF4F5F7.toInt())
            row.rowCheck.setTextColor(if (hasFocus) Color.BLACK else 0xFF4ADE80.toInt())
            if (isAction) {
                row.rowPreview.setBackgroundColor(if (hasFocus) 0xFF1E1B4B.toInt() else 0x40818CF8)
            }
        }
    }

    // ---------- Modale d'import QR code + Upscaling 4K ----------

    private fun openImportModal() {
        setScreen(Screen.IMPORT)
        startImportSession()
    }

    private fun startImportSession() {
        if (importBusy) return
        importDone = false
        mainHandler.removeCallbacks(importTicker)
        b.importView.qrExpiredOverlay.visibility = View.GONE
        b.importView.importProgress.progress = 0
        b.importView.importMeta.text = ""
        b.importView.importUrl.text = ""
        b.importView.importSpinner.visibility = View.VISIBLE
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = "Démarrage du serveur local…"

        val ip = LocalUploadServer.findLocalIpAddress()
        if (ip == null) {
            b.importView.importSpinner.visibility = View.GONE
            b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
            b.importView.importStatus.text = "Aucun réseau Wi-Fi / Ethernet détecté"
            return
        }

        val srv = uploadServer ?: runCatching {
            LocalUploadServer.startOnAvailablePort(applicationContext, this)
        }.getOrElse {
            b.importView.importSpinner.visibility = View.GONE
            b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
            b.importView.importStatus.text = "Erreur serveur local : ${it.message}"
            return
        }
        uploadServer = srv

        val token = srv.issueNewToken()
        val url = "http://$ip:${srv.listeningPort}/u/$token"
        val qrBmp = QrEncoder.toBitmap(QrEncoder.encode(url, QrEncoder.EccLevel.M), 420)
        b.importView.qrImage.setImageBitmap(qrBmp)
        b.importView.importUrl.text = url
        b.importView.importStatus.text = "En attente du téléphone…"
        mainHandler.post(importTicker)
    }

    private fun stopImportServer() {
        mainHandler.removeCallbacks(importTicker)
        runCatching { uploadServer?.stop() }
        uploadServer = null
    }

    override fun onPageOpened() {
        if (currentScreen != Screen.IMPORT || importBusy || importDone) return
        b.importView.importStatus.text = "Téléphone connecté — choisis une photo"
    }

    override fun onUploadProgress(progress: Float) {
        if (currentScreen != Screen.IMPORT) return
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        b.importView.importStatus.text = "Réception… $pct %"
        b.importView.importProgress.progress = pct
    }

    override fun onUploadReceived(tempFile: File) {
        if (currentScreen != Screen.IMPORT) {
            tempFile.delete()
            return
        }
        importBusy = true
        importDone = true
        mainHandler.removeCallbacks(importTicker)
        b.importView.importProgress.progress = 100
        b.importView.importSpinner.visibility = View.VISIBLE
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = "Upscaling 4K (Lanczos3 + netteté)…"
        b.importView.importMeta.text = ""

        val destFile = prefs.customPhotoFile(this)
        executor.execute {
            val result = runCatching { Upscaler4K.processTo4K(tempFile, destFile) }
            tempFile.delete()
            mainHandler.post {
                importBusy = false
                result.onSuccess { res ->
                    prefs.bgMode = LauncherPrefs.BG_PHOTO
                    loadCustomPhotoAsync(forceReload = true)
                    b.bgImage.visibility = View.VISIBLE
                    b.bgVeil.visibility = View.VISIBLE
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
                    b.importView.importStatus.text = "Fond d’écran appliqué ✓"
                    val modeText = if (res.upscaled) {
                        "Lanczos3 + netteté"
                    } else {
                        "déjà ≥ 4K, simple réduction"
                    }
                    val sec = "%.1f".format(res.durationMs / 1000.0)
                    b.importView.importMeta.text =
                        "${res.origW}×${res.origH} → recadré ${res.cropW}×${res.cropH} → 3840×2160 · $modeText ($sec s)"
                    mainHandler.postDelayed({
                        if (currentScreen == Screen.IMPORT) {
                            closeImportToSettings()
                        }
                    }, 3500L)
                }.onFailure { err ->
                    importDone = false
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
                    b.importView.importStatus.text = "Image illisible (${err.message ?: "format"}) — OK pour réessayer"
                }
            }
        }
    }

    override fun onUploadError(message: String) {
        if (currentScreen != Screen.IMPORT) return
        b.importView.importSpinner.visibility = View.GONE
        b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
        b.importView.importStatus.text = "$message — OK pour réessayer"
    }

    private fun closeImportToSettings() {
        stopImportServer()
        setScreen(Screen.SETTINGS)
        val key = if (prefs.bgMode == LauncherPrefs.BG_PHOTO) "bg_${LauncherPrefs.BG_PHOTO}" else "import"
        rebuildSettingsList(key)
    }

    // ---------- Navigation, états & raccourcis ----------

    private fun setScreen(screen: Screen) {
        currentScreen = screen
        b.drawerView.drawerRoot.visibility = if (screen == Screen.DRAWER) View.VISIBLE else View.GONE
        b.settingsView.settingsRoot.visibility = if (screen == Screen.SETTINGS) View.VISIBLE else View.GONE
        b.importView.importRoot.visibility = if (screen == Screen.IMPORT) View.VISIBLE else View.GONE

        b.homeContainer.descendantFocusability = if (screen == Screen.HOME) {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }

        if (screen == Screen.IMPORT) {
            b.importView.importRoot.requestFocus()
        }

        when (screen) {
            Screen.HOME -> {
                updateHints(listOf("OK" to "Ouvrir", "▲" to "Paramètres"))
                val target = lastFocusedHomeView ?: lastFocusedAppView ?: b.appsRow.getChildAt(0)
                target?.post { target.requestFocus() }
            }
            Screen.DRAWER -> updateHints(listOf("OK" to "Ouvrir", "Back" to "Accueil"))
            Screen.SETTINGS -> updateHints(listOf("OK" to "Choisir", "◀ ▶" to "Ville", "Back" to "Fermer"))
            Screen.IMPORT -> updateHints(listOf("OK" to "Nouveau code", "Back" to "Fermer"))
        }
    }

    private fun handleBack() {
        when (currentScreen) {
            Screen.IMPORT -> closeImportToSettings()
            Screen.SETTINGS -> setScreen(Screen.HOME)
            Screen.DRAWER -> setScreen(Screen.HOME)
            Screen.HOME -> Unit // Le launcher est la racine : Back ne fait rien
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (currentScreen == Screen.IMPORT) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        startImportSession()
                        return true
                    }
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        handleBack()
                        return true
                    }
                }
                return true
            }
            if (currentScreen == Screen.HOME && b.btnGear.isFocused && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                (lastFocusedAppView ?: b.appsRow.getChildAt(0))?.requestFocus()
                return true
            }
            if (currentScreen == Screen.SETTINGS && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                val tag = currentFocus?.tag as? String
                if (tag != "weather_city") {
                    handleBack()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun updateHints(items: List<Pair<String, String>>) {
        val bar = b.hintsBar
        bar.removeAllViews()
        val density = resources.displayMetrics.density
        val fontMedium = ResourcesCompat.getFont(this, R.font.manrope_medium)
        val fontSemi = ResourcesCompat.getFont(this, R.font.manrope_semibold)

        for ((keyLabel, descLabel) in items) {
            val group = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (20 * density).toInt()
                }
            }
            val keyView = TextView(this).apply {
                text = keyLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(0xFFE6E8EE.toInt())
                typeface = fontSemi
                setBackgroundResource(R.drawable.bg_hint_key)
                setPadding(
                    (6 * density).toInt(), (2 * density).toInt(),
                    (6 * density).toInt(), (2 * density).toInt()
                )
            }
            val descView = TextView(this).apply {
                text = descLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(0xFFB3B8C3.toInt())
                typeface = fontMedium
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (6 * density).toInt()
                }
            }
            group.addView(keyView)
            group.addView(descView)
            bar.addView(group)
        }
    }

    private fun showToast(message: String) {
        mainHandler.removeCallbacks(toastHideRunnable)
        b.toastView.text = message
        b.toastView.visibility = View.VISIBLE
        b.toastView.animate().alpha(1f).setDuration(160).start()
        mainHandler.postDelayed(toastHideRunnable, 3000L)
    }
}

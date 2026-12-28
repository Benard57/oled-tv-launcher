package com.oledtv.launcher

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.oledtv.launcher.databinding.ActivityMainBinding
import com.oledtv.launcher.databinding.ItemAppTileBinding
import com.oledtv.launcher.databinding.ItemConsoleTileBinding
import com.oledtv.launcher.databinding.ItemSettingsCategoryBinding
import com.oledtv.launcher.databinding.ItemSettingsGroupRowBinding
import com.oledtv.launcher.databinding.ItemSettingsRowBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), LocalUploadServer.Listener {

    private enum class Screen { HOME, DRAWER, SEARCH, SETTINGS, IMPORT, ONBOARDING }

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: LauncherPrefs
    private lateinit var hdmiController: HdmiController
    private lateinit var weatherController: WeatherController
    private lateinit var tvHealthMonitor: TvHealthMonitor
    private lateinit var oledProtection: OledProtectionController
    private lateinit var ambientMusic: AmbientMusicController
    private lateinit var spotifyController: SpotifyController
    private lateinit var slideshowController: SlideshowController
    private lateinit var drawerAdapter: AppDrawerAdapter
    private lateinit var searchAdapter: SearchResultsAdapter

    private val executor = Executors.newSingleThreadExecutor()
    private val weatherExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentScreen = Screen.HOME
    private var installedApps: List<LauncherConfig.InstalledApp> = emptyList()
    private var homeAppEntries: List<AppRepository.HomeAppEntry> = emptyList()
    private val homeVisualCache = LinkedHashMap<String, AppRepository.AppVisual>()
    private val pendingHomeVisualLoads = HashSet<String>()
    private var searchReturnFocusView: View? = null
    private var hdmiStates: Map<Int, HdmiController.HdmiPortState> = emptyMap()

    private var auroraBitmap: Bitmap? = null
    private var auroraLoadGen = 0
    private var staticBgBitmap: Bitmap? = null
    private var staticBgMode: String? = null
    private var staticBgLoadGen = 0
    private var qrBitmap: Bitmap? = null
    private var lastWeatherReading: WeatherController.WeatherReading? = null
    private var welcomePlaying = false
    private var welcomeOnFinished: (() -> Unit)? = null
    private var demoVideoPlaying = false
    private var demoVideoIsFirstBoot = false
    private var demoSkipConsumedKeyCode: Int? = null
    private var wasStopped = false
    private var isLightHeader = false
    private var isLightWeatherHeader = false
    private var pureModeConsumedKeyCode: Int? = null
    private var lastFocusedAppView: View? = null
    private var lastFocusedHomeView: View? = null
    private var rebuildingHomeApps = false

    private var pendingSettingsScrollRunnable: Runnable? = null
    private var activityResumed = false
    private var lastDpadNavTimeMs = 0L
    private var lastDpadDirection = 0

    private var weatherSearchQuery = ""
    private var weatherSearchInProgress = false
    private var weatherSearchError = false
    private var weatherSearchResults: List<WeatherGeocoder.CityMatch> = emptyList()

    // Assistant de premier démarrage (Onboarding 4 étapes)
    private var onboardingStep = 0
    private var onboardingWeatherQuery = ""
    private var onboardingWeatherBusy = false
    private var onboardingWeatherResults: List<WeatherGeocoder.CityMatch> = emptyList()

    // Vérificateur OTA à la demande (GitHub Releases)
    private var otaChecking = false
    private var otaDownloading = false
    private var otaDownloadPercent = 0
    private var otaStatusText: String? = null
    private var otaAvailableRelease: OtaReleaseInfo? = null
    private var otaDownloadedApk: File? = null

    private var uploadServer: LocalUploadServer? = null
    private var importBusy = false
    private var importReturnScreen = Screen.SETTINGS
    private var importReturnCategory = SettingsCategory.SLIDESHOW
    private var importReturnSubpage = SettingsSubpage.NONE
    private var importReturnFocusKey = "import"
    private var importInitialTab: String? = null
    private var currentSettingsFocusKey: String? = null
    private var settingsCategory = SettingsCategory.APPEARANCE
    private var settingsSubpage = SettingsSubpage.NONE
    private var settingsFocusZone = SettingsFocusZone.SIDEBAR
    private var settingsReturnRowKey: String? = null
    private var suppressSidebarFocusChanges = false
    private var currentSettingsStyle = SettingsVisualStyle.LIQUID_GLASS
    private val settingsSidebarItems = LinkedHashMap<SettingsCategory, ItemSettingsCategoryBinding>()
    private var audioScanInProgress = false
    private var scannedAudioCandidates: List<AmbientMusicController.LocalAudioCandidate> = emptyList()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkCallbackRegistered = false

    private val audioDocumentPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            importCustomAudioAsync(uri = uri)
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Même si la permission globale est refusée, on ouvre le sélecteur pour le dossier du launcher
        openTvAudioPickerSubmenu()
    }

    private val healthRefreshRunnable = object : Runnable {
        override fun run() {
            if (activityResumed && currentScreen == Screen.SETTINGS && settingsSubpage == SettingsSubpage.TV_HEALTH) {
                updateTvHealthRowsInPlace()
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }
    private var healthRamRowRef: ItemSettingsGroupRowBinding? = null
    private var healthFpsRowRef: ItemSettingsGroupRowBinding? = null
    private var healthGpuRowRef: ItemSettingsGroupRowBinding? = null
    private var healthOledRowRef: ItemSettingsGroupRowBinding? = null

    private val toastHideRunnable = Runnable {
        b.toastView.animate().alpha(0f).setDuration(180).withEndAction {
            b.toastView.visibility = View.GONE
        }.start()
    }

    private val calmPerfCalibrateRunnable = Runnable {
        if (activityResumed && !welcomePlaying && !demoVideoPlaying && currentScreen == Screen.HOME) {
            DevicePerfProbe.calibrateIfNeeded(applicationContext, prefs, executor) {
                mainHandler.post { applySeasonalOverlay() }
            }
        }
    }

    private val importTicker = object : Runnable {
        override fun run() {
            if (currentScreen != Screen.IMPORT || importBusy) return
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
                "Serveur local actif (%d:%02d) · arrêté immédiatement à la fermeture · zéro cloud"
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
        prefs.syncPendingFirstBootDemoForVersion(BuildConfig.VERSION_CODE)
        hdmiController = HdmiController(this)
        weatherController = WeatherController(this, prefs)
        tvHealthMonitor = TvHealthMonitor(this)
        ambientMusic = AmbientMusicController(this, prefs)
        spotifyController = SpotifyController(this, prefs).apply {
            onPlaybackUpdated = { state -> onSpotifyPlaybackUpdated(state) }
            onAuthChanged = { connected -> onSpotifyAuthChanged(connected) }
        }
        slideshowController = SlideshowController(
            context = this,
            prefs = prefs,
            bgImage = b.bgImage,
            bgImageNext = b.bgImageNext,
            mainHandler = mainHandler,
            executor = executor
        ).apply {
            onHeaderLuminanceChanged = { lum ->
                applyHeaderReadability(
                    isLightLeft = WallpaperReadabilityMath.isLightSurface(lum.topLeft),
                    isLightRight = WallpaperReadabilityMath.isLightWeatherSurface(lum.topRight)
                )
            }
        }
        oledProtection = OledProtectionController(
            handler = mainHandler,
            density = resources.displayMetrics.density,
            bgImage = b.bgImage,
            bgImageNext = b.bgImageNext,
            bgVeil = b.bgVeil,
            ambientBreathing = b.ambientBreathing,
            oledDimVeil = b.oledDimVeil,
            homeContainer = b.homeContainer,
            clockBlock = b.clockBlock,
            weatherContainer = b.weatherContainer,
            btnGear = b.btnGear,
            appsSection = b.appsSection,
            consolesSection = b.consolesSection,
            hintsBar = b.hintsBar,
            seasonalOverlay = b.seasonalOverlay,
            onPureModeChanged = { active -> onPureWallpaperModeChanged(active) }
        )
        b.seasonalOverlay.setTileSources(b.homeContainer, b.appsRow, b.consolesRow)
        UiMotion.reducedMotion = prefs.performanceMode
        if (!FlavorConfig.ENABLE_OLED_FEATURES) {
            b.ambientBreathing.visibility = View.GONE
            b.ambientBreathing.setBreathingEnabled(false)
            b.oledDimVeil.visibility = View.GONE
        }
        oledProtection.setProtectionEnabled(FlavorConfig.ENABLE_OLED_FEATURES && prefs.oledProtectionEnabled)
        oledProtection.setPerformanceMode(prefs.performanceMode)
        oledProtection.setAutoPureDelaySeconds(prefs.oledPureDelaySec)

        setupGear()
        setupHeaderQuickActions()
        setupSpotifyMiniController()
        setupDrawer()
        setupSearchOverlay()
        setupOnboardingButtons()
        updateDateText()
        lastWeatherReading = weatherController.getCachedReading()
        renderWeather(lastWeatherReading)
        applyBackground()
        applySeasonalOverlay()
        syncAudioConflictAndSpotifyUi()
        renderHomeApps()
        renderConsoles()

        val bootUptimeMs = SystemClock.elapsedRealtime()
        val isHomeLaunch = isHomeLaunchIntent(intent)
        if (DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = prefs.pendingFirstBootDemo,
                firstLaunchDemoDone = prefs.firstLaunchDemoDone,
                elapsedRealtimeMs = bootUptimeMs,
                isHomeLaunch = isHomeLaunch
            )
        ) {
            coldBootWelcomeConsumed = true
            startFirstLaunchDemoThenOnboarding(bootUptimeMs, isHomeLaunch)
        } else if (LauncherConfig.ENABLE_ONBOARDING_BY_DEFAULT && !prefs.onboardingCompleted) {
            openOnboarding()
        } else {
            setScreen(Screen.HOME)
            if (!coldBootWelcomeConsumed) {
                coldBootWelcomeConsumed = true
                maybePlayWelcomeAnimation(triggerSource = "boot")
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        refreshWeatherAsync(force = false)
        refreshAppsAndHdmi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Au premier boot, ignore la touche HOME tant que la démo non-interruptible est en cours
        if (demoVideoPlaying && demoVideoIsFirstBoot) {
            return
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        registerReceiver(clockReceiver, filter)
        hdmiController.registerChangeListener(mainHandler) { refreshHdmiOnly() }
        registerNetworkCallback()
        updateDateText()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        val returningFromStop = wasStopped
        wasStopped = false
        applySeasonalOverlay()
        if (returningFromStop) {
            b.seasonalOverlay.resetParticles()
        }
        updateSeasonalOverlayActive()
        oledProtection.start()
        slideshowController.resume()
        spotifyController.onHostResume()
        syncAudioConflictAndSpotifyUi()
        if (!demoVideoPlaying) {
            ambientMusic.onHostResume()
        }
        if (currentScreen == Screen.SETTINGS &&
            settingsSubpage == SettingsSubpage.NONE &&
            (settingsCategory == SettingsCategory.SLIDESHOW || settingsCategory == SettingsCategory.AUDIO)
        ) {
            rebuildSettingsRightColumn(currentSettingsFocusKey)
        } else if (currentScreen == Screen.ONBOARDING && onboardingStep == 2) {
            renderOnboardingStep(keepFocus = true)
        }
        if (lastWeatherReading == null && weatherController.isConfigured) {
            lastWeatherReading = weatherController.getCachedReading()
            if (lastWeatherReading != null) {
                renderWeather(lastWeatherReading)
            }
        }
        applyBackground()
        refreshWeatherAsync(force = false)
        if (installedApps.isEmpty()) {
            refreshAppsAndHdmi()
        } else {
            refreshHdmiOnly()
        }
        if (currentScreen == Screen.SETTINGS) {
            applySettingsBackdropBlurIfNeeded()
        }
        if (currentScreen == Screen.SETTINGS && settingsSubpage == SettingsSubpage.TV_HEALTH) {
            startHealthMonitoring()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::ambientMusic.isInitialized) {
            ambientMusic.onHostWindowFocusChanged(true)
        }
    }

    override fun onPause() {
        super.onPause()
        activityResumed = false
        pureModeConsumedKeyCode = null
        demoSkipConsumedKeyCode = null
        mainHandler.removeCallbacks(calmPerfCalibrateRunnable)
        stopHealthMonitoring()
        clearSettingsBackdropBlur()
        if (demoVideoPlaying) {
            val wasFirstBoot = demoVideoIsFirstBoot
            demoVideoPlaying = false
            demoVideoIsFirstBoot = false
            b.demoVideoOverlay.cancelAndHide()
            if (wasFirstBoot) {
                if (LauncherConfig.ENABLE_ONBOARDING_BY_DEFAULT && !prefs.onboardingCompleted) {
                    openOnboarding()
                } else {
                    setScreen(Screen.HOME)
                }
            }
        }
        if (welcomePlaying) {
            welcomePlaying = false
            val finishCb = welcomeOnFinished
            welcomeOnFinished = null
            b.welcomeOverlay.cancelAndHide()
            finishCb?.invoke()
        }
        updateSeasonalOverlayActive()
        oledProtection.stop()
        slideshowController.pause()
        spotifyController.onHostPause()
        ambientMusic.onHostPause()
    }

    override fun onStop() {
        super.onStop()
        wasStopped = true
        activityResumed = false
        stopHealthMonitoring()
        clearSettingsBackdropBlur()
        runCatching { unregisterReceiver(clockReceiver) }
        unregisterNetworkCallback()
        hdmiController.unregisterChangeListener()
        updateSeasonalOverlayActive()
        oledProtection.stop()
        slideshowController.pause()
        spotifyController.onHostStop()
        ambientMusic.onHostStop()
        stopImportServer()
        releaseMemoryForBackground(aggressive = true)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                releaseMemoryForBackground(aggressive = true)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                releaseHiddenOverlayCaches()
            }
        }
    }

    private fun releaseHiddenOverlayCaches() {
        if (!::b.isInitialized) return
        if (currentScreen != Screen.DRAWER && ::drawerAdapter.isInitialized) {
            drawerAdapter.releaseIconCache(b.drawerView.drawerGrid)
        }
        if (currentScreen != Screen.SEARCH && ::searchAdapter.isInitialized) {
            searchAdapter.submit(emptyList())
        }
        if (currentScreen != Screen.IMPORT) {
            releaseQrBitmap()
        }
        if (currentScreen != Screen.SETTINGS) {
            releaseSettingsOverlayViews()
        }
        if (currentScreen != Screen.ONBOARDING) {
            releaseOnboardingOverlayViews()
        }
    }

    private fun releaseMemoryForBackground(aggressive: Boolean) {
        releaseHiddenOverlayCaches()
        if (!aggressive || !::b.isInitialized) return
        b.seasonalOverlay.releaseResources()
        releaseAuroraBitmap()
        releaseStaticBgBitmap()
    }

    private fun releaseQrBitmap() {
        if (::b.isInitialized) {
            b.importView.qrImage.setImageDrawable(null)
        }
        val bmp = qrBitmap ?: return
        qrBitmap = null
        if (!bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }

    private fun releaseSettingsOverlayViews() {
        if (!::b.isInitialized) return
        cancelSettingsScrollMotion()
        stopHealthMonitoring()
        healthRamRowRef = null
        healthFpsRowRef = null
        healthGpuRowRef = null
        healthOledRowRef = null
        settingsSidebarItems.clear()
        b.settingsView.settingsCategoryList.removeAllViews()
        b.settingsView.settingsList.removeAllViews()
    }

    private fun releaseOnboardingOverlayViews() {
        if (!::b.isInitialized) return
        b.onboardingView.onboardingList.removeAllViews()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        if (::drawerAdapter.isInitialized) {
            drawerAdapter.releaseIconCache(b.drawerView.drawerGrid)
        }
        homeVisualCache.clear()
        pendingHomeVisualLoads.clear()
        releaseQrBitmap()
        releaseAuroraBitmap()
        releaseStaticBgBitmap()
        if (::slideshowController.isInitialized) {
            slideshowController.release()
        }
        if (::spotifyController.isInitialized) {
            spotifyController.onHostDestroy()
        }
        if (::ambientMusic.isInitialized) {
            ambientMusic.onHostDestroy()
        }
        if (::b.isInitialized) {
            b.demoVideoOverlay.cancelAndHide()
        }
        stopImportServer()
        executor.shutdownNow()
        weatherExecutor.shutdownNow()
    }

    // ---------- Horloge & Date ----------

    private fun updateDateText() {
        val locale = Locale.getDefault()
        val fmt = SimpleDateFormat("EEEE d MMMM", locale)
        val raw = fmt.format(Date())
        b.clockDate.text = raw.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(locale) else it.toString()
        }
        applySeasonalOverlay()
        if (::ambientMusic.isInitialized) {
            ambientMusic.refreshFromPrefs(userInitiated = false)
        }
    }

    private fun updateSeasonalOverlayActive() {
        b.seasonalOverlay.setHostActive(activityResumed)
    }

    private fun applySeasonalOverlay() {
        val perfScore = DevicePerfProbe.evaluateNow(this, prefs).score
        val lowGpu = SeasonalPerfProfile.isLowGpuScore(perfScore)
        UiMotion.lowGpuTileMode = lowGpu
        b.bgVeil.setLowGpuMode(lowGpu)
        if (lowGpu) {
            b.spotifyMiniBar.elevation = 0f
            b.weatherContainer.elevation = 0f
        }
        val pureActive = ::oledProtection.isInitialized && oledProtection.isPureModeActive
        b.seasonalOverlay.configure(
            enabled = prefs.seasonalEffectsEnabled,
            effectMode = prefs.seasonalEffectMode,
            performanceMode = prefs.performanceMode,
            liveWeatherCode = lastWeatherReading?.weatherCode,
            garlandEnabled = prefs.isGarlandEnabled,
            gpuPerfScore = perfScore,
            pureBackgroundActive = pureActive,
            snowOnlyOnPureBg = prefs.resolveSnowOnlyOnPureBg(perfScore)
        )
    }

    private fun refreshWeatherAsync(force: Boolean) {
        if (!weatherController.isConfigured) {
            lastWeatherReading = null
            renderWeather(null)
            applySeasonalOverlay()
            return
        }
        weatherExecutor.execute {
            val reading = weatherController.fetchIfNeeded(force = force)
            mainHandler.post {
                lastWeatherReading = reading
                renderWeather(reading)
                applySeasonalOverlay()
            }
        }
    }

    private fun renderWeather(reading: WeatherController.WeatherReading?) {
        if (!prefs.showWeatherWidget || !weatherController.isConfigured || reading == null) {
            b.weatherContainer.animate().cancel()
            b.weatherContainer.visibility = View.GONE
            return
        }
        val wasHidden = b.weatherContainer.visibility != View.VISIBLE
        b.weatherIcon.setImageResource(reading.iconRes)
        b.weatherTemp.text = reading.tempText
        b.weatherDetail.text = reading.detailText(weatherController.city)
        applyWeatherPillStyle(isLightWeatherHeader)
        if (wasHidden && !UiMotion.reducedMotion) {
            val shift = -6f * resources.displayMetrics.density
            b.weatherContainer.animate().cancel()
            b.weatherContainer.alpha = 0f
            b.weatherContainer.translationY = shift
            b.weatherContainer.visibility = View.VISIBLE
            b.weatherContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(280L)
                .setInterpolator(UiMotion.EASE_OUT)
                .withEndAction {
                    b.weatherContainer.alpha = 1f
                    b.weatherContainer.translationY = 0f
                    b.weatherContainer.visibility = View.VISIBLE
                }
                .start()
        } else {
            b.weatherContainer.animate().cancel()
            b.weatherContainer.alpha = 1f
            b.weatherContainer.translationY = 0f
            b.weatherContainer.visibility = View.VISIBLE
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = networkCallback ?: object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mainHandler.post {
                    if (!isDestroyed && weatherController.isConfigured) {
                        weatherController.clearFailureBackoff()
                        refreshWeatherAsync(force = false)
                    }
                }
            }
        }.also { networkCallback = it }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, cb)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cb = networkCallback ?: return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallbackRegistered = false
    }

    private fun applyWeatherPillStyle(isLightRight: Boolean) {
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            if (isLightRight) {
                setColor(Color.argb(198, 255, 255, 255))
                setStroke(strokePx, Color.argb(72, 17, 17, 17))
            } else {
                setColor(Color.argb(156, 10, 12, 18))
                setStroke(strokePx, Color.argb(56, 255, 255, 255))
            }
        }
        b.weatherContainer.background = pillBg

        val primaryColor = if (isLightRight) 0xFF111111.toInt() else 0xFFF4F5F7.toInt()
        val secondaryColor = if (isLightRight) 0xD91E1E1E.toInt() else 0xCCF4F5F7.toInt()
        val shadowColor = if (isLightRight) 0x33FFFFFF.toInt() else 0x73000000.toInt()

        b.weatherTemp.setTextColor(primaryColor)
        b.weatherTemp.setShadowLayer(6f, 0f, 1f, shadowColor)
        b.weatherDetail.setTextColor(secondaryColor)
        b.weatherDetail.setShadowLayer(4f, 0f, 1f, shadowColor)
        b.weatherIcon.setColorFilter(primaryColor)
    }

    private fun applyHeaderReadability(isLightLeft: Boolean, isLightRight: Boolean = isLightLeft) {
        isLightHeader = isLightLeft
        isLightWeatherHeader = isLightRight
        b.bgVeil.setLightTopMode(isLightLeft)

        val primaryLeft = if (isLightLeft) 0xFF111111.toInt() else 0xFFF4F5F7.toInt()
        val secondaryLeft = if (isLightLeft) 0xCC1E1E1E.toInt() else 0x99F4F5F7.toInt()
        val shadowLeft = if (isLightLeft) 0x59FFFFFF.toInt() else 0x73000000.toInt()

        b.clockTime.setTextColor(primaryLeft)
        b.clockTime.setShadowLayer(14f, 0f, 1f, shadowLeft)

        b.clockDate.setTextColor(secondaryLeft)
        b.clockDate.setShadowLayer(10f, 0f, 1f, shadowLeft)

        applyWeatherPillStyle(isLightRight)
        applySpotifyPillStyle(isLightLeft)

        val gearUnfocused = if (isLightRight) 0xD9111111.toInt() else 0x99F4F5F7.toInt()
        if (!b.btnGear.isFocused) {
            b.btnGear.setColorFilter(gearUnfocused)
        }
        if (!b.btnSearch.isFocused) {
            b.btnSearch.setColorFilter(gearUnfocused)
        }
    }

    // ---------- Fonds d'écran, Diaporama & Mode Fond pur OLED ----------

    private fun onPureWallpaperModeChanged(active: Boolean) {
        if (active) {
            if (prefs.bgMode == LauncherPrefs.BG_PHOTO && slideshowController.isRunning()) {
                applySeasonalOverlay()
                return
            }
            if (prefs.hasCustomPhoto(this)) {
                oledProtection.setPhotoMode(true)
                oledProtection.setBackgroundAnimated(false)
                b.bgImage.visibility = View.VISIBLE
                slideshowController.start(resetIndex = false)
            }
        } else {
            if (prefs.bgMode == LauncherPrefs.BG_PHOTO && slideshowController.isRunning()) {
                applySeasonalOverlay()
                return
            }
            applyBackground()
        }
        applySeasonalOverlay()
    }

    private fun applyBackground() {
        var mode = prefs.bgMode
        if (mode == LauncherPrefs.BG_PHOTO && !prefs.hasCustomPhoto(this)) {
            mode = LauncherPrefs.BG_AURORA
            prefs.bgMode = mode
        }
        b.bgVeil.setVeilMode(prefs.readabilityVeilMode)
        val veilEnabled = prefs.readabilityVeilMode != ReadabilityVeilPolicy.MODE_OFF

        when {
            mode == LauncherPrefs.BG_BLACK -> {
                auroraLoadGen++
                staticBgLoadGen++
                slideshowController.stop(clearViews = true)
                releaseAuroraBitmap()
                releaseStaticBgBitmap()
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.setImageDrawable(null)
                b.bgImage.visibility = View.GONE
                b.bgVeil.visibility = View.GONE
                applyHeaderReadability(false)
                oledProtection.setBackgroundAnimated(false)
            }
            BuiltInWallpaperCatalog.isStaticDrawableMode(mode) -> {
                val resId = staticDrawableResForMode(mode) ?: R.drawable.bg_milky_way
                auroraLoadGen++
                slideshowController.stop(clearViews = true)
                releaseAuroraBitmap()
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = if (veilEnabled) View.VISIBLE else View.GONE
                applyHeaderReadability(false)
                oledProtection.setBackgroundAnimated(true)
                val cachedStatic = staticBgBitmap
                if (staticBgMode == mode && cachedStatic != null && !cachedStatic.isRecycled) {
                    b.bgImage.setImageBitmap(cachedStatic)
                } else {
                    releaseStaticBgBitmap()
                    val gen = ++staticBgLoadGen
                    val dm = resources.displayMetrics
                    val reqW = minOf(maxOf(b.bgImage.width, dm.widthPixels), SlideshowMath.MAX_DECODE_WIDTH)
                    val reqH = minOf(maxOf(b.bgImage.height, dm.heightPixels), SlideshowMath.MAX_DECODE_HEIGHT)
                    executor.execute {
                        val bmp = AuroraRenderer.decodeResourceRgb565(resources, resId, reqW, reqH)
                            ?: return@execute
                        mainHandler.post {
                            if (gen != staticBgLoadGen || isDestroyed ||
                                prefs.bgMode != mode ||
                                oledProtection.isPureModeActive
                            ) {
                                if (!bmp.isRecycled) runCatching { bmp.recycle() }
                                return@post
                            }
                            val prev = staticBgBitmap
                            staticBgBitmap = bmp
                            staticBgMode = mode
                            b.bgImage.animate().cancel()
                            b.bgImage.alpha = 1f
                            b.bgImage.visibility = View.VISIBLE
                            b.bgImage.setImageBitmap(bmp)
                            if (prev != null && prev !== bmp && !prev.isRecycled) {
                                runCatching { prev.recycle() }
                            }
                        }
                    }
                }
            }
            mode == LauncherPrefs.BG_PHOTO -> {
                auroraLoadGen++
                staticBgLoadGen++
                releaseAuroraBitmap()
                releaseStaticBgBitmap()
                oledProtection.setPhotoMode(true)
                oledProtection.setBackgroundAnimated(false)
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = if (veilEnabled) View.VISIBLE else View.GONE
                slideshowController.start(resetIndex = false)
            }
            else -> {
                staticBgLoadGen++
                releaseStaticBgBitmap()
                slideshowController.stop(clearViews = true)
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = if (veilEnabled) View.VISIBLE else View.GONE
                applyHeaderReadability(false)
                oledProtection.setBackgroundAnimated(true)
                val cached = auroraBitmap
                if (cached != null && !cached.isRecycled) {
                    b.bgImage.setImageBitmap(cached)
                } else {
                    val gen = ++auroraLoadGen
                    val dm = resources.displayMetrics
                    val reqW = minOf(maxOf(b.bgImage.width, dm.widthPixels), SlideshowMath.MAX_DECODE_WIDTH)
                    val reqH = minOf(maxOf(b.bgImage.height, dm.heightPixels), SlideshowMath.MAX_DECODE_HEIGHT)
                    executor.execute {
                        val bmp = AuroraRenderer.loadOrGenerate(applicationContext, reqW, reqH)
                        mainHandler.post {
                            if (gen != auroraLoadGen || isDestroyed ||
                                prefs.bgMode != LauncherPrefs.BG_AURORA ||
                                oledProtection.isPureModeActive
                            ) {
                                if (!bmp.isRecycled) runCatching { bmp.recycle() }
                                return@post
                            }
                            val prev = auroraBitmap
                            auroraBitmap = bmp
                            b.bgImage.animate().cancel()
                            b.bgImage.alpha = 1f
                            b.bgImage.visibility = View.VISIBLE
                            b.bgImage.setImageBitmap(bmp)
                            if (prev != null && prev !== bmp && !prev.isRecycled) {
                                runCatching { prev.recycle() }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun staticDrawableResForMode(mode: String): Int? = when (mode) {
        LauncherPrefs.BG_STARRY_NIGHT -> R.drawable.bg_starry_night
        LauncherPrefs.BG_STARS -> R.drawable.bg_milky_way
        LauncherPrefs.BG_GALAXY -> R.drawable.bg_galaxy_nebula
        else -> null
    }

    private fun releaseAuroraBitmap() {
        auroraLoadGen++
        val bmp = auroraBitmap ?: return
        auroraBitmap = null
        if (::b.isInitialized && b.bgImage.drawable != null) {
            b.bgImage.setImageDrawable(null)
        }
        if (!bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }

    private fun releaseStaticBgBitmap() {
        staticBgLoadGen++
        staticBgMode = null
        val bmp = staticBgBitmap ?: return
        staticBgBitmap = null
        if (::b.isInitialized && b.bgImage.drawable != null) {
            b.bgImage.setImageDrawable(null)
        }
        if (!bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }

    // ---------- Mini-contrôleur Spotify & gestion des conflits audio ----------

    private fun setupSpotifyMiniController() {
        fun bindSpotifyIconButton(btn: android.widget.ImageButton, keepBrandGreen: Boolean) {
            btn.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                val targetScale = if (hasFocus) 1.09f else 1f
                if (UiMotion.reducedMotion) {
                    v.scaleX = targetScale
                    v.scaleY = targetScale
                } else {
                    v.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .setDuration(130L)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start()
                }
                if (keepBrandGreen) {
                    if (hasFocus) btn.setColorFilter(0xFF0A3D1D.toInt()) else btn.clearColorFilter()
                } else {
                    val unfocusedTint = if (isLightHeader) 0xFF111111.toInt() else 0xFFF4F5F7.toInt()
                    btn.setColorFilter(if (hasFocus) Color.BLACK else unfocusedTint)
                }
                if (hasFocus && !rebuildingHomeApps) lastFocusedHomeView = v
            }
        }

        bindSpotifyIconButton(b.btnSpotifyOpen, keepBrandGreen = true)
        bindSpotifyIconButton(b.btnSpotifyPlayPause, keepBrandGreen = false)
        bindSpotifyIconButton(b.btnSpotifyNext, keepBrandGreen = false)

        b.btnSpotifyOpen.setOnClickListener {
            if (spotifyController.isCloudOAuthMode) {
                if (!spotifyController.isConnected) {
                    openImportModal(
                        anchor = b.btnSpotifyOpen,
                        returnScreen = Screen.HOME,
                        initialTab = "spotify"
                    )
                    return@setOnClickListener
                }
                ambientMusic.setSuppressedBySpotify(true)
                if (!spotifyController.launchSpotifyTvApp()) {
                    if (!spotifyController.openSpotifyPlayStore()) {
                        showToast("Spotify TV n’est pas installé sur cet appareil")
                    }
                }
                return@setOnClickListener
            }

            if (!spotifyController.isSpotifyTvInstalled) {
                if (!spotifyController.openSpotifyPlayStore()) {
                    showToast("Ouvre le Play Store pour installer Spotify TV")
                }
                return@setOnClickListener
            }
            if (!spotifyController.isNotificationAccessGranted) {
                if (!spotifyController.openNotificationAccessSettings()) {
                    showToast("Active l’accès notifications via ADB (cmd notification allow_listener)")
                }
                return@setOnClickListener
            }
            ambientMusic.setSuppressedBySpotify(true)
            if (!spotifyController.launchSpotifyTvApp()) {
                spotifyController.openSpotifyPlayStore()
            }
        }

        b.btnSpotifyPlayPause.setOnClickListener {
            if (!spotifyController.isReady) return@setOnClickListener
            val willPlay = !spotifyController.lastPlaybackState.isPlaying
            if (willPlay) {
                ambientMusic.setSuppressedBySpotify(true)
            }
            spotifyController.togglePlayPauseAsync { res ->
                res.onFailure { err ->
                    showToast(err.message ?: "Impossible de piloter Spotify")
                }
            }
        }

        b.btnSpotifyNext.setOnClickListener {
            if (!spotifyController.isReady) return@setOnClickListener
            spotifyController.skipNextAsync { res ->
                res.onFailure { err ->
                    showToast(err.message ?: "Impossible de passer au titre suivant")
                }
            }
        }
    }

    private fun applySpotifyPillStyle(isLight: Boolean) {
        if (!::b.isInitialized) return
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            if (isLight) {
                setColor(Color.argb(206, 255, 255, 255))
                setStroke(strokePx, Color.argb(72, 17, 17, 17))
            } else {
                setColor(Color.argb(176, 10, 14, 18))
                setStroke(strokePx, Color.argb(66, 30, 215, 96))
            }
        }
        b.spotifyMiniBar.background = pillBg

        val primaryColor = if (isLight) 0xFF111111.toInt() else 0xFFF4F5F7.toInt()
        val secondaryColor = if (isLight) 0xD91E1E1E.toInt() else 0xBDF4F5F7.toInt()
        val shadowColor = if (isLight) 0x33FFFFFF.toInt() else 0x73000000.toInt()

        b.spotifyTrackTitle.setTextColor(primaryColor)
        b.spotifyTrackTitle.setShadowLayer(4f, 0f, 1f, shadowColor)
        b.spotifyTrackArtist.setTextColor(secondaryColor)
        b.spotifyTrackArtist.setShadowLayer(3f, 0f, 1f, shadowColor)

        if (!b.btnSpotifyPlayPause.isFocused) {
            b.btnSpotifyPlayPause.setColorFilter(primaryColor)
        }
        if (!b.btnSpotifyNext.isFocused) {
            b.btnSpotifyNext.setColorFilter(primaryColor)
        }
    }

    private fun renderSpotifyMiniController() {
        if (!::spotifyController.isInitialized) return
        val showBar = SpotifyAuthMath.shouldShowSpotifyMiniBar(prefs.audioSource)
        if (!showBar) {
            if (isDescendantOf(lastFocusedHomeView, b.spotifyMiniBar)) {
                lastFocusedHomeView = null
            }
            b.spotifyMiniBar.visibility = View.GONE
            b.btnSearch.nextFocusLeftId = View.NO_ID
            syncHeaderFocusTargets()
            return
        }
        b.spotifyMiniBar.visibility = View.VISIBLE
        applySpotifyPillStyle(isLightHeader)

        val st = spotifyController.lastPlaybackState
        val subtitle = MediaSessionSpotifyMath.resolveMiniBarSubtitle(
            state = st,
            spotifyInstalled = spotifyController.isSpotifyTvInstalled,
            listenerGranted = spotifyController.isNotificationAccessGranted,
            cloudOAuthMode = spotifyController.isCloudOAuthMode,
            cloudConnected = spotifyController.isConnected
        )

        if (!spotifyController.isReady) {
            b.spotifyTrackTitle.text = "Spotify"
            b.spotifyTrackArtist.text = subtitle
            b.btnSpotifyPlayPause.visibility = View.GONE
            b.btnSpotifyNext.visibility = View.GONE
            b.btnSpotifyOpen.nextFocusRightId = R.id.btnSearch
            b.btnSearch.nextFocusLeftId = R.id.btnSpotifyOpen
        } else {
            b.spotifyTrackTitle.text = st.trackTitle ?: "Spotify"
            b.spotifyTrackArtist.text = subtitle
            b.btnSpotifyPlayPause.visibility = View.VISIBLE
            b.btnSpotifyNext.visibility = View.VISIBLE
            b.btnSpotifyOpen.nextFocusRightId = R.id.btnSpotifyPlayPause
            b.btnSpotifyNext.nextFocusRightId = R.id.btnSearch
            b.btnSearch.nextFocusLeftId = R.id.btnSpotifyNext
            b.btnSpotifyPlayPause.setImageResource(
                if (st.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play
            )
        }
        syncHeaderFocusTargets()
    }

    private fun syncAudioConflictAndSpotifyUi() {
        if (!::ambientMusic.isInitialized || !::spotifyController.isInitialized) return
        val suppressLocal = SpotifyAuthMath.shouldSuppressLocalMusic(
            audioSource = prefs.audioSource,
            spotifyIsPlaying = spotifyController.isSpotifyPlaying()
        )
        ambientMusic.setSuppressedBySpotify(suppressLocal)
        spotifyController.syncPolling()
        renderSpotifyMiniController()
    }

    private fun onSpotifyPlaybackUpdated(state: SpotifyPlaybackState) {
        val suppressLocal = SpotifyAuthMath.shouldSuppressLocalMusic(
            audioSource = prefs.audioSource,
            spotifyIsPlaying = state.isPlaying
        )
        ambientMusic.setSuppressedBySpotify(suppressLocal)
        renderSpotifyMiniController()
    }

    private fun onSpotifyAuthChanged(connected: Boolean) {
        syncAudioConflictAndSpotifyUi()
        if (currentScreen == Screen.SETTINGS) {
            if (settingsSubpage == SettingsSubpage.NONE &&
                (settingsCategory == SettingsCategory.AUDIO || settingsCategory == SettingsCategory.SLIDESHOW)
            ) {
                rebuildSettingsRightColumn(currentSettingsFocusKey)
            }
        } else if (currentScreen == Screen.ONBOARDING && onboardingStep == 2) {
            renderOnboardingStep(keepFocus = true, focusTag = if (connected) "onb_spotify_qr" else "onb_audio_spotify")
        }
    }

    // ---------- Rangée APPS & Rangée CONSOLES ----------

    private fun setupGear() {
        b.btnGear.setOnClickListener { openSettings(b.btnGear) }
        b.btnGear.setOnFocusChangeListener { v, hasFocus ->
            v.animate().cancel()
            val targetScale = if (hasFocus) 1.07f else 1f
            if (UiMotion.reducedMotion) {
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate()
                    .scaleX(targetScale)
                    .scaleY(targetScale)
                    .setDuration(140L)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start()
            }
            val unfocusedColor = if (isLightWeatherHeader) 0xD9111111.toInt() else 0x99F4F5F7.toInt()
            b.btnGear.setColorFilter(if (hasFocus) Color.BLACK else unfocusedColor)
            if (hasFocus && !rebuildingHomeApps) lastFocusedHomeView = v
        }
        b.btnGear.setColorFilter(if (isLightWeatherHeader) 0xD9111111.toInt() else 0x99F4F5F7.toInt())
    }

    // ---------- v3.0 : Animation bienvenue & Recherche ----------

    private fun setupHeaderQuickActions() {
        fun bindHeaderIconBtn(btn: android.widget.ImageButton, isActive: () -> Boolean = { false }) {
            btn.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                val targetScale = if (hasFocus) 1.07f else 1f
                if (UiMotion.reducedMotion) {
                    v.scaleX = targetScale
                    v.scaleY = targetScale
                } else {
                    v.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .setDuration(140L)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .start()
                }
                val unfocusedColor = when {
                    isActive() -> 0xFF93C5FD.toInt()
                    isLightWeatherHeader -> 0xD9111111.toInt()
                    else -> 0x99F4F5F7.toInt()
                }
                btn.setColorFilter(if (hasFocus) Color.BLACK else unfocusedColor)
                if (hasFocus && !rebuildingHomeApps) lastFocusedHomeView = v
            }
            val initColor = if (isLightWeatherHeader) 0xD9111111.toInt() else 0x99F4F5F7.toInt()
            btn.setColorFilter(initColor)
        }

        bindHeaderIconBtn(b.btnSearch)

        b.btnSearch.setOnClickListener { openSearchOverlay(b.btnSearch) }
    }

    private fun scheduleCalmPerfCalibration(delayMs: Long = 1400L) {
        mainHandler.removeCallbacks(calmPerfCalibrateRunnable)
        mainHandler.postDelayed(calmPerfCalibrateRunnable, delayMs)
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isHomeLaunchIntent(launchIntent: Intent?): Boolean =
        launchIntent?.hasCategory(Intent.CATEGORY_HOME) == true

    private fun startFirstLaunchDemoThenOnboarding(bootUptimeMs: Long, isHomeLaunch: Boolean) {
        // Marqué immédiatement uniquement lors d'un vrai démarrage TV pour ne jamais rejouer aux boots suivants
        prefs.firstLaunchDemoDone = true
        prefs.pendingFirstBootDemo = false
        val autoResult = DevicePerfProbe.evaluateNow(this, prefs)
        val isLowRam = (getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        val hasNet = isNetworkAvailable()
        val videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        val eligibility = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = bootUptimeMs,
            isHomeLaunch = isHomeLaunch,
            perfScore = autoResult.score,
            isLowRamDevice = isLowRam,
            performanceMode = prefs.performanceMode,
            hasActiveNetwork = hasNet,
            videoUrl = videoUrl
        )
        Log.i(
            "DemoVideo",
            "first_boot decision=${eligibility.decision} reason=${eligibility.reason} " +
                "uptimeMs=$bootUptimeMs isHome=$isHomeLaunch score=${autoResult.score}/${autoResult.maxScore} lowRam=$isLowRam net=$hasNet"
        )
        if (eligibility.decision == DemoVideoDecision.PLAY_STREAM) {
            demoVideoPlaying = true
            demoVideoIsFirstBoot = true
            var screenPrepared = false
            b.demoVideoOverlay.play(
                videoUrl = videoUrl,
                timeoutMs = DemoVideoPolicy.PREPARE_TIMEOUT_MS,
                isFirstBoot = true,
                onBeforeFadeOut = {
                    screenPrepared = true
                    prepareScreenAfterFirstLaunchIntro()
                },
                onCompleted = {
                    demoVideoPlaying = false
                    demoVideoIsFirstBoot = false
                    if (!screenPrepared) {
                        prepareScreenAfterFirstLaunchIntro()
                    }
                    finishAfterFirstLaunchIntro()
                },
                onFallback = { reason ->
                    demoVideoPlaying = false
                    demoVideoIsFirstBoot = false
                    Log.w("DemoVideo", "first_boot fallback reason=$reason")
                    playFirstLaunchFallbackWelcome()
                }
            )
        } else {
            playFirstLaunchFallbackWelcome()
        }
    }

    private fun replayDemoVideoFromSettings() {
        if (!isNetworkAvailable()) {
            showToast("Connexion réseau requise pour lire la démo vidéo")
            return
        }
        val videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        demoVideoPlaying = true
        demoVideoIsFirstBoot = false
        ambientMusic.onHostPause()
        b.demoVideoOverlay.play(
            videoUrl = videoUrl,
            timeoutMs = DemoVideoPolicy.MANUAL_REPLAY_TIMEOUT_MS,
            isFirstBoot = false,
            onCompleted = {
                demoVideoPlaying = false
                demoVideoIsFirstBoot = false
                if (!isDestroyed && !isFinishing) {
                    if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                        rebuildSettingsRightColumn("demo_video_replay")
                    }
                    if (activityResumed) {
                        ambientMusic.onHostResume()
                    }
                }
            },
            onFallback = { reason ->
                demoVideoPlaying = false
                demoVideoIsFirstBoot = false
                if (!isDestroyed && !isFinishing) {
                    showToast("Impossible de charger la démo ($reason)")
                    if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                        rebuildSettingsRightColumn("demo_video_replay")
                    }
                    if (activityResumed) {
                        ambientMusic.onHostResume()
                    }
                }
            }
        )
    }

    private fun playFirstLaunchFallbackWelcome() {
        maybePlayWelcomeAnimation(
            triggerSource = "first_launch_fallback",
            onFinished = { proceedAfterFirstLaunchIntro() }
        )
    }

    private fun prepareScreenAfterFirstLaunchIntro() {
        if (isDestroyed || isFinishing) return
        if (LauncherConfig.ENABLE_ONBOARDING_BY_DEFAULT && !prefs.onboardingCompleted) {
            openOnboarding()
        } else {
            setScreen(Screen.HOME)
            ensureHomeFocusContainersReady()
            syncHeaderFocusTargets()
            focusHomeAppsRow()
        }
    }

    private fun finishAfterFirstLaunchIntro() {
        if (isDestroyed || isFinishing) return
        if (currentScreen == Screen.HOME) {
            ensureHomeFocusContainersReady()
            syncHeaderFocusTargets()
            focusHomeAppsRow()
            scheduleCalmPerfCalibration(1400L)
        }
        if (activityResumed) {
            ambientMusic.onHostResume()
        }
    }

    private fun proceedAfterFirstLaunchIntro() {
        prepareScreenAfterFirstLaunchIntro()
        finishAfterFirstLaunchIntro()
    }

    private fun maybePlayWelcomeAnimation(
        forcedDecision: WelcomeAnimDecision? = null,
        triggerSource: String = "boot",
        onFinished: (() -> Unit)? = null
    ) {
        val autoResult = DevicePerfProbe.evaluateNow(this, prefs)
        val source = if (forcedDecision != null) "replay" else triggerSource
        if (forcedDecision == null && source != "replay") {
            when (prefs.welcomeAnimTrigger) {
                LauncherPrefs.WELCOME_TRIGGER_OFF -> {
                    welcomePlaying = false
                    welcomeOnFinished = null
                    b.welcomeOverlay.visibility = View.GONE
                    Log.i(
                        "WelcomeAnim",
                        "trigger=$source mode=SKIP score=${autoResult.score}/${autoResult.maxScore} reason=trigger_off"
                    )
                    if (onFinished != null) onFinished() else scheduleCalmPerfCalibration(2000L)
                    return
                }
                LauncherPrefs.WELCOME_TRIGGER_FIRST_LAUNCH -> {
                    if (prefs.welcomePlayedOnce) {
                        welcomePlaying = false
                        welcomeOnFinished = null
                        b.welcomeOverlay.visibility = View.GONE
                        Log.i(
                            "WelcomeAnim",
                            "trigger=$source mode=SKIP score=${autoResult.score}/${autoResult.maxScore} reason=already_played_once"
                        )
                        if (onFinished != null) onFinished() else scheduleCalmPerfCalibration(2000L)
                        return
                    }
                }
            }
        }
        val decision = forcedDecision ?: DevicePerfScorer.resolveEffectiveDecision(
            userMode = prefs.welcomeAnimMode,
            autoResult = autoResult,
            performanceMode = prefs.performanceMode
        )
        Log.i(
            "WelcomeAnim",
            "trigger=$source mode=${decision.name} score=${autoResult.score}/${autoResult.maxScore} " +
                "reason=\"${autoResult.reason}\" userMode=${prefs.welcomeAnimMode} gpu=${autoResult.glRenderer}"
        )
        if (decision == WelcomeAnimDecision.SKIP) {
            welcomePlaying = false
            welcomeOnFinished = null
            b.welcomeOverlay.visibility = View.GONE
            if (onFinished != null) onFinished() else scheduleCalmPerfCalibration(2000L)
            return
        }
        prefs.welcomePlayedOnce = true
        val (nextPhraseIdx, selectedPhrase) = WelcomePhraseRotator.nextPhrase(prefs.lastWelcomePhraseIndex)
        prefs.lastWelcomePhraseIndex = nextPhraseIdx
        welcomePlaying = true
        welcomeOnFinished = onFinished
        b.welcomeOverlay.play(decision, selectedPhrase) {
            welcomePlaying = false
            val finishCb = welcomeOnFinished
            welcomeOnFinished = null
            if (finishCb != null) {
                finishCb()
            } else if (currentScreen == Screen.HOME) {
                ensureHomeFocusContainersReady()
                syncHeaderFocusTargets()
                val preferred = lastFocusedHomeView?.takeIf {
                    it.isAttachedToWindow && it.visibility == View.VISIBLE && it.isFocusable
                }
                if (preferred != null) {
                    preferred.requestFocus()
                } else {
                    focusHomeAppsRow()
                }
                scheduleCalmPerfCalibration(1400L)
            }
        }
    }

    // ---------- Modale de recherche sombre OLED (100 % en mémoire, zéro freeze) ----------

    private fun setupSearchOverlay() {
        searchAdapter = SearchResultsAdapter(
            onAppClick = { app ->
                closeSearchOverlay(restoreFocus = false)
                if (!AppRepository.launchApp(this, app.packageName)) {
                    showToast("Impossible de lancer ${app.label}")
                }
            },
            onFocusUpFromTop = {
                b.searchView.searchInput.requestFocus()
            }
        )
        b.searchView.searchResultsList.layoutManager = LinearLayoutManager(this)
        b.searchView.searchResultsList.itemAnimator = null
        b.searchView.searchResultsList.adapter = searchAdapter

        val density = resources.displayMetrics.density
        val applyInputCardBorder: (Boolean) -> Unit = { focused ->
            b.searchView.searchInputCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(0xF21A1A1A.toInt())
                setStroke(
                    ((if (focused) 1.5f else 1f) * density).toInt().coerceAtLeast(1),
                    if (focused) 0x80FFFFFF.toInt() else 0x26FFFFFF
                )
            }
        }
        applyInputCardBorder(false)

        b.searchView.searchInput.setOnFocusChangeListener { _, hasFocus ->
            applyInputCardBorder(hasFocus)
        }
        b.searchView.searchInput.setOnClickListener {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(b.searchView.searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
        b.searchView.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (currentScreen == Screen.SEARCH) {
                    updateSearchResults(s?.toString().orEmpty())
                }
            }
        })
        b.searchView.searchInput.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                hideSoftKeyboard()
                val query = b.searchView.searchInput.text?.toString()?.trim().orEmpty()
                if (query.isNotEmpty() && searchAdapter.itemCount == 1) {
                    val only = searchAdapter.firstItemOrNull()
                    if (only != null) {
                        closeSearchOverlay(restoreFocus = false)
                        AppRepository.launchApp(this, only.packageName)
                        return@setOnEditorActionListener true
                    }
                }
                if (searchAdapter.itemCount > 0) {
                    b.searchView.searchResultsList.post {
                        b.searchView.searchResultsList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            ?: b.searchView.searchResultsList.getChildAt(0)?.requestFocus()
                    }
                }
                true
            } else {
                false
            }
        }

        b.searchView.btnSearchClear.setOnFocusChangeListener { _, hasFocus ->
            b.searchView.btnSearchClear.setTextColor(if (hasFocus) 0xFF0A0A0A.toInt() else 0xCCF4F5F7.toInt())
        }
        b.searchView.btnSearchClear.setOnClickListener {
            b.searchView.searchInput.setText("")
            b.searchView.searchInput.requestFocus()
        }
        b.searchView.searchRoot.setOnClickListener {
            closeSearchOverlay(restoreFocus = true)
        }
        b.searchView.searchPanel.setOnClickListener {
            // Consomme les clics à l'intérieur de la carte pour ne pas fermer la modale
        }
    }

    private fun openSearchOverlay(anchor: View? = currentFocus) {
        searchReturnFocusView = anchor ?: currentFocus ?: b.btnSearch
        b.searchView.searchInput.setText("")
        setScreen(Screen.SEARCH)
        updateSearchResults("")

        val root = b.searchView.searchRoot
        val panel = b.searchView.searchPanel
        root.animate().cancel()
        panel.animate().cancel()
        if (UiMotion.reducedMotion) {
            root.alpha = 1f
            panel.alpha = 1f
            panel.translationY = 0f
        } else {
            val shift = -14f * resources.displayMetrics.density
            root.alpha = 0f
            panel.alpha = 0f
            panel.translationY = shift
            root.animate()
                .alpha(1f)
                .setDuration(170L)
                .setInterpolator(UiMotion.EASE_OUT)
                .start()
            panel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .setInterpolator(UiMotion.EASE_OUT)
                .withLayer()
                .start()
        }
        b.searchView.searchInput.post {
            b.searchView.searchInput.requestFocus()
        }
    }

    private fun updateSearchResults(rawQuery: String) {
        val trimmed = rawQuery.trim()
        val results = AppSearchMath.filterApps(installedApps, trimmed, maxResults = 24)
        searchAdapter.submit(results)

        b.searchView.btnSearchClear.visibility = if (trimmed.isNotEmpty()) View.VISIBLE else View.GONE
        b.searchView.searchCountBadge.text = when {
            results.isEmpty() -> "0 résultat"
            trimmed.isEmpty() -> "${installedApps.size} applis"
            results.size == 1 -> "1 résultat"
            else -> "${results.size} résultats"
        }
        if (results.isEmpty()) {
            b.searchView.searchResultsList.visibility = View.GONE
            b.searchView.searchEmptyView.visibility = View.VISIBLE
        } else {
            b.searchView.searchEmptyView.visibility = View.GONE
            b.searchView.searchResultsList.visibility = View.VISIBLE
            b.searchView.searchResultsList.scrollToPosition(0)
        }
    }

    private fun closeSearchOverlay(restoreFocus: Boolean = true) {
        hideSoftKeyboard()
        b.searchView.searchRoot.animate().cancel()
        b.searchView.searchPanel.animate().cancel()
        searchAdapter.submit(emptyList())
        val targetFocus = if (restoreFocus) searchReturnFocusView else null
        searchReturnFocusView = null
        setScreen(Screen.HOME)
        if (restoreFocus && targetFocus != null && targetFocus.isAttachedToWindow) {
            targetFocus.post { targetFocus.requestFocus() }
        }
    }

    private fun startHealthMonitoring() {
        tvHealthMonitor.startSampling()
        mainHandler.removeCallbacks(healthRefreshRunnable)
        mainHandler.postDelayed(healthRefreshRunnable, 600L)
    }

    private fun stopHealthMonitoring() {
        mainHandler.removeCallbacks(healthRefreshRunnable)
        if (::tvHealthMonitor.isInitialized) {
            tvHealthMonitor.stopSampling()
        }
        healthRamRowRef = null
        healthFpsRowRef = null
        healthGpuRowRef = null
        healthOledRowRef = null
    }

    private fun updateTvHealthRowsInPlace() {
        val snap = tvHealthMonitor.captureSnapshot(prefs, oledProtection.isPureModeActive)
        healthRamRowRef?.let { row ->
            row.rowValue.text = "${snap.freeRamMb} / ${snap.totalRamMb} Mo"
            row.rowSub.text = "Mémoire utilisée par l’accueil : ${snap.appPssMb} Mo"
        }
        healthFpsRowRef?.let { row ->
            row.rowValue.text = if (snap.fps > 0) "${snap.fps} FPS" else "Mesure…"
            row.rowSub.text = if (snap.avgFrameTimeMs > 0f) {
                String.format(Locale.FRANCE, "Temps par image : %.1f ms (cible ≤ 16,7 ms)", snap.avgFrameTimeMs)
            } else {
                "Mesure de fluidité en cours…"
            }
        }
        healthGpuRowRef?.let { row ->
            row.rowValue.text = "${snap.perfScore} / ${snap.perfMaxScore}"
            row.rowSub.text = "Puce graphique : ${snap.glRenderer} · Intro : ${snap.welcomeDecisionLabel}"
        }
        healthOledRowRef?.let { row ->
            if (snap.oledFlavorEnabled) {
                row.rowValue.text = if (snap.oledProtectionActive) "Actif" else "Inactif"
                val pureTxt = if (snap.isPureModeActive) "Mode fond pur actif" else "Veille : ${snap.oledAutoPureDelayLabel}"
                row.rowSub.text = "Décalage subtil de l’écran · $pureTxt"
            } else {
                row.rowValue.text = "TV LED/LCD"
                row.rowSub.text = "Édition TV standard · protection OLED non requise"
            }
        }
    }

    private fun refreshAppsAndHdmi() {
        executor.execute {
            val apps = AppRepository.loadInstalledApps(applicationContext)
            val entries = AppRepository.resolveHomeApps(apps)
            val displayed = AppRepository.resolveDisplayedApps(
                installed = apps,
                savedPinned = prefs.pinnedAppPackages,
                customized = prefs.pinnedAppsCustomized
            )
            // Ne décode les icônes Android QUE pour les éventuelles apps tierces épinglées sur l'accueil
            val homeVisuals = LinkedHashMap<String, AppRepository.AppVisual>()
            for (app in displayed) {
                if (app.matchedSpec == null) {
                    homeVisuals[app.packageName] = AppRepository.loadAppVisual(
                        context = applicationContext,
                        packageName = app.packageName,
                        activityName = app.activityName,
                        computeDominantColor = true
                    )
                }
            }
            val ports = hdmiController.getHdmiPortStates()
            mainHandler.post {
                installedApps = apps
                homeAppEntries = entries
                homeVisualCache.clear()
                homeVisualCache.putAll(homeVisuals)
                pendingHomeVisualLoads.clear()
                hdmiStates = ports
                b.drawerView.drawerCount.text = "${apps.size} applis"
                if (currentScreen == Screen.DRAWER) {
                    drawerAdapter.submit(apps)
                } else if (currentScreen == Screen.SEARCH) {
                    updateSearchResults(b.searchView.searchInput.text?.toString().orEmpty())
                }
                renderHomeApps()
                updateConsoleStatusDots()
                if (currentScreen == Screen.SETTINGS && settingsSubpage == SettingsSubpage.HOME_APPS) {
                    rebuildSettingsRightColumn(currentSettingsFocusKey)
                } else if (currentScreen == Screen.ONBOARDING && onboardingStep == 1) {
                    renderOnboardingStep(keepFocus = false)
                }
            }
        }
    }

    private fun ensureHomeVisualLoaded(app: LauncherConfig.InstalledApp) {
        val pkg = app.packageName
        if (homeVisualCache.containsKey(pkg) || !pendingHomeVisualLoads.add(pkg)) return
        val actName = app.activityName
        executor.execute {
            val visual = AppRepository.loadAppVisual(
                context = applicationContext,
                packageName = pkg,
                activityName = actName,
                computeDominantColor = true
            )
            mainHandler.post {
                pendingHomeVisualLoads.remove(pkg)
                if (isDestroyed) return@post
                val stillDisplayed = currentDisplayedHomeApps().any { it.packageName == pkg && it.matchedSpec == null }
                if (stillDisplayed) {
                    homeVisualCache[pkg] = visual
                    renderHomeApps()
                }
            }
        }
    }

    private fun refreshHdmiOnly() {
        executor.execute {
            val ports = hdmiController.getHdmiPortStates()
            mainHandler.post {
                hdmiStates = ports
                updateConsoleStatusDots()
            }
        }
    }

    private fun currentDisplayedHomeApps(): List<LauncherConfig.InstalledApp> =
        AppRepository.resolveDisplayedApps(
            installed = installedApps,
            savedPinned = prefs.pinnedAppPackages,
            customized = prefs.pinnedAppsCustomized
        )

    private fun renderHomeApps() {
        val hadFocusInAppsRow = isDescendantOf(currentFocus, b.appsRow)
        val hadFocusInHeader = isFocusInHomeHeader()
        val focusedTag = currentFocus?.tag as? String
        lastFocusedAppView = null
        if (lastFocusedHomeView != null && (isDescendantOf(lastFocusedHomeView, b.appsRow) || !lastFocusedHomeView!!.isAttachedToWindow)) {
            lastFocusedHomeView = null
        }
        var matchedFocusView: View? = null
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val radius = 11f * density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        rebuildingHomeApps = true
        try {
            b.appsRow.removeAllViews()

            if (installedApps.isEmpty() && !prefs.pinnedAppsCustomized) {
                // Rendu immédiat avant la fin du premier scan asynchrone
                LauncherConfig.CURATED_APPS.forEachIndexed { index, spec ->
                    val item = ItemAppTileBinding.inflate(inflater, b.appsRow, false)
                    item.root.id = View.generateViewId()
                    bindCuratedAppTile(item, spec, density, radius, strokePx)
                    item.root.tag = spec.key
                    item.root.setOnClickListener {
                        showToast("Chargement des applications…")
                    }
                    bindHomeAppFocus(item, item.root)
                    b.appsRow.addView(item.root)
                    if (index == 0) {
                        lastFocusedAppView = item.root
                    }
                    if (focusedTag == spec.key) {
                        matchedFocusView = item.root
                        lastFocusedAppView = item.root
                    }
                }
            } else {
                val displayed = currentDisplayedHomeApps()
                val displayedCustomPkgs = displayed.filter { it.matchedSpec == null }.map { it.packageName }.toSet()
                homeVisualCache.keys.retainAll(displayedCustomPkgs)

                displayed.forEachIndexed { index, app ->
                    val item = ItemAppTileBinding.inflate(inflater, b.appsRow, false)
                    item.root.id = View.generateViewId()
                    val spec = app.matchedSpec
                    applyRoundedTileOutline(item.tileBox, radius)
                    if (spec != null) {
                        bindCuratedAppTile(item, spec, density, radius, strokePx)
                        item.tileLabel.text = spec.label
                    } else {
                        val visual = homeVisualCache[app.packageName]
                        if (visual == null) {
                            ensureHomeVisualLoaded(app)
                        }
                        val drawable = visual?.drawable ?: app.bannerOrIcon
                        val isBanner = visual?.isBanner ?: app.isBanner
                        val domColor = visual?.dominantColor ?: app.dominantColor

                        if (isBanner && drawable != null) {
                            // Bannière TV (leanback) plein cadre sur toute la surface arrondie de la tuile
                            item.tileBox.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = radius
                                setColor(0xFF0E1016.toInt())
                            }
                            item.tileLabel.text = app.label
                            item.tileWordmark.visibility = View.GONE
                            item.tileIcon.visibility = View.VISIBLE
                            item.tileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                            item.tileIcon.setPadding(0, 0, 0, 0)
                            item.tileIcon.setImageDrawable(drawable)
                        } else {
                            // Icône carrée : fond plein homogène dérivé de la couleur dominante de l'icône
                            val bgDrawable = domColor?.let { dom ->
                                val darker = darkenColor(dom, 0.72f)
                                GradientDrawable(
                                    GradientDrawable.Orientation.TL_BR,
                                    intArrayOf(dom, darker)
                                ).apply {
                                    shape = GradientDrawable.RECTANGLE
                                    cornerRadius = radius
                                    setStroke(strokePx, 0x33FFFFFF)
                                }
                            } ?: GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                intArrayOf(0xFF1F222B.toInt(), 0xFF111319.toInt())
                            ).apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = radius
                                setStroke(strokePx, 0x26FFFFFF)
                            }
                            item.tileBox.background = bgDrawable
                            item.tileLabel.text = app.label
                            item.tileWordmark.visibility = View.GONE
                            item.tileIcon.visibility = View.VISIBLE
                            item.tileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                            if (drawable != null) {
                                item.tileIcon.setImageDrawable(drawable)
                            } else {
                                item.tileIcon.setImageResource(R.drawable.ic_all_apps)
                            }
                            val pad = (14 * density).toInt()
                            item.tileIcon.setPadding(pad, pad, pad, pad)
                        }
                    }

                    item.root.tag = app.packageName
                    item.root.setOnClickListener {
                        if (!AppRepository.launchApp(this, app.packageName)) {
                            showToast("Impossible de lancer ${app.label}")
                        }
                    }
                    bindHomeAppFocus(item, item.root)
                    b.appsRow.addView(item.root)
                    if (index == 0) {
                        lastFocusedAppView = item.root
                    }
                    if (focusedTag != null && (focusedTag == app.packageName || focusedTag == spec?.key)) {
                        matchedFocusView = item.root
                        lastFocusedAppView = item.root
                    }
                }
            }

            // Tuile « Toutes les applis » en fin de rangée
            val allTile = ItemAppTileBinding.inflate(inflater, b.appsRow, false)
            allTile.root.id = View.generateViewId()
            allTile.tileBox.setBackgroundResource(R.drawable.bg_tile_all_apps)
            allTile.tileLabel.setText(R.string.all_apps_label)
            allTile.tileWordmark.visibility = View.GONE
            allTile.tileIcon.visibility = View.VISIBLE
            allTile.tileIcon.setImageResource(R.drawable.ic_all_apps)
            val pad = (28 * density).toInt()
            allTile.tileIcon.setPadding(pad, pad, pad, pad)
            allTile.root.tag = "all_apps_tile"
            allTile.root.setOnClickListener { openDrawer(allTile.root) }
            bindHomeAppFocus(allTile, allTile.root)
            b.appsRow.addView(allTile.root)
            if (b.appsRow.childCount == 1) {
                lastFocusedAppView = allTile.root
            }
            if (focusedTag == "all_apps_tile") {
                matchedFocusView = allTile.root
                lastFocusedAppView = allTile.root
            }
        } finally {
            rebuildingHomeApps = false
        }

        ensureHomeFocusContainersReady()
        syncHeaderFocusTargets()

        val focusDriftedToHeader = hadFocusInAppsRow && isFocusInHomeHeader()
        if (currentScreen == Screen.HOME && (hadFocusInAppsRow || focusDriftedToHeader || (!hadFocusInHeader && currentFocus == null))) {
            val target = matchedFocusView ?: resolveHomeAppsFocusTarget()
            target?.post { target.requestFocus() }
        }
    }

    private fun bindCuratedAppTile(
        item: ItemAppTileBinding,
        spec: LauncherConfig.AppSpec,
        density: Float,
        radius: Float,
        strokePx: Int
    ) {
        val lowGpu = UiMotion.lowGpuTileMode
        item.tileBox.background = spec.bg.toDrawable(radius, strokePx, opaqueLowGpu = lowGpu)
        if (lowGpu) {
            item.tileBox.elevation = 0f
            item.tileLabel.setShadowLayer(0f, 0f, 0f, 0)
        }
        item.tileLabel.text = spec.label
        if (spec.wordmark != null) {
            item.tileIcon.visibility = View.GONE
            item.tileWordmark.visibility = View.VISIBLE
            item.tileWordmark.text = formatWordmark(spec.wordmark, spec.wordmarkAccentColor)
        } else {
            item.tileWordmark.visibility = View.GONE
            item.tileIcon.visibility = View.VISIBLE
            item.tileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            item.tileIcon.setImageResource(spec.iconRes)
            val padH = if (spec.wideIcon) 18 else 30
            val padV = if (spec.wideIcon) 15 else 27
            item.tileIcon.setPadding(
                (padH * density).toInt(), (padV * density).toInt(),
                (padH * density).toInt(), (padV * density).toInt()
            )
        }
    }

    private fun applyRoundedTileOutline(view: View, radiusPx: Float) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
        view.clipToOutline = true
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun bindHomeAppFocus(item: ItemAppTileBinding, root: View) {
        if (UiMotion.lowGpuTileMode) {
            item.tileBox.elevation = 0f
            item.tileLabel.setShadowLayer(0f, 0f, 0f, 0)
        }
        root.setOnFocusChangeListener { v, hasFocus ->
            UiMotion.animateTileFocus(
                tileBox = item.tileBox,
                hasFocus = hasFocus
            )
            item.tileLabel.setTextColor(if (hasFocus) 0xFFF4F5F7.toInt() else 0x8CF4F5F7.toInt())
            if (hasFocus) {
                lastFocusedAppView = v
                if (!rebuildingHomeApps) lastFocusedHomeView = v
                syncHeaderFocusTargets()
                scrollRowToChild(b.appsScroll, v)
            }
        }
    }

    private fun shouldHideConsoleTile(console: LauncherConfig.ConsoleSpec, port: Int): Boolean {
        if (prefs.showSoundbarTile) return false
        val state = hdmiStates[port]
        val manualKey = prefs.getHdmiStyleOverride(console.id)
        return HdmiCecStyleResolver.isSoundbarDevice(state?.cecDeviceName, manualKey)
    }

    private fun renderConsoles() {
        b.consolesRow.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val radius = 11f * density

        var visibleCount = 0
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
            if (port <= 0 || shouldHideConsoleTile(console, port)) continue
            visibleCount++

            val item = ItemConsoleTileBinding.inflate(inflater, b.consolesRow, false)
            val state = hdmiStates[port]
            applyHdmiTileVisuals(
                tileBox = item.tileBox,
                iconView = item.consoleIcon,
                nameView = item.consoleName,
                portView = item.consolePort,
                dotView = item.statusDot,
                console = console,
                port = port,
                state = state,
                radius = radius
            )
            item.root.tag = console to port
            item.root.setOnClickListener {
                if (!hdmiController.switchToHdmi(port)) {
                    val (_, resolvedName) = HdmiCecStyleResolver.resolveWithOverride(
                        hdmiStates[port]?.cecDeviceName,
                        prefs.getHdmiStyleOverride(console.id)
                    )
                    val name = (resolvedName?.takeIf { LauncherConfig.DYNAMIC_CEC_LABELS })
                        ?: console.label
                    showToast("Entrée HDMI $port indisponible ($name)")
                }
            }
            item.root.setOnFocusChangeListener { v, hasFocus ->
                UiMotion.animateTileFocus(
                    tileBox = item.tileBox,
                    hasFocus = hasFocus
                )
                if (hasFocus) {
                    lastFocusedHomeView = v
                    scrollRowToChild(b.consolesScroll, v)
                }
            }
            b.consolesRow.addView(item.root)
        }
        b.consolesSection.visibility = if (visibleCount > 0) View.VISIBLE else View.GONE
    }

    private fun applyHdmiTileVisuals(
        tileBox: View,
        iconView: ImageView,
        nameView: TextView,
        portView: TextView,
        dotView: View,
        console: LauncherConfig.ConsoleSpec,
        port: Int,
        state: HdmiController.HdmiPortState?,
        radius: Float
    ) {
        val connected = state?.connected == true
        val cecName = state?.cecDeviceName
        val manualKey = prefs.getHdmiStyleOverride(console.id)
        val (resolvedStyle, resolvedName) = if (LauncherConfig.DYNAMIC_CEC_LABELS) {
            HdmiCecStyleResolver.resolveWithOverride(cecName, manualKey)
        } else {
            null to null
        }

        val bg = resolvedStyle?.bg ?: console.bg
        val iconRes = resolvedStyle?.iconRes ?: console.iconRes
        val wideIcon = resolvedStyle?.wideIcon ?: console.wideIcon
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val lowGpu = UiMotion.lowGpuTileMode
        tileBox.background = bg.toDrawable(radius, strokePx, opaqueLowGpu = lowGpu)
        if (lowGpu) {
            tileBox.elevation = 0f
        }
        iconView.setImageResource(iconRes)

        val targetW = ((if (wideIcon) 70 else 40) * density).toInt()
        val targetH = ((if (wideIcon) 38 else 40) * density).toInt()
        val targetEnd = ((if (wideIcon) 14 else 15) * density).toInt()
        val lp = iconView.layoutParams as? LinearLayout.LayoutParams
        if (lp != null && (lp.width != targetW || lp.height != targetH || lp.marginEnd != targetEnd)) {
            lp.width = targetW
            lp.height = targetH
            lp.marginEnd = targetEnd
            iconView.layoutParams = lp
        }

        if (LauncherConfig.DYNAMIC_CEC_LABELS) {
            if (!resolvedName.isNullOrBlank()) {
                nameView.text = resolvedName
                portView.text = "HDMI $port"
            } else {
                nameView.text = "HDMI $port"
                portView.text = when {
                    connected -> "Connecté"
                    state?.standby == true -> "Veille"
                    else -> "Disponible"
                }
            }
        } else {
            nameView.text = console.label
            portView.text = "HDMI $port"
        }
        dotView.setBackgroundResource(
            if (connected) R.drawable.bg_dot_connected else R.drawable.bg_dot_disconnected
        )
    }

    private fun updateConsoleStatusDots() {
        val expectedIds = LauncherConfig.DEFAULT_CONSOLES.mapNotNull { console ->
            val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
            if (port > 0 && !shouldHideConsoleTile(console, port)) console.id else null
        }
        val currentIds = (0 until b.consolesRow.childCount).mapNotNull { i ->
            @Suppress("UNCHECKED_CAST")
            (b.consolesRow.getChildAt(i).tag as? Pair<LauncherConfig.ConsoleSpec, Int>)?.first?.id
        }
        if (expectedIds != currentIds) {
            renderConsoles()
            return
        }

        val radius = 11f * resources.displayMetrics.density
        for (i in 0 until b.consolesRow.childCount) {
            val child = b.consolesRow.getChildAt(i)
            @Suppress("UNCHECKED_CAST")
            val pair = child.tag as? Pair<LauncherConfig.ConsoleSpec, Int> ?: continue
            val (console, port) = pair
            val tileBox = child.findViewById<View>(R.id.tileBox) ?: continue
            val iconView = child.findViewById<ImageView>(R.id.consoleIcon) ?: continue
            val nameView = child.findViewById<TextView>(R.id.consoleName) ?: continue
            val portView = child.findViewById<TextView>(R.id.consolePort) ?: continue
            val dot = child.findViewById<View>(R.id.statusDot) ?: continue
            applyHdmiTileVisuals(tileBox, iconView, nameView, portView, dot, console, port, hdmiStates[port], radius)
        }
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

    // ---------- Tiroir : Toutes les applis ----------

    private fun setupDrawer() {
        drawerAdapter = AppDrawerAdapter(
            appContext = applicationContext,
            iconExecutor = executor,
            mainHandler = mainHandler
        ) { app ->
            if (!AppRepository.launchApp(this, app.packageName)) {
                showToast("Impossible de lancer ${app.label}")
            }
        }
        b.drawerView.drawerGrid.layoutManager = GridLayoutManager(this, 5)
        b.drawerView.drawerGrid.adapter = drawerAdapter
    }

    private fun openDrawer(anchor: View? = currentFocus) {
        drawerAdapter.submit(installedApps)
        b.drawerView.drawerCount.text = "${installedApps.size} applis"
        setScreen(Screen.DRAWER)
        UiMotion.animateOriginReveal(b.drawerView.drawerRoot, anchor, fromScale = 0.95f, durationMs = 220L)
        b.drawerView.drawerGrid.post {
            b.drawerView.drawerGrid.getChildAt(0)?.requestFocus()
        }
    }

    // ---------- Panneau Paramètres 2 colonnes (Liquid Glass / Minimaliste OLED) ----------

    private fun resolveCurrentSettingsStyle(): SettingsVisualStyle {
        val perfScore = DevicePerfProbe.evaluateNow(this, prefs).score
        return SettingsStyleResolver.resolve(
            gpuScore = perfScore,
            userOverride = prefs.settingsUiStyle,
            performanceMode = prefs.performanceMode
        )
    }

    private fun currentSettingsNavState(): SettingsNavState = SettingsNavState(
        category = settingsCategory,
        subpage = settingsSubpage,
        focusZone = settingsFocusZone,
        returnRowKey = settingsReturnRowKey,
        focusKey = currentSettingsFocusKey
    )

    private fun applySettingsNavState(state: SettingsNavState) {
        settingsCategory = state.category
        settingsSubpage = state.subpage
        settingsFocusZone = state.focusZone
        settingsReturnRowKey = state.returnRowKey
    }

    private fun openSettings(anchor: View? = b.btnGear) {
        cancelSettingsScrollMotion()
        b.settingsView.settingsScroll.scrollTo(0, 0)
        val prevSuppress = suppressSidebarFocusChanges
        suppressSidebarFocusChanges = true
        try {
            settingsSubpage = SettingsSubpage.NONE
            settingsFocusZone = SettingsFocusZone.SIDEBAR
            settingsReturnRowKey = null
            currentSettingsStyle = resolveCurrentSettingsStyle()
            setScreen(Screen.SETTINGS)
            applySettingsVisualStyle(currentSettingsStyle)
            applySettingsBackdropBlurIfNeeded()
            buildSettingsSidebar()
            rebuildSettingsRightColumn(null)
            if (currentSettingsStyle == SettingsVisualStyle.LIQUID_GLASS) {
                UiMotion.animateOriginReveal(b.settingsView.settingsPanel, anchor, fromScale = 0.94f, durationMs = 200L)
            } else {
                b.settingsView.settingsPanel.animate().cancel()
                b.settingsView.settingsPanel.alpha = 1f
                b.settingsView.settingsPanel.scaleX = 1f
                b.settingsView.settingsPanel.scaleY = 1f
                b.settingsView.settingsPanel.visibility = View.VISIBLE
            }
            settingsSidebarItems[settingsCategory]?.root?.requestFocus()
        } finally {
            suppressSidebarFocusChanges = prevSuppress
            refreshSidebarSelectionVisuals()
        }
        b.settingsView.settingsCategoryList.post {
            if (currentScreen == Screen.SETTINGS && settingsFocusZone == SettingsFocusZone.SIDEBAR) {
                val target = settingsSidebarItems[settingsCategory]?.root
                if (target != null && !target.isFocused) {
                    target.requestFocus()
                }
            }
        }
    }

    private fun applySettingsBackdropBlurIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val shouldBlur = SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = currentScreen == Screen.SETTINGS,
                style = currentSettingsStyle,
                performanceMode = prefs.performanceMode,
                sdkInt = Build.VERSION.SDK_INT
            )
            if (shouldBlur) {
                val blur = RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.CLAMP)
                val hasVisibleBgPhoto = prefs.bgMode != LauncherPrefs.BG_BLACK &&
                    b.bgImage.visibility == View.VISIBLE
                b.bgPhotoContainer.setRenderEffect(if (hasVisibleBgPhoto) blur else null)
                b.homeContainer.setRenderEffect(blur)
            } else {
                b.bgPhotoContainer.setRenderEffect(null)
                b.homeContainer.setRenderEffect(null)
            }
        }
    }

    private fun clearSettingsBackdropBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.bgPhotoContainer.setRenderEffect(null)
            b.homeContainer.setRenderEffect(null)
        }
    }

    private fun applySettingsVisualStyle(style: SettingsVisualStyle) {
        currentSettingsStyle = style
        val density = resources.displayMetrics.density
        val isOled = style == SettingsVisualStyle.MINIMALIST_OLED
        val stroke1 = (1f * density).toInt().coerceAtLeast(1)

        b.settingsView.settingsPanel.setLayerType(View.LAYER_TYPE_NONE, null)
        b.settingsView.settingsSidebar.setLayerType(View.LAYER_TYPE_NONE, null)
        b.settingsView.settingsContentPane.setLayerType(View.LAYER_TYPE_NONE, null)

        if (isOled) {
            b.settingsView.settingsScrim.setBackgroundColor(0xFF0B0B0D.toInt())
            b.settingsView.settingsPanel.elevation = 0f
            b.settingsView.settingsPanel.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(0xFF0B0B0D.toInt())
                setStroke(stroke1, 0xFF2C2C2E.toInt())
            }
            b.settingsView.settingsSidebar.setBackgroundColor(0xFF141416.toInt())
            b.settingsView.settingsContentPane.setBackgroundColor(0xFF0B0B0D.toInt())
            b.settingsView.settingsFooter.setBackgroundColor(0xFF0B0B0D.toInt())
            b.settingsView.settingsVerticalDivider.setBackgroundColor(0xFF2C2C2E.toInt())
            b.settingsView.settingsFooterDivider.setBackgroundColor(0xFF2C2C2E.toInt())
            b.settingsView.settingsSidebarTitle.setTextColor(0xFF8E8E93.toInt())
            b.settingsView.settingsModeBadge.setTextColor(0xFF8E8E93.toInt())
        } else {
            b.settingsView.settingsScrim.setBackgroundColor(0x78050812.toInt())
            b.settingsView.settingsPanel.elevation = 12f * density
            b.settingsView.settingsPanel.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC191E2D.toInt(), 0xBA111520.toInt())
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * density
                setStroke(stroke1, 0x3BFFFFFF.toInt())
            }
            b.settingsView.settingsSidebar.setBackgroundColor(0x16FFFFFF.toInt())
            b.settingsView.settingsContentPane.setBackgroundColor(Color.TRANSPARENT)
            b.settingsView.settingsFooter.setBackgroundColor(0x380A0D16.toInt())
            b.settingsView.settingsVerticalDivider.setBackgroundColor(0x22FFFFFF.toInt())
            b.settingsView.settingsFooterDivider.setBackgroundColor(0x1EFFFFFF.toInt())
            b.settingsView.settingsSidebarTitle.setTextColor(0x8CF5F5F7.toInt())
            b.settingsView.settingsModeBadge.setTextColor(0x8CF5F5F7.toInt())
        }

        b.settingsView.settingsPanel.clipToOutline = true
        b.settingsView.settingsPanel.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = if (isOled) 14f * density else 20f * density
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        val perfScore = DevicePerfProbe.evaluateNow(this, prefs).score
        b.settingsView.settingsModeBadge.text =
            "${SettingsStyleResolver.styleLabel(style)} · $perfScore/9"
    }

    private fun categoryIconRes(cat: SettingsCategory): Int = when (cat) {
        SettingsCategory.APPEARANCE -> R.drawable.ic_settings_appearance
        SettingsCategory.SLIDESHOW -> R.drawable.ic_settings_photos
        SettingsCategory.SOURCES -> R.drawable.ic_settings_sources
        SettingsCategory.AUDIO -> R.drawable.ic_settings_audio
        SettingsCategory.SYSTEM -> R.drawable.ic_settings_system
    }

    private fun buildSettingsSidebar() {
        val list = b.settingsView.settingsCategoryList
        val prevSuppress = suppressSidebarFocusChanges
        suppressSidebarFocusChanges = true
        try {
            list.removeAllViews()
            settingsSidebarItems.clear()
            val inflater = LayoutInflater.from(this)
            val density = resources.displayMetrics.density
            val categories = SettingsCategory.entries

            categories.forEach { cat ->
                val item = ItemSettingsCategoryBinding.inflate(inflater, list, false)
                item.root.id = View.generateViewId()
                item.root.tag = cat.key
                item.catLabel.text = cat.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES)
                item.catIcon.setImageResource(categoryIconRes(cat))
                item.catIconBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 7f * density
                    setColor(cat.badgeColor)
                }
                item.root.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        val res = SettingsNavigationMath.onSidebarFocus(
                            state = currentSettingsNavState(),
                            focusedCategory = cat,
                            suppressSidebarFocus = suppressSidebarFocusChanges
                        )
                        if (!res.accepted) {
                            refreshSidebarSelectionVisuals()
                            return@setOnFocusChangeListener
                        }
                        applySettingsNavState(res.state)
                        updateSettingsFooterBackLabel()
                        if (res.shouldRebuildContent) {
                            rebuildSettingsRightColumn(null)
                        }
                    }
                    refreshSidebarSelectionVisuals()
                }
                item.root.setOnClickListener {
                    val next = SettingsNavigationMath.onSidebarClick(currentSettingsNavState(), cat)
                    applySettingsNavState(next)
                    updateSettingsFooterBackLabel()
                    refreshSidebarSelectionVisuals()
                    rebuildSettingsRightColumn(null)
                }
                settingsSidebarItems[cat] = item
                list.addView(item.root)
            }

            // Borne focus haut/bas dans la barre latérale
            categories.forEachIndexed { idx, cat ->
                val root = settingsSidebarItems[cat]?.root ?: return@forEachIndexed
                if (idx == 0) root.nextFocusUpId = root.id
                if (idx == categories.lastIndex) root.nextFocusDownId = root.id
            }
        } finally {
            suppressSidebarFocusChanges = prevSuppress
            refreshSidebarSelectionVisuals()
        }
    }

    private fun refreshSidebarSelectionVisuals() {
        val density = resources.displayMetrics.density
        val isOled = currentSettingsStyle == SettingsVisualStyle.MINIMALIST_OLED
        val stroke1 = (1f * density).toInt().coerceAtLeast(1)

        for ((cat, item) in settingsSidebarItems) {
            val focused = item.root.isFocused
            val selected = cat == settingsCategory
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = if (isOled) 9f * density else 10f * density
                when {
                    focused && isOled -> {
                        setColor(0xFFF5F5F7.toInt())
                        setStroke(stroke1, Color.WHITE)
                    }
                    focused -> {
                        setColor(0xEB0A84FF.toInt())
                        setStroke(stroke1, 0x4DFFFFFF.toInt())
                    }
                    selected && isOled -> {
                        setColor(0xFF1C1C1F.toInt())
                        setStroke(stroke1, 0xFF3A3A3E.toInt())
                    }
                    selected -> {
                        setColor(0x24FFFFFF.toInt())
                        setStroke(stroke1, 0x30FFFFFF.toInt())
                    }
                    else -> {
                        setColor(Color.TRANSPARENT)
                    }
                }
            }
            item.root.background = bg
            item.catLabel.setTextColor(
                when {
                    focused && isOled -> Color.BLACK
                    focused -> Color.WHITE
                    selected -> Color.WHITE
                    else -> 0xCCE5E5EA.toInt()
                }
            )
        }
    }

    private fun enterSettingsRightColumn(focusKey: String? = null) {
        settingsFocusZone = SettingsFocusZone.CONTENT
        updateSettingsFooterBackLabel()
        refreshSidebarSelectionVisuals()
        focusSettingsContentRow(focusKey)
    }

    private fun focusSettingsSidebar(cat: SettingsCategory = settingsCategory) {
        applySettingsNavState(SettingsNavigationMath.focusSidebar(currentSettingsNavState(), cat))
        updateSettingsFooterBackLabel()
        settingsSidebarItems[settingsCategory]?.root?.requestFocus()
        refreshSidebarSelectionVisuals()
    }

    private fun openSettingsSubpage(
        subpage: SettingsSubpage,
        returnKey: String,
        focusKey: String? = null
    ) {
        cancelSettingsScrollMotion()
        b.settingsView.settingsScroll.scrollTo(0, 0)
        hideSoftKeyboard()
        val next = SettingsNavigationMath.openSubpage(
            state = currentSettingsNavState(),
            subpage = subpage,
            returnRowKey = returnKey,
            initialFocusKey = focusKey
        )
        applySettingsNavState(next)
        updateSettingsFooterBackLabel()
        rebuildSettingsRightColumn(next.focusKey)
    }

    private fun popSettingsSubpage() {
        cancelSettingsScrollMotion()
        b.settingsView.settingsScroll.scrollTo(0, 0)
        hideSoftKeyboard()
        stopHealthMonitoring()
        val next = SettingsNavigationMath.popSubpage(currentSettingsNavState())
        applySettingsNavState(next)
        updateSettingsFooterBackLabel()
        rebuildSettingsRightColumn(next.focusKey)
    }

    private fun updateSettingsFooterBackLabel() {
        b.settingsView.settingsFooterBackLabel.text = when {
            settingsSubpage != SettingsSubpage.NONE -> "Retour"
            settingsFocusZone == SettingsFocusZone.CONTENT -> "Catégories"
            else -> "Fermer"
        }
    }

    private fun cancelSettingsScrollMotion() {
        val scroll = b.settingsView.settingsScroll
        pendingSettingsScrollRunnable?.let { scroll.removeCallbacks(it) }
        pendingSettingsScrollRunnable = null
    }

    private fun scrollSettingsToRow(rowView: View) {
        val scroll = b.settingsView.settingsScroll
        pendingSettingsScrollRunnable?.let { scroll.removeCallbacks(it) }
        val r = Runnable {
            pendingSettingsScrollRunnable = null
            val h = scroll.height
            val child = scroll.getChildAt(0)
            if (h <= 0 || child == null) return@Runnable
            val maxScrollY = (child.height - h).coerceAtLeast(0)
            val pad = (22 * resources.displayMetrics.density).toInt()
            var topInScroll = rowView.top
            var curParent = rowView.parent
            while (curParent is View && curParent !== child) {
                topInScroll += curParent.top
                curParent = curParent.parent
            }
            val top = topInScroll - pad
            val bottom = topInScroll + rowView.height + pad
            val sy = scroll.scrollY
            val targetY = when {
                top < sy -> top.coerceIn(0, maxScrollY)
                bottom > sy + h -> (bottom - h).coerceIn(0, maxScrollY)
                else -> sy
            }
            if (targetY != sy) {
                scroll.scrollTo(0, targetY)
            }
        }
        pendingSettingsScrollRunnable = r
        scroll.post(r)
    }

    private fun hideSoftKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        val token = currentFocus?.windowToken ?: b.root.windowToken
        imm.hideSoftInputFromWindow(token, 0)
    }

    private fun addSettingsGroupLabel(list: LinearLayout, title: String) {
        val density = resources.displayMetrics.density
        val isOled = currentSettingsStyle == SettingsVisualStyle.MINIMALIST_OLED
        val tv = TextView(this).apply {
            text = title.uppercase(Locale.getDefault())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (isOled) 0xFF8E8E93.toInt() else 0x8CF5F5F7.toInt())
            letterSpacing = 0.08f
            typeface = ResourcesCompat.getFont(this@MainActivity, R.font.manrope_bold)
            setPadding((6 * density).toInt(), (12 * density).toInt(), 0, (6 * density).toInt())
        }
        list.addView(tv)
    }

    private fun addSettingsHeader(list: LinearLayout, title: String) {
        addSettingsGroupLabel(list, title)
    }

    private fun createSettingsGroupCard(list: LinearLayout): LinearLayout {
        val density = resources.displayMetrics.density
        val isOled = currentSettingsStyle == SettingsVisualStyle.MINIMALIST_OLED
        val stroke1 = (1f * density).toInt().coerceAtLeast(1)
        val radius = if (isOled) 12f * density else 14f * density

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            setLayerType(View.LAYER_TYPE_NONE, null)
            elevation = 0f
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                if (isOled) {
                    setColor(0xFF1C1C1F.toInt())
                    setStroke(stroke1, 0xFF2C2C2E.toInt())
                } else {
                    setColor(0x18FFFFFF.toInt())
                    setStroke(stroke1, 0x2AFFFFFF.toInt())
                }
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (4 * density).toInt()
            }
        }
        list.addView(card)
        return card
    }

    private fun addDividerIfNeeded(card: LinearLayout) {
        if (card.childCount == 0) return
        val density = resources.displayMetrics.density
        val isOled = currentSettingsStyle == SettingsVisualStyle.MINIMALIST_OLED
        val div = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1f * density).toInt().coerceAtLeast(1)
            )
            setBackgroundColor(if (isOled) 0xFF2C2C2E.toInt() else 0x1CFFFFFF.toInt())
        }
        card.addView(div)
    }

    private fun addSettingsBackRow(
        card: LinearLayout,
        key: String,
        label: String,
        onBack: () -> Unit
    ) {
        addDividerIfNeeded(card)
        val row = ItemSettingsGroupRowBinding.inflate(LayoutInflater.from(this), card, false)
        row.rowLabel.text = "◀  $label"
        row.root.setOnClickListener { onBack() }
        bindGroupRowFocus(row, key)
        card.addView(row.root)
    }

    private fun setSettingsHeader(
        title: String,
        subtitle: String
    ) {
        val density = resources.displayMetrics.density
        b.settingsView.settingsHeaderIcon.setImageResource(categoryIconRes(settingsCategory))
        b.settingsView.settingsHeaderIconBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 8f * density
            setColor(settingsCategory.badgeColor)
        }
        b.settingsView.settingsTitle.text = title
        b.settingsView.settingsSubtitle.text = subtitle
        b.settingsView.settingsSubtitle.visibility = if (subtitle.isNotBlank()) View.VISIBLE else View.GONE
        updateSettingsFooterBackLabel()
    }

    private fun rebuildSettingsRightColumn(focusKey: String? = null) {
        if (settingsSubpage != SettingsSubpage.TV_HEALTH) {
            stopHealthMonitoring()
        }
        val prevSuppress = suppressSidebarFocusChanges
        val sidebarList = b.settingsView.settingsCategoryList
        val prevSidebarFocusability = sidebarList.descendantFocusability
        suppressSidebarFocusChanges = true
        if (settingsFocusZone == SettingsFocusZone.CONTENT) {
            sidebarList.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        var focusedNow = false
        try {
            when (settingsSubpage) {
                SettingsSubpage.NONE -> when (settingsCategory) {
                    SettingsCategory.APPEARANCE -> rebuildCategoryAppearance(focusKey)
                    SettingsCategory.SLIDESHOW -> rebuildCategorySlideshow(focusKey)
                    SettingsCategory.SOURCES -> rebuildCategorySources(focusKey)
                    SettingsCategory.AUDIO -> rebuildCategoryAudio(focusKey)
                    SettingsCategory.SYSTEM -> rebuildCategorySystem(focusKey)
                }
                SettingsSubpage.HDMI_OVERRIDES -> rebuildHdmiOverridesList(focusKey)
                SettingsSubpage.HOME_APPS -> rebuildHomeAppsPickerList(focusKey)
                SettingsSubpage.WEATHER_SEARCH -> rebuildWeatherSearchList(focusKey)
                SettingsSubpage.AUDIO_PICKER -> rebuildAudioPickerList(focusKey)
                SettingsSubpage.TV_HEALTH -> rebuildTvHealthList(focusKey)
            }
            bindSettingsVerticalFocusBounds()
            if (settingsFocusZone == SettingsFocusZone.CONTENT) {
                focusedNow = findSettingsRowByTag(b.settingsView.settingsList, focusKey)?.requestFocus() == true
            }
        } finally {
            sidebarList.descendantFocusability = prevSidebarFocusability
            suppressSidebarFocusChanges = prevSuppress
            refreshSidebarSelectionVisuals()
        }
        if (settingsFocusZone == SettingsFocusZone.CONTENT && !focusedNow) {
            focusSettingsContentRow(focusKey)
        }
    }

    private fun collectFocusableRows(container: ViewGroup, out: MutableList<View>) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.isFocusable && child.visibility == View.VISIBLE) {
                if (child.id == View.NO_ID) child.id = View.generateViewId()
                out.add(child)
            } else if (child is ViewGroup) {
                collectFocusableRows(child, out)
            }
        }
    }

    private fun bindSettingsVerticalFocusBounds() {
        val focusables = ArrayList<View>()
        collectFocusableRows(b.settingsView.settingsList, focusables)
        if (focusables.isNotEmpty()) {
            focusables.first().nextFocusUpId = focusables.first().id
            focusables.last().nextFocusDownId = focusables.last().id
        }
    }

    private fun updateGroupToggleInPlace(
        row: ItemSettingsGroupRowBinding,
        checked: Boolean,
        animate: Boolean
    ) {
        val spec = SettingsToggleVisualMath.resolve(
            style = currentSettingsStyle,
            checked = checked,
            focused = row.root.isFocused,
            animateRequested = animate,
            reducedMotion = UiMotion.reducedMotion
        )
        (row.rowSwitchTrack.getTag(R.id.rowSwitchTrack) as? ValueAnimator)?.cancel()
        row.rowSwitchTrack.setTag(R.id.rowSwitchTrack, null)
        row.rowSwitchThumb.animate().cancel()

        if (!spec.showPillSwitch) {
            row.rowSwitchTrack.visibility = View.GONE
            row.rowValue.visibility = View.VISIBLE
            row.rowValue.text = spec.labelText
        } else {
            row.rowValue.visibility = View.GONE
            row.rowSwitchTrack.visibility = View.VISIBLE
            val density = resources.displayMetrics.density
            val trackH = 24f * density
            val trackW = 44f * density
            val thumbSize = 18f * density
            val inset = 3f * density
            val travel = trackW - thumbSize - inset * 2f
            val targetTx = travel * spec.thumbTravelRatio

            val trackDrawable = ((row.rowSwitchTrack.background as? GradientDrawable)?.mutate() as? GradientDrawable)
                ?: GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = trackH * 0.5f
                    row.rowSwitchTrack.background = this
                }
            trackDrawable.setStroke(0, Color.TRANSPARENT)

            if (row.rowSwitchThumb.background !is GradientDrawable) {
                row.rowSwitchThumb.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            }

            val prevColor = row.rowSwitchTrack.getTag(R.id.rowSwitchThumb) as? Int
            if (!spec.shouldAnimate) {
                trackDrawable.setColor(spec.trackColor)
                row.rowSwitchTrack.setTag(R.id.rowSwitchThumb, spec.trackColor)
                row.rowSwitchTrack.invalidate()
                row.rowSwitchThumb.translationX = targetTx
            } else {
                row.rowSwitchThumb.animate()
                    .translationX(targetTx)
                    .setDuration(spec.durationMs)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start()

                if (prevColor != null && prevColor != spec.trackColor) {
                    val colorAnim = ValueAnimator.ofObject(ArgbEvaluator(), prevColor, spec.trackColor).apply {
                        duration = spec.durationMs
                        interpolator = UiMotion.EASE_OUT
                        addUpdateListener { anim ->
                            val c = anim.animatedValue as Int
                            trackDrawable.setColor(c)
                            row.rowSwitchTrack.setTag(R.id.rowSwitchThumb, c)
                            row.rowSwitchTrack.invalidate()
                        }
                    }
                    row.rowSwitchTrack.setTag(R.id.rowSwitchTrack, colorAnim)
                    colorAnim.start()
                } else {
                    trackDrawable.setColor(spec.trackColor)
                    row.rowSwitchTrack.setTag(R.id.rowSwitchThumb, spec.trackColor)
                    row.rowSwitchTrack.invalidate()
                }
            }
        }
    }

    private fun bindGroupToggleRow(
        card: LinearLayout,
        key: String,
        title: String,
        subtitle: String?,
        checkedProvider: () -> Boolean,
        onToggle: () -> Unit
    ): ItemSettingsGroupRowBinding {
        addDividerIfNeeded(card)
        val row = ItemSettingsGroupRowBinding.inflate(LayoutInflater.from(this), card, false)
        row.rowLabel.text = title
        if (!subtitle.isNullOrBlank()) {
            row.rowSub.visibility = View.VISIBLE
            row.rowSub.text = subtitle
        }
        updateGroupToggleInPlace(row, checkedProvider(), animate = false)
        row.root.setOnClickListener {
            onToggle()
            if (row.root.isAttachedToWindow) {
                updateGroupToggleInPlace(row, checkedProvider(), animate = true)
            }
        }
        bindGroupRowFocus(row, key, toggleStateProvider = checkedProvider)
        card.addView(row.root)
        return row
    }

    private fun bindGroupRowFocus(
        row: ItemSettingsGroupRowBinding,
        key: String,
        toggleStateProvider: (() -> Boolean)? = null
    ) {
        val isOled = currentSettingsStyle == SettingsVisualStyle.MINIMALIST_OLED
        val applyRowColors: (Boolean) -> Unit = { hasFocus ->
            if (hasFocus) {
                if (isOled) {
                    row.root.setBackgroundColor(0xFFF5F5F7.toInt())
                    row.rowLabel.setTextColor(Color.BLACK)
                    row.rowSub.setTextColor(0xFF3A3A3C.toInt())
                    row.rowValue.setTextColor(Color.BLACK)
                    row.rowCheck.setTextColor(Color.BLACK)
                } else {
                    row.root.setBackgroundColor(0xECFFFFFF.toInt())
                    row.rowLabel.setTextColor(0xFF0B0B0F.toInt())
                    row.rowSub.setTextColor(0xA80B0B0F.toInt())
                    row.rowValue.setTextColor(0xFF0B0B0F.toInt())
                    row.rowCheck.setTextColor(0xFF0B0B0F.toInt())
                }
            } else {
                row.root.setBackgroundColor(Color.TRANSPARENT)
                row.rowLabel.setTextColor(0xFFF5F5F7.toInt())
                row.rowSub.setTextColor(if (isOled) 0xFF8E8E93.toInt() else 0x99F5F5F7.toInt())
                row.rowValue.setTextColor(if (isOled) 0xFFD1D1D6.toInt() else 0xCCFFFFFF.toInt())
                row.rowCheck.setTextColor(0xFF30D158.toInt())
            }
            if (toggleStateProvider != null) {
                updateGroupToggleInPlace(row, toggleStateProvider(), animate = false)
            }
        }
        applyRowColors(false)
        row.root.tag = key
        row.root.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                settingsFocusZone = SettingsFocusZone.CONTENT
                currentSettingsFocusKey = key
                updateSettingsFooterBackLabel()
                refreshSidebarSelectionVisuals()
                scrollSettingsToRow(row.root)
            }
            applyRowColors(hasFocus)
        }
    }

    private fun addGroupChoiceRow(
        card: LinearLayout,
        key: String,
        title: String,
        subtitle: String?,
        valueProvider: () -> String,
        onStep: (Int) -> Unit
    ): ItemSettingsGroupRowBinding {
        addDividerIfNeeded(card)
        val row = ItemSettingsGroupRowBinding.inflate(LayoutInflater.from(this), card, false)
        row.rowLabel.text = title
        if (!subtitle.isNullOrBlank()) {
            row.rowSub.visibility = View.VISIBLE
            row.rowSub.text = subtitle
        }
        row.rowValue.visibility = View.VISIBLE
        row.rowValue.text = valueProvider()
        val trigger: (Int) -> Unit = { delta ->
            onStep(delta)
            row.rowValue.text = valueProvider()
        }
        row.root.setOnClickListener { trigger(1) }
        row.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                trigger(1)
                return@setOnKeyListener true
            }
            false
        }
        bindGroupRowFocus(row, key)
        card.addView(row.root)
        return row
    }

    private fun addGroupActionRow(
        card: LinearLayout,
        key: String,
        title: String,
        subtitle: String?,
        valueText: String? = "›",
        onClick: () -> Unit
    ): ItemSettingsGroupRowBinding {
        addDividerIfNeeded(card)
        val row = ItemSettingsGroupRowBinding.inflate(LayoutInflater.from(this), card, false)
        row.rowLabel.text = title
        if (!subtitle.isNullOrBlank()) {
            row.rowSub.visibility = View.VISIBLE
            row.rowSub.text = subtitle
        }
        if (!valueText.isNullOrBlank()) {
            row.rowValue.visibility = View.VISIBLE
            row.rowValue.text = valueText
        }
        row.root.setOnClickListener { onClick() }
        bindGroupRowFocus(row, key)
        card.addView(row.root)
        return row
    }

    // ---------- 1. Apparence & OLED ----------

    private fun rebuildCategoryAppearance(focusKey: String?) {
        setSettingsHeader(
            title = SettingsCategory.APPEARANCE.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES),
            subtitle = "Fond d’écran, lisibilité, flocons et protection de l’écran"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()

        addSettingsGroupLabel(list, "Fond & Lisibilité")
        val bgCard = createSettingsGroupCard(list)

        val photoCount = slideshowController.currentPhotoCount()
        val bgOptions = BuiltInWallpaperCatalog.buildSelectorOptions(
            blackTitle = getString(R.string.bg_black_title),
            photoCount = photoCount
        )
        addGroupChoiceRow(
            card = bgCard,
            key = "bg_mode_cycle",
            title = "Fond d’écran",
            subtitle = "Choisissez l’arrière-plan de l’écran d’accueil",
            valueProvider = {
                val curIdx = bgOptions.indexOfFirst { it.first == prefs.bgMode }.coerceAtLeast(0)
                bgOptions[curIdx].second
            },
            onStep = { delta ->
                val curIdx = bgOptions.indexOfFirst { it.first == prefs.bgMode }.coerceAtLeast(0)
                val nextIdx = ((curIdx + delta) % bgOptions.size + bgOptions.size) % bgOptions.size
                prefs.bgMode = bgOptions[nextIdx].first
                applyBackground()
            }
        )

        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            addGroupActionRow(
                card = bgCard,
                key = "pure_wallpaper",
                title = "Mode fond pur",
                subtitle = "Affiche uniquement le fond d’écran (flèche ▼ sur l’accueil)",
                valueText = if (photoCount > 0) "Diaporama ›" else "Lancer ›"
            ) {
                clearSettingsBackdropBlur()
                setScreen(Screen.HOME)
                b.root.post { oledProtection.enterManualPureMode() }
            }
        }

        addGroupChoiceRow(
            card = bgCard,
            key = "readability_veil",
            title = "Voile de lisibilité",
            subtitle = "Assombrit légèrement le fond sous l’heure et les rangées",
            valueProvider = { ReadabilityVeilPolicy.label(prefs.readabilityVeilMode) },
            onStep = { delta ->
                prefs.readabilityVeilMode = ReadabilityVeilPolicy.cycle(prefs.readabilityVeilMode, delta)
                applyBackground()
            }
        )

        addSettingsGroupLabel(list, "Effets visuels")
        val fxCard = createSettingsGroupCard(list)

        var effectRowRef: ItemSettingsGroupRowBinding? = null
        var perfRowRef: ItemSettingsGroupRowBinding? = null

        bindGroupToggleRow(
            card = fxCard,
            key = "snow_enabled_toggle",
            title = "Flocons",
            subtitle = "Active les particules de neige sur l’écran d’accueil",
            checkedProvider = {
                prefs.seasonalEffectsEnabled && prefs.seasonalEffectMode != LauncherPrefs.EFFECT_MODE_OFF
            },
            onToggle = {
                val currentlyOn = prefs.seasonalEffectsEnabled &&
                    prefs.seasonalEffectMode != LauncherPrefs.EFFECT_MODE_OFF
                if (currentlyOn) {
                    prefs.seasonalEffectsEnabled = false
                } else {
                    if (prefs.seasonalEffectMode == LauncherPrefs.EFFECT_MODE_OFF) {
                        prefs.seasonalEffectMode = LauncherPrefs.EFFECT_MODE_WINTER
                    }
                    prefs.seasonalEffectsEnabled = true
                    if (prefs.performanceMode) {
                        prefs.performanceMode = false
                        UiMotion.reducedMotion = false
                        oledProtection.setPerformanceMode(false)
                        perfRowRef?.let { updateGroupToggleInPlace(it, false, animate = true) }
                    }
                }
                applySeasonalOverlay()
                effectRowRef?.rowValue?.text = SeasonalCatalog.effectModeLabel(prefs.seasonalEffectMode)
            }
        )

        effectRowRef = addGroupChoiceRow(
            card = fxCard,
            key = "seasonal_effect_mode",
            title = "Saison & météo en direct",
            subtitle = "Hiver, Printemps, Été, Automne ou selon la météo",
            valueProvider = { SeasonalCatalog.effectModeLabel(prefs.seasonalEffectMode) },
            onStep = { delta ->
                val next = SeasonalCatalog.cycleEffectMode(prefs.seasonalEffectMode, delta)
                prefs.seasonalEffectMode = next
                if (next != LauncherPrefs.EFFECT_MODE_OFF && prefs.performanceMode) {
                    prefs.performanceMode = false
                    UiMotion.reducedMotion = false
                    oledProtection.setPerformanceMode(false)
                    perfRowRef?.let { updateGroupToggleInPlace(it, false, animate = true) }
                }
                applySeasonalOverlay()
                ambientMusic.refreshFromPrefs(userInitiated = false)
            }
        )

        bindGroupToggleRow(
            card = fxCard,
            key = "seasonal_decor",
            title = "Guirlande d’hiver",
            subtitle = "Éclairage discret en haut de l’écran en mode Hiver",
            checkedProvider = { prefs.isGarlandEnabled },
            onToggle = {
                prefs.seasonalDecorMode = if (prefs.isGarlandEnabled) {
                    LauncherPrefs.DECOR_OFF
                } else {
                    LauncherPrefs.DECOR_GARLAND
                }
                applySeasonalOverlay()
            }
        )

        val currentPureSnow = {
            val score = DevicePerfProbe.evaluateNow(this, prefs).score
            prefs.resolveSnowOnlyOnPureBg(score)
        }
        bindGroupToggleRow(
            card = fxCard,
            key = "seasonal_pure_bg_only",
            title = "Flocons fond pur uniquement",
            subtitle = "Masque les flocons quand les tuiles sont affichées",
            checkedProvider = currentPureSnow,
            onToggle = {
                val next = !currentPureSnow()
                prefs.snowOnlyOnPureBgPref = if (next) 1 else 0
                applySeasonalOverlay()
            }
        )

        perfRowRef = bindGroupToggleRow(
            card = fxCard,
            key = "performance_mode_toggle",
            title = "Mode Performance",
            subtitle = "Désactive les effets visuels pour maximiser la fluidité",
            checkedProvider = { prefs.performanceMode },
            onToggle = {
                prefs.performanceMode = !prefs.performanceMode
                UiMotion.reducedMotion = prefs.performanceMode
                oledProtection.setPerformanceMode(prefs.performanceMode)
                applySeasonalOverlay()
                val nextStyle = resolveCurrentSettingsStyle()
                if (nextStyle != currentSettingsStyle) {
                    applySettingsVisualStyle(nextStyle)
                    applySettingsBackdropBlurIfNeeded()
                    refreshSidebarSelectionVisuals()
                    rebuildSettingsRightColumn("performance_mode_toggle")
                }
            }
        )

        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            addSettingsGroupLabel(list, "Protection OLED")
            val oledCard = createSettingsGroupCard(list)
            var delayRowRef: ItemSettingsGroupRowBinding? = null

            bindGroupToggleRow(
                card = oledCard,
                key = "oled_protection_toggle",
                title = "Pixel Shift OLED",
                subtitle = "Décale légèrement l’affichage pour protéger l’écran",
                checkedProvider = { prefs.oledProtectionEnabled },
                onToggle = {
                    prefs.oledProtectionEnabled = !prefs.oledProtectionEnabled
                    oledProtection.setProtectionEnabled(prefs.oledProtectionEnabled)
                    delayRowRef?.root?.visibility = if (prefs.oledProtectionEnabled) View.VISIBLE else View.GONE
                }
            )

            delayRowRef = addGroupChoiceRow(
                card = oledCard,
                key = "oled_pure_delay",
                title = "Délai veille OLED",
                subtitle = "Temps d’inactivité avant de masquer les tuiles",
                valueProvider = { OledProtectionMath.formatDelay(prefs.oledPureDelaySec) },
                onStep = { delta ->
                    val next = OledProtectionMath.stepDelay(prefs.oledPureDelaySec, delta, wrap = true)
                    prefs.oledPureDelaySec = next
                    oledProtection.setAutoPureDelaySeconds(next)
                }
            )
            delayRowRef.root.visibility = if (prefs.oledProtectionEnabled) View.VISIBLE else View.GONE
        }
    }

    // ---------- 2. Diaporama & Photos ----------

    private fun rebuildCategorySlideshow(focusKey: String?) {
        setSettingsHeader(
            title = SettingsCategory.SLIDESHOW.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES),
            subtitle = "Ordre de lecture, qualité d’image et envoi depuis le téléphone"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val photoCount = slideshowController.currentPhotoCount()

        addSettingsGroupLabel(list, "Lecture du diaporama")
        val playCard = createSettingsGroupCard(list)

        bindGroupToggleRow(
            card = playCard,
            key = "slideshow_shuffle_toggle",
            title = "Diaporama aléatoire",
            subtitle = "Mélange les photos sans répétition immédiate",
            checkedProvider = { prefs.slideshowShuffle },
            onToggle = {
                prefs.slideshowShuffle = !prefs.slideshowShuffle
                slideshowController.onShuffleChanged()
            }
        )

        addGroupChoiceRow(
            card = playCard,
            key = "slideshow_interval",
            title = "Intervalle",
            subtitle = "Durée d’affichage de chaque photo",
            valueProvider = { SlideshowMath.formatInterval(prefs.slideshowIntervalSec) },
            onStep = { delta ->
                val next = SlideshowMath.stepInterval(prefs.slideshowIntervalSec, delta, wrap = true)
                prefs.slideshowIntervalSec = next
                slideshowController.onIntervalChanged()
            }
        )

        addSettingsGroupLabel(list, "Qualité d’image")
        val qualityCard = createSettingsGroupCard(list)

        addGroupChoiceRow(
            card = qualityCard,
            key = "photo_denoise_level",
            title = "Niveau de débruitage photo",
            subtitle = "Réduit le grain des photos numériques à l’import",
            valueProvider = { Upscaler4K.DenoiseLevel.fromKey(prefs.photoDenoiseLevel).label },
            onStep = { delta ->
                val next = Upscaler4K.DenoiseLevel.cycle(prefs.photoDenoiseLevel, delta)
                prefs.photoDenoiseLevel = next.key
            }
        )

        addSettingsGroupLabel(list, "Téléphone & Galerie")
        val portalCard = createSettingsGroupCard(list)

        addGroupActionRow(
            card = portalCard,
            key = "import",
            title = "Portail QR téléphone",
            subtitle = if (photoCount > 0) {
                "$photoCount photo(s) enregistrée(s) · envoyer photos et musiques"
            } else {
                "Envoyez des photos et musiques depuis votre téléphone"
            },
            valueText = "Ouvrir ›"
        ) {
            openImportModal(
                anchor = b.settingsView.settingsPanel,
                returnCategory = SettingsCategory.SLIDESHOW,
                returnSubpage = SettingsSubpage.NONE,
                returnFocusKey = "import"
            )
        }

        if (photoCount > 0) {
            addGroupActionRow(
                card = portalCard,
                key = "slideshow_clear",
                title = "Effacer la galerie photo",
                subtitle = "Supprime les photos importées de la TV",
                valueText = "$photoCount photo(s)"
            ) {
                prefs.clearSlideshowPhotos(this)
                if (prefs.bgMode == LauncherPrefs.BG_PHOTO) {
                    prefs.bgMode = LauncherPrefs.BG_AURORA
                }
                applyBackground()
                showToast("Galerie photo effacée")
                rebuildSettingsRightColumn("import")
            }
        }
    }

    // ---------- 3. Sources & Tuiles ----------

    private fun rebuildCategorySources(focusKey: String?) {
        setSettingsHeader(
            title = SettingsCategory.SOURCES.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES),
            subtitle = "Entrées HDMI, barre de son, applications favorites et météo"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()

        addSettingsGroupLabel(list, "Entrées HDMI")
        val hdmiCard = createSettingsGroupCard(list)

        addGroupActionRow(
            card = hdmiCard,
            key = "hdmi_overrides_menu",
            title = "Sources HDMI-CEC & noms",
            subtitle = "Renomme automatiquement vos appareils HDMI",
            valueText = "Configurer ›"
        ) {
            openSettingsSubpage(SettingsSubpage.HDMI_OVERRIDES, "hdmi_overrides_menu", "hdmi_override_back")
        }

        bindGroupToggleRow(
            card = hdmiCard,
            key = "show_soundbar_toggle",
            title = "Afficher la barre de son",
            subtitle = "Affiche ou masque la tuile audio sur la rangée HDMI",
            checkedProvider = { prefs.showSoundbarTile },
            onToggle = {
                prefs.showSoundbarTile = !prefs.showSoundbarTile
                renderConsoles()
            }
        )

        addSettingsGroupLabel(list, "Tuiles & Accueil")
        val tilesCard = createSettingsGroupCard(list)
        val displayedCount = currentDisplayedHomeApps().size

        addGroupActionRow(
            card = tilesCard,
            key = "home_apps_menu",
            title = "Ordre et visibilité des tuiles",
            subtitle = "Choisissez et réorganisez vos applications favorites",
            valueText = "$displayedCount applis ›"
        ) {
            openSettingsSubpage(SettingsSubpage.HOME_APPS, "home_apps_menu", "home_apps_back")
        }

        bindGroupToggleRow(
            card = tilesCard,
            key = "weather_widget_toggle",
            title = "Widget météo sur l’accueil",
            subtitle = "Affiche la température actuelle en haut à droite",
            checkedProvider = { prefs.showWeatherWidget },
            onToggle = {
                prefs.showWeatherWidget = !prefs.showWeatherWidget
                renderWeather(lastWeatherReading)
                if (prefs.showWeatherWidget) refreshWeatherAsync(force = false)
            }
        )

        val curWeatherPreset = WeatherCities.resolveFromPrefs(prefs)
        addGroupActionRow(
            card = tilesCard,
            key = "weather_city",
            title = "Ville météo",
            subtitle = "Choisir la ville affichée sur l’écran d’accueil",
            valueText = "${curWeatherPreset.label} ›"
        ) {
            weatherSearchQuery = ""
            weatherSearchResults = emptyList()
            weatherSearchError = false
            weatherSearchInProgress = false
            openSettingsSubpage(SettingsSubpage.WEATHER_SEARCH, "weather_city", "weather_search_input")
        }
    }

    // ---------- 4. Audio & Ambiance ----------

    private fun rebuildCategoryAudio(focusKey: String?) {
        setSettingsHeader(
            title = SettingsCategory.AUDIO.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES),
            subtitle = "Musique d’ambiance locale et contrôle Spotify TV"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()

        val activeMusicSeason = ambientMusic.activeSeason()
        val playlistTracks = ambientMusic.availableTracks(activeMusicSeason)

        addSettingsGroupLabel(list, "Musique d’ambiance locale")
        val localCard = createSettingsGroupCard(list)

        val musicToggleRow = bindGroupToggleRow(
            card = localCard,
            key = "ambient_music_toggle",
            title = "Musique d’ambiance locale",
            subtitle = if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
                "En pause tant que la source Spotify est sélectionnée"
            } else {
                "Musique douce jouée uniquement sur l’écran d’accueil"
            },
            checkedProvider = { prefs.ambientMusicEnabled },
            onToggle = {
                prefs.ambientMusicEnabled = !prefs.ambientMusicEnabled
                ambientMusic.refreshFromPrefs(userInitiated = true)
            }
        )

        addGroupChoiceRow(
            card = localCard,
            key = "ambient_music_volume",
            title = "Volume local dédié",
            subtitle = "Volume de la musique de fond du launcher",
            valueProvider = {
                val cur = prefs.ambientMusicVolumePercent
                if (cur == 0) "0 % (Muet)" else "$cur %"
            },
            onStep = { delta ->
                val next = AmbientMusicMath.stepVolume(prefs.ambientMusicVolumePercent, delta, wrap = true)
                if (next != prefs.ambientMusicVolumePercent) {
                    prefs.ambientMusicVolumePercent = next
                    ambientMusic.applyVolumeNow()
                    ambientMusic.refreshFromPrefs(userInitiated = true)
                }
            }
        )

        addSettingsGroupLabel(list, "Playlist & Lecture")
        val playlistCard = createSettingsGroupCard(list)

        var trackRowRef: ItemSettingsGroupRowBinding? = null
        var autoSeasonalRowRef: ItemSettingsGroupRowBinding? = null
        var customAudioRowRef: ItemSettingsGroupRowBinding? = null

        val seasonSub = {
            val s = ambientMusic.activeSeason()
            val tracks = ambientMusic.availableTracks(s)
            if (prefs.ambientMusicAutoSeasonal) {
                "Saison active : ${SeasonalCatalog.label(s)} (${tracks.size} piste(s))"
            } else {
                "Toutes saisons (${tracks.size} piste(s))"
            }
        }

        autoSeasonalRowRef = bindGroupToggleRow(
            card = playlistCard,
            key = "ambient_music_auto_seasonal",
            title = "Playlist saisonnière",
            subtitle = seasonSub(),
            checkedProvider = { prefs.ambientMusicAutoSeasonal },
            onToggle = {
                val hadTracks = playlistTracks.isNotEmpty()
                prefs.ambientMusicAutoSeasonal = !prefs.ambientMusicAutoSeasonal
                ambientMusic.refreshFromPrefs(userInitiated = true)
                val s = ambientMusic.activeSeason()
                val newTracks = ambientMusic.availableTracks(s)
                if (hadTracks == newTracks.isNotEmpty()) {
                    autoSeasonalRowRef?.rowSub?.text = seasonSub()
                    trackRowRef?.rowValue?.text = ambientMusic.currentTrack(s)?.title ?: "—"
                    val customCnt = newTracks.count { it.isCustom }
                    customAudioRowRef?.rowSub?.text = if (customCnt > 0) {
                        "$customCnt piste(s) ajoutée(s)"
                    } else {
                        "Importer des fichiers audio depuis la TV"
                    }
                } else {
                    rebuildSettingsRightColumn("ambient_music_auto_seasonal")
                }
            }
        )

        if (playlistTracks.isNotEmpty()) {
            addGroupChoiceRow(
                card = playlistCard,
                key = "ambient_music_mode",
                title = "Mode de lecture",
                subtitle = "Enchaînement, aléatoire ou boucle sur la piste",
                valueProvider = { AmbientMusicMath.modeLabel(prefs.ambientMusicMode) },
                onStep = { delta ->
                    val nextMode = AmbientMusicMath.cycleMode(prefs.ambientMusicMode, delta)
                    prefs.ambientMusicMode = nextMode
                    ambientMusic.refreshFromPrefs(userInitiated = true)
                }
            )

            trackRowRef = addGroupChoiceRow(
                card = playlistCard,
                key = "ambient_music_track",
                title = "Piste active",
                subtitle = "Appuyez sur OK pour changer de morceau",
                valueProvider = { ambientMusic.currentTrack(ambientMusic.activeSeason())?.title ?: "—" },
                onStep = { delta ->
                    val wasEnabled = prefs.ambientMusicEnabled
                    prefs.ambientMusicEnabled = true
                    ambientMusic.selectTrackByDelta(delta)
                    if (!wasEnabled) {
                        updateGroupToggleInPlace(musicToggleRow, true, animate = true)
                    }
                }
            )
        }

        val customTracksCount = playlistTracks.count { it.isCustom }
        customAudioRowRef = addGroupActionRow(
            card = playlistCard,
            key = "ambient_music_custom",
            title = "Gérer la playlist & fichiers TV",
            subtitle = if (customTracksCount > 0) {
                "$customTracksCount piste(s) ajoutée(s)"
            } else {
                "Importer des fichiers audio depuis la TV"
            },
            valueText = "Ouvrir ›"
        ) {
            onChooseCustomAudioClicked()
        }

        addSettingsGroupLabel(list, "Spotify TV (Optionnel)")
        val spotifyCard = createSettingsGroupCard(list)

        addGroupChoiceRow(
            card = spotifyCard,
            key = "ambient_audio_source",
            title = "Source audio",
            subtitle = "Musiques locales ou mini-contrôleur Spotify",
            valueProvider = {
                if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) "Spotify" else "Musiques locales"
            },
            onStep = {
                prefs.audioSource = if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
                    LauncherPrefs.AUDIO_SOURCE_LOCAL
                } else {
                    LauncherPrefs.AUDIO_SOURCE_SPOTIFY
                }
                syncAudioConflictAndSpotifyUi()
                rebuildSettingsRightColumn("ambient_audio_source")
            }
        )

        if (spotifyController.isCloudOAuthMode) {
            val spotifyConnected = spotifyController.isConnected
            addGroupActionRow(
                card = spotifyCard,
                key = "spotify_account",
                title = if (spotifyConnected) "Compte Spotify connecté" else "Connecter Spotify",
                subtitle = if (spotifyConnected) "OK pour déconnecter" else "Connexion rapide via QR code téléphone",
                valueText = if (spotifyConnected) "Déconnecter" else "QR ›"
            ) {
                if (spotifyController.isConnected) {
                    spotifyController.disconnect()
                    showToast("Spotify déconnecté")
                    rebuildSettingsRightColumn("spotify_account")
                } else {
                    openImportModal(
                        anchor = b.settingsView.settingsPanel,
                        returnCategory = SettingsCategory.AUDIO,
                        returnSubpage = SettingsSubpage.NONE,
                        returnFocusKey = "spotify_account",
                        initialTab = "spotify"
                    )
                }
            }
        } else {
            val spotifyInstalled = spotifyController.isSpotifyTvInstalled
            val notifGranted = spotifyController.isNotificationAccessGranted
            when {
                !spotifyInstalled -> addGroupActionRow(
                    card = spotifyCard,
                    key = "spotify_account",
                    title = "Installer Spotify TV",
                    subtitle = "Requis pour afficher le mini-contrôleur Spotify",
                    valueText = "Play Store ›"
                ) {
                    if (!spotifyController.openSpotifyPlayStore()) {
                        showToast("Play Store indisponible — installez Spotify TV")
                    }
                }
                !notifGranted -> addGroupActionRow(
                    card = spotifyCard,
                    key = "spotify_account",
                    title = "Autoriser Spotify TV",
                    subtitle = "Permet d’afficher le titre en cours et les contrôles",
                    valueText = "Autoriser ›"
                ) {
                    if (!spotifyController.openNotificationAccessSettings()) {
                        showToast("Menu masqué sur cette TV")
                    }
                }
                else -> addGroupActionRow(
                    card = spotifyCard,
                    key = "spotify_account",
                    title = "Spotify TV prêt",
                    subtitle = "Contrôle actif sur l’accueil · OK pour ouvrir Spotify",
                    valueText = "Actif ✓"
                ) {
                    ambientMusic.setSuppressedBySpotify(true)
                    if (!spotifyController.launchSpotifyTvApp()) {
                        spotifyController.openSpotifyPlayStore()
                    }
                }
            }
        }
    }

    // ---------- 5. Général & Système ----------

    private fun rebuildCategorySystem(focusKey: String?) {
        setSettingsHeader(
            title = SettingsCategory.SYSTEM.displayTitle(FlavorConfig.ENABLE_OLED_FEATURES),
            subtitle = "Affichage adaptatif, sauvegarde, mises à jour et informations"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()

        addSettingsGroupLabel(list, "Affichage & Performance")
        val perfCard = createSettingsGroupCard(list)

        val autoPerf = DevicePerfProbe.evaluateNow(this, prefs)
        val styleLabel = SettingsStyleResolver.styleLabel(currentSettingsStyle)

        addGroupActionRow(
            card = perfCard,
            key = "tv_health_menu",
            title = "Score GPU & santé TV",
            subtitle = "Mémoire libre, fluidité et état de la TV en direct",
            valueText = "${autoPerf.score}/${autoPerf.maxScore} · $styleLabel ›"
        ) {
            openSettingsSubpage(SettingsSubpage.TV_HEALTH, "tv_health_menu", "health_back")
        }

        addGroupChoiceRow(
            card = perfCard,
            key = "settings_ui_style",
            title = "Style d’interface",
            subtitle = "Adapte le rendu selon la puissance de la TV",
            valueProvider = { SettingsStyleResolver.overrideLabel(prefs.settingsUiStyle) },
            onStep = { delta ->
                prefs.settingsUiStyle = SettingsStyleResolver.cycleOverride(prefs.settingsUiStyle, delta)
                val nextStyle = resolveCurrentSettingsStyle()
                applySettingsVisualStyle(nextStyle)
                applySettingsBackdropBlurIfNeeded()
                refreshSidebarSelectionVisuals()
                rebuildSettingsRightColumn("settings_ui_style")
            }
        )

        addSettingsGroupLabel(list, "Sauvegarde")
        val backupCard = createSettingsGroupCard(list)

        addGroupActionRow(
            card = backupCard,
            key = "config_export",
            title = "Exporter la configuration (.json)",
            subtitle = "Sauvegarde vos préférences dans ${ConfigBackupManager.BACKUP_FILENAME}",
            valueText = "Exporter"
        ) {
            exportConfigJsonAsync()
        }

        val existingBackup = ConfigBackupManager.findImportableBackupFile(this)
        addGroupActionRow(
            card = backupCard,
            key = "config_import",
            title = "Importer une configuration (.json)",
            subtitle = if (existingBackup != null) {
                "Restaurer depuis ${existingBackup.name}"
            } else {
                "Restaure un fichier ${ConfigBackupManager.BACKUP_FILENAME}"
            },
            valueText = "Importer"
        ) {
            importConfigJsonAsync()
        }

        addGroupActionRow(
            card = backupCard,
            key = "launch_onboarding",
            title = "Assistant de démarrage",
            subtitle = "Reconfigurer météo, applis, musique et ports HDMI",
            valueText = "Lancer ›"
        ) {
            clearSettingsBackdropBlur()
            openOnboarding()
        }

        addSettingsGroupLabel(list, "Démarrage & Démo")
        val introCard = createSettingsGroupCard(list)

        val triggerLabel = { t: String ->
            when (t) {
                LauncherPrefs.WELCOME_TRIGGER_FIRST_LAUNCH -> "Premier lancement"
                LauncherPrefs.WELCOME_TRIGGER_OFF -> "Désactivée"
                else -> "À chaque démarrage"
            }
        }
        addGroupChoiceRow(
            card = introCard,
            key = "welcome_anim_trigger",
            title = "Animation de bienvenue",
            subtitle = "Interruptible à tout moment avec la télécommande",
            valueProvider = { triggerLabel(prefs.welcomeAnimTrigger) },
            onStep = { delta ->
                val opts = LauncherPrefs.WELCOME_TRIGGERS
                val idx = opts.indexOf(prefs.welcomeAnimTrigger).coerceAtLeast(0)
                prefs.welcomeAnimTrigger = opts[((idx + delta) % opts.size + opts.size) % opts.size]
            }
        )

        addGroupChoiceRow(
            card = introCard,
            key = "welcome_anim_mode",
            title = "Qualité de l’animation",
            subtitle = "S’adapte automatiquement aux capacités de la TV",
            valueProvider = { DevicePerfScorer.formatModeLabel(prefs.welcomeAnimMode) },
            onStep = { delta ->
                val modes = LauncherPrefs.WELCOME_MODES
                val curIdx = modes.indexOf(prefs.welcomeAnimMode).coerceAtLeast(0)
                prefs.welcomeAnimMode = modes[((curIdx + delta) % modes.size + modes.size) % modes.size]
            }
        )

        addGroupActionRow(
            card = introCard,
            key = "welcome_anim_replay",
            title = "Rejouer l’animation d’accueil",
            subtitle = "Aperçu immédiat sur votre écran",
            valueText = "Lire ›"
        ) {
            clearSettingsBackdropBlur()
            setScreen(Screen.HOME)
            val forced = when (prefs.welcomeAnimMode) {
                LauncherPrefs.WELCOME_MODE_FALLBACK -> WelcomeAnimDecision.FALLBACK
                LauncherPrefs.WELCOME_MODE_OFF -> WelcomeAnimDecision.FULL
                else -> null
            }
            b.root.post { maybePlayWelcomeAnimation(forced, triggerSource = "replay") }
        }

        addGroupActionRow(
            card = introCard,
            key = "demo_video_replay",
            title = "Rejouer la vidéo de démo",
            subtitle = "Présentation produit en haute définition",
            valueText = "Lire ›"
        ) {
            b.root.post { replayDemoVideoFromSettings() }
        }

        addSettingsGroupLabel(list, "Mises à jour & Système")
        val sysCard = createSettingsGroupCard(list)

        val avail = otaAvailableRelease
        addGroupActionRow(
            card = sysCard,
            key = "ota_check",
            title = when {
                otaDownloading -> "Téléchargement de la mise à jour…"
                otaChecking -> "Vérification des mises à jour…"
                avail != null -> "Installer la version v${avail.versionName}"
                else -> "Vérifier les mises à jour (OTA)"
            },
            subtitle = when {
                otaDownloading -> "Téléchargement en cours : $otaDownloadPercent %"
                otaStatusText != null -> otaStatusText
                avail != null && avail.changelog.isNotBlank() -> avail.changelog
                else -> "Recherche manuelle d’une nouvelle version"
            },
            valueText = when {
                otaDownloading -> "$otaDownloadPercent %"
                otaChecking -> "…"
                avail != null -> "Installer ›"
                else -> "Vérifier"
            }
        ) {
            if (otaChecking || otaDownloading) return@addGroupActionRow
            val existingApk = otaDownloadedApk
            if (avail != null && existingApk != null && existingApk.isFile) {
                installOtaApk(existingApk)
            } else if (avail != null) {
                downloadAndInstallOta(avail)
            } else {
                checkOtaUpdateAsync()
            }
        }

        addGroupActionRow(
            card = sysCard,
            key = "app_version_info",
            title = "Version",
            subtitle = getString(R.string.app_name),
            valueText = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        ) {
            showToast("${getString(R.string.app_name)} · v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        }

        addGroupActionRow(
            card = sysCard,
            key = "sys_all",
            title = "Toutes les applications",
            subtitle = "Ouvre la liste complète des applications installées",
            valueText = "Ouvrir ›"
        ) {
            clearSettingsBackdropBlur()
            openDrawer()
        }

        addGroupActionRow(
            card = sysCard,
            key = "sys_android",
            title = "Paramètres Android TV",
            subtitle = "Réglages système du téléviseur",
            valueText = "Ouvrir ›"
        ) {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                .onFailure { showToast("Paramètres système indisponibles") }
        }
    }

    // ---------- Sous-page : Santé TV & Score GPU ----------

    private fun rebuildTvHealthList(focusKey: String?) {
        setSettingsHeader(
            title = "Score GPU & santé TV",
            subtitle = "Mesures en direct de votre téléviseur"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()

        val navCard = createSettingsGroupCard(list)
        addSettingsBackRow(navCard, "health_back", "Général & Système") {
            popSettingsSubpage()
        }

        addSettingsGroupLabel(list, "État en direct")
        val metricsCard = createSettingsGroupCard(list)

        val ramRow = addGroupActionRow(metricsCard, "health_ram", "Mémoire vive", "…", "…") {}
        healthRamRowRef = ramRow

        val fpsRow = addGroupActionRow(metricsCard, "health_fps", "Fluidité de l’affichage", "…", "…") {}
        healthFpsRowRef = fpsRow

        val gpuRow = addGroupActionRow(metricsCard, "health_gpu", "Score graphique", "…", "…") {}
        healthGpuRowRef = gpuRow

        val oledRow = addGroupActionRow(metricsCard, "health_oled", "Protection d’écran", "…", "…") {}
        healthOledRowRef = oledRow

        addSettingsGroupLabel(list, "Actions")
        val actionsCard = createSettingsGroupCard(list)

        val recalcRow = addGroupActionRow(
            card = actionsCard,
            key = "health_recalc_gpu",
            title = "Recalculer le score graphique",
            subtitle = "Relance l’analyse de performance de la TV",
            valueText = "Recalculer ↻"
        ) {
            DevicePerfProbe.recalibrateNow(applicationContext, prefs, executor) { result ->
                mainHandler.post {
                    updateTvHealthRowsInPlace()
                    applySeasonalOverlay()
                    val nextStyle = resolveCurrentSettingsStyle()
                    if (nextStyle != currentSettingsStyle) {
                        applySettingsVisualStyle(nextStyle)
                        applySettingsBackdropBlurIfNeeded()
                        refreshSidebarSelectionVisuals()
                        rebuildSettingsRightColumn("health_recalc_gpu")
                    }
                    showToast("Score graphique : ${result.score}/${result.maxScore}")
                }
            }
        }
        recalcRow.root.tag = "health_recalc_gpu"

        updateTvHealthRowsInPlace()
        startHealthMonitoring()
    }

    private fun rebuildHomeAppsPickerList(focusKey: String? = "home_apps_back") {
        setSettingsHeader(
            title = "Applications favorites",
            subtitle = "OK pour afficher ou masquer · ▶ pour avancer dans l’ordre"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        val navCard = createSettingsGroupCard(list)
        addSettingsBackRow(navCard, "home_apps_back", "Sources & Tuiles") {
            popSettingsSubpage()
        }

        if (installedApps.isEmpty()) {
            val loadingCard = createSettingsGroupCard(list)
            addGroupActionRow(loadingCard, "home_apps_loading", "Chargement des applications…", null, null) {}
            return
        }

        val currentOrdered = currentDisplayedHomeApps().map { it.packageName }
        val currentSet = currentOrdered.toSet()
        val byPkg = installedApps.associateBy { it.packageName }
        val pinnedApps = currentOrdered.mapNotNull { byPkg[it] }
        val otherApps = installedApps.filter { it.packageName !in currentSet }

        addSettingsGroupLabel(list, "Affichées sur l’accueil (${pinnedApps.size})")
        val pinnedCard = createSettingsGroupCard(list)
        if (pinnedApps.isEmpty()) {
            addGroupActionRow(
                pinnedCard,
                "home_apps_empty",
                "Aucune application épinglée",
                "Appuyez sur OK sur une application ci-dessous pour l’ajouter",
                null
            ) {}
        } else {
            pinnedApps.forEachIndexed { idx, app ->
                val rowKey = "fav_app_${app.packageName}"
                addDividerIfNeeded(pinnedCard)
                val row = ItemSettingsGroupRowBinding.inflate(inflater, pinnedCard, false)
                bindGroupAppPreviewIcon(row, app, density)
                row.rowLabel.text = app.matchedSpec?.label ?: app.label
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = "#${idx + 1} · OK : masquer · ▶ : déplacer"
                row.rowValue.visibility = View.VISIBLE
                row.rowValue.text = if (idx < pinnedApps.lastIndex) "#${idx + 1} ▶" else "#${idx + 1}"
                row.rowCheck.visibility = View.VISIBLE

                row.root.setOnClickListener {
                    val updated = PinnedAppsMath.toggle(currentOrdered, app.packageName)
                    prefs.pinnedAppPackages = updated
                    renderHomeApps()
                    rebuildSettingsRightColumn(rowKey)
                }
                row.root.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        val delta = if (idx < pinnedApps.lastIndex) 1 else -idx
                        if (delta != 0) {
                            prefs.pinnedAppPackages = PinnedAppsMath.move(currentOrdered, app.packageName, delta)
                            renderHomeApps()
                            rebuildSettingsRightColumn(rowKey)
                        }
                        return@setOnKeyListener true
                    }
                    false
                }
                bindGroupRowFocus(row, rowKey)
                pinnedCard.addView(row.root)
            }
        }

        if (otherApps.isNotEmpty()) {
            addSettingsGroupLabel(list, "Autres applications (${otherApps.size})")
            val otherCard = createSettingsGroupCard(list)
            for (app in otherApps) {
                val rowKey = "fav_app_${app.packageName}"
                addDividerIfNeeded(otherCard)
                val row = ItemSettingsGroupRowBinding.inflate(inflater, otherCard, false)
                bindGroupAppPreviewIcon(row, app, density)
                row.rowLabel.text = app.matchedSpec?.label ?: app.label
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = "OK : ajouter sur l’accueil"
                row.root.setOnClickListener {
                    val updated = PinnedAppsMath.toggle(currentOrdered, app.packageName)
                    prefs.pinnedAppPackages = updated
                    renderHomeApps()
                    rebuildSettingsRightColumn(rowKey)
                }
                bindGroupRowFocus(row, rowKey)
                otherCard.addView(row.root)
            }
        }

        addSettingsGroupLabel(list, "Réinitialisation")
        val resetCard = createSettingsGroupCard(list)
        addGroupActionRow(
            card = resetCard,
            key = "home_apps_reset",
            title = "Réinitialiser la sélection par défaut",
            subtitle = "Restaure les applications recommandées",
            valueText = "Rétablir"
        ) {
            prefs.resetPinnedApps()
            renderHomeApps()
            showToast("Sélection par défaut restaurée")
            rebuildSettingsRightColumn("home_apps_back")
        }
    }

    private fun bindGroupAppPreviewIcon(
        row: ItemSettingsGroupRowBinding,
        app: LauncherConfig.InstalledApp,
        density: Float
    ) {
        row.rowPreview.visibility = View.VISIBLE
        row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = (2 * density).toInt()
        row.rowPreview.setPadding(pad, pad, pad, pad)
        val spec = app.matchedSpec
        if (spec != null) {
            row.rowPreview.tag = null
            row.rowPreview.background = spec.bg.toDrawable(4f * density, 1)
            if (spec.wordmark == null) {
                row.rowPreview.setImageResource(spec.iconRes)
            } else {
                row.rowPreview.setImageDrawable(null)
            }
        } else {
            row.rowPreview.setBackgroundColor(0xFF1F222B.toInt())
            val cached = homeVisualCache[app.packageName]?.drawable
            if (cached != null) {
                row.rowPreview.tag = null
                row.rowPreview.setImageDrawable(cached)
            } else {
                row.rowPreview.tag = app.packageName
                row.rowPreview.setImageResource(R.drawable.ic_all_apps)
                val pkg = app.packageName
                val actName = app.activityName
                executor.execute {
                    val visual = AppRepository.loadAppVisual(
                        context = applicationContext,
                        packageName = pkg,
                        activityName = actName,
                        computeDominantColor = false
                    )
                    val drawable = visual.drawable ?: return@execute
                    mainHandler.post {
                        if (!isDestroyed && row.rowPreview.tag == pkg && row.root.isAttachedToWindow) {
                            row.rowPreview.setImageDrawable(drawable)
                        }
                    }
                }
            }
        }
    }

    private fun bindAppPreviewIcon(
        row: ItemSettingsRowBinding,
        app: LauncherConfig.InstalledApp,
        density: Float
    ) {
        row.rowPreview.visibility = View.VISIBLE
        row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = (2 * density).toInt()
        row.rowPreview.setPadding(pad, pad, pad, pad)
        val spec = app.matchedSpec
        if (spec != null) {
            row.rowPreview.tag = null
            row.rowPreview.background = spec.bg.toDrawable(4f * density, 1)
            if (spec.wordmark == null) {
                row.rowPreview.setImageResource(spec.iconRes)
            } else {
                row.rowPreview.setImageDrawable(null)
            }
        } else {
            row.rowPreview.setBackgroundColor(0xFF1F222B.toInt())
            val cached = homeVisualCache[app.packageName]?.drawable
            if (cached != null) {
                row.rowPreview.tag = null
                row.rowPreview.setImageDrawable(cached)
            } else {
                row.rowPreview.tag = app.packageName
                row.rowPreview.setImageResource(R.drawable.ic_all_apps)
                val pkg = app.packageName
                val actName = app.activityName
                executor.execute {
                    val visual = AppRepository.loadAppVisual(
                        context = applicationContext,
                        packageName = pkg,
                        activityName = actName,
                        computeDominantColor = false
                    )
                    val drawable = visual.drawable ?: return@execute
                    mainHandler.post {
                        if (!isDestroyed && row.rowPreview.tag == pkg && row.root.isAttachedToWindow) {
                            row.rowPreview.setImageDrawable(drawable)
                        }
                    }
                }
            }
        }
    }

    // ---------- Sélection fichier audio personnalisé (stockage TV) ----------

    private fun onChooseCustomAudioClicked() {
        if (AmbientMusicController.hasRealDocumentPicker(this)) {
            launchAudioDocumentPicker()
            return
        }
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            openTvAudioPickerSubmenu()
        } else {
            audioPermissionLauncher.launch(perm)
        }
    }

    private fun launchAudioDocumentPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("audio/mpeg", "audio/ogg", "audio/wav", "audio/mp4", "audio/aac", "audio/flac", "audio/*")
            )
        }
        runCatching {
            audioDocumentPickerLauncher.launch(intent)
        }.onFailure {
            openTvAudioPickerSubmenu()
        }
    }

    private fun openTvAudioPickerSubmenu() {
        audioScanInProgress = true
        scannedAudioCandidates = emptyList()
        openSettingsSubpage(SettingsSubpage.AUDIO_PICKER, "ambient_music_custom", "audio_pick_back")

        executor.execute {
            val found = AmbientMusicController.scanTvStorageAudio(applicationContext)
            mainHandler.post {
                audioScanInProgress = false
                scannedAudioCandidates = found
                if (currentScreen == Screen.SETTINGS && settingsSubpage == SettingsSubpage.AUDIO_PICKER) {
                    val focus = if (found.isNotEmpty()) "audio_cand_0" else "audio_track_0"
                    rebuildSettingsRightColumn(focus)
                }
            }
        }
    }

    private fun rebuildHdmiOverridesList(focusKey: String? = "hdmi_override_back") {
        setSettingsHeader(
            title = "Sources HDMI-CEC & noms",
            subtitle = "Attribuez un port HDMI et un type d’appareil"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val previewStrokePx = (1f * density).toInt().coerceAtLeast(1)

        val navCard = createSettingsGroupCard(list)
        addSettingsBackRow(navCard, "hdmi_override_back", "Sources & Tuiles") {
            popSettingsSubpage()
        }

        addSettingsGroupLabel(list, "Ports HDMI sur l’accueil")
        val portsCard = createSettingsGroupCard(list)
        val portStatesCount = LauncherConfig.MAX_HDMI_PORTS + 1
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            val rowKey = "console_${console.id}"
            addDividerIfNeeded(portsCard)
            val row = ItemSettingsGroupRowBinding.inflate(inflater, portsCard, false)
            val cp = (3 * density).toInt()
            row.rowPreview.visibility = View.VISIBLE
            row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
            row.rowPreview.setPadding(cp, cp, cp, cp)
            row.rowLabel.text = console.label
            row.rowValue.visibility = View.VISIBLE

            val refreshConsoleRow = {
                val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
                val state = if (port > 0) hdmiStates[port] else null
                val cecName = state?.cecDeviceName
                val manualKey = prefs.getHdmiStyleOverride(console.id)
                val (resolvedStyle, resolvedName) = if (LauncherConfig.DYNAMIC_CEC_LABELS) {
                    HdmiCecStyleResolver.resolveWithOverride(cecName, manualKey)
                } else {
                    null to null
                }
                row.rowPreview.background = (resolvedStyle?.bg ?: console.bg).toDrawable(4f * density, previewStrokePx)
                row.rowPreview.setImageResource(resolvedStyle?.iconRes ?: console.iconRes)
                if (LauncherConfig.DYNAMIC_CEC_LABELS && !resolvedName.isNullOrBlank()) {
                    row.rowSub.visibility = View.VISIBLE
                    row.rowSub.text = resolvedName
                } else {
                    row.rowSub.visibility = View.GONE
                }
                row.rowValue.text = if (port > 0) "HDMI $port" else "Masquée"
            }
            refreshConsoleRow()

            val cycle = { delta: Int ->
                val cur = prefs.getHdmiPort(console.id, console.defaultHdmi)
                val next = (cur + delta + portStatesCount) % portStatesCount
                prefs.setHdmiPort(console.id, next)
                refreshConsoleRow()
                renderConsoles()
            }
            row.root.setOnClickListener { cycle(1) }
            row.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycle(1)
                    return@setOnKeyListener true
                }
                false
            }
            bindGroupRowFocus(row, rowKey)
            portsCard.addView(row.root)
        }

        addSettingsGroupLabel(list, "Appareil & icône par port")
        val styleCard = createSettingsGroupCard(list)
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            val rowKey = "hdmi_style_${console.id}"
            addDividerIfNeeded(styleCard)
            val row = ItemSettingsGroupRowBinding.inflate(inflater, styleCard, false)
            val cp = (3 * density).toInt()
            row.rowPreview.visibility = View.VISIBLE
            row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
            row.rowPreview.setPadding(cp, cp, cp, cp)
            row.rowSub.visibility = View.VISIBLE
            row.rowValue.visibility = View.VISIBLE

            val refreshHdmiOverrideRow = {
                val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
                val manualKey = prefs.getHdmiStyleOverride(console.id)
                val state = if (port > 0) hdmiStates[port] else null
                val (resolvedStyle, resolvedName) = HdmiCecStyleResolver.resolveWithOverride(state?.cecDeviceName, manualKey)
                row.rowPreview.background = (resolvedStyle?.bg ?: console.bg).toDrawable(4f * density, previewStrokePx)
                row.rowPreview.setImageResource(resolvedStyle?.iconRes ?: console.iconRes)
                row.rowLabel.text = if (port > 0) "HDMI $port" else "${console.label} (masquée)"
                row.rowSub.text = resolvedName?.let { "Affiché : $it" } ?: "Détection automatique"
                row.rowValue.text = HdmiCecStyleResolver.presetLabel(manualKey)
            }
            refreshHdmiOverrideRow()

            val cycleStyle = { delta: Int ->
                val next = HdmiCecStyleResolver.cyclePresetKey(prefs.getHdmiStyleOverride(console.id), delta)
                prefs.setHdmiStyleOverride(console.id, next)
                refreshHdmiOverrideRow()
                renderConsoles()
            }
            row.root.setOnClickListener { cycleStyle(1) }
            row.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycleStyle(1)
                    return@setOnKeyListener true
                }
                false
            }
            bindGroupRowFocus(row, rowKey)
            styleCard.addView(row.root)
        }
    }

    private fun rebuildAudioPickerList(focusKey: String? = "audio_pick_back") {
        setSettingsHeader(
            title = "Playlist audio",
            subtitle = "Pistes saisonnières et import depuis la TV"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)

        val navCard = createSettingsGroupCard(list)
        addSettingsBackRow(navCard, "audio_pick_back", "Audio & Ambiance") {
            popSettingsSubpage()
        }

        val activeSeason = ambientMusic.activeSeason()
        val tracks = ambientMusic.availableTracks(activeSeason)
        val activeTrackId = ambientMusic.currentTrack(activeSeason)?.id
        val headerTitle = if (prefs.ambientMusicAutoSeasonal) {
            "Playlist ${SeasonalCatalog.label(activeSeason)} (${tracks.size})"
        } else {
            "Playlist complète (${tracks.size})"
        }
        addSettingsGroupLabel(list, headerTitle)
        val tracksCard = createSettingsGroupCard(list)
        tracks.forEachIndexed { idx, track ->
            val rowKey = "audio_track_$idx"
            addDividerIfNeeded(tracksCard)
            val row = ItemSettingsGroupRowBinding.inflate(inflater, tracksCard, false)
            row.rowLabel.text = track.title
            row.rowSub.visibility = View.VISIBLE
            val origin = if (track.isCustom) "Piste personnalisée" else "Piste intégrée"
            row.rowSub.text = "$origin · ${AmbientMusicMath.seasonTagLabel(track.seasonTag)}"
            row.rowCheck.visibility = if (track.id == activeTrackId) View.VISIBLE else View.GONE
            row.root.setOnClickListener {
                prefs.ambientMusicEnabled = true
                ambientMusic.selectTrack(track.id)
                showToast("Lecture : ${track.title}")
                rebuildSettingsRightColumn(rowKey)
            }
            bindGroupRowFocus(row, rowKey)
            tracksCard.addView(row.root)
        }

        val missingSlots = ambientMusic.missingSlotsForActiveSeason()
        if (missingSlots.isNotEmpty()) {
            addSettingsGroupLabel(list, "Pistes recommandées à ajouter")
            val slotsCard = createSettingsGroupCard(list)
            missingSlots.forEachIndexed { idx, slot ->
                val slotKey = "audio_slot_$idx"
                addGroupActionRow(
                    card = slotsCard,
                    key = slotKey,
                    title = slot.title,
                    subtitle = "Envoyer depuis le téléphone (${AmbientMusicMath.seasonTagLabel(slot.seasonTag)})",
                    valueText = "QR ›"
                ) {
                    openImportModal(
                        anchor = b.settingsView.settingsPanel,
                        returnCategory = SettingsCategory.AUDIO,
                        returnSubpage = SettingsSubpage.AUDIO_PICKER,
                        returnFocusKey = slotKey
                    )
                }
            }
        }

        if (prefs.hasCustomAudio(this)) {
            addSettingsGroupLabel(list, "Gestion")
            val clearCard = createSettingsGroupCard(list)
            addGroupActionRow(
                card = clearCard,
                key = "audio_clear_custom",
                title = "Supprimer les pistes importées",
                subtitle = "Conserve uniquement les pistes intégrées",
                valueText = "Supprimer"
            ) {
                prefs.clearCustomAudio(this)
                prefs.ambientMusicTrackId = ""
                ambientMusic.refreshFromPrefs(userInitiated = true)
                showToast("Pistes importées supprimées")
                rebuildSettingsRightColumn("audio_track_0")
            }
        }

        addSettingsGroupLabel(list, "Ajouter depuis la TV")
        val scanCard = createSettingsGroupCard(list)
        when {
            audioScanInProgress -> {
                addGroupActionRow(
                    scanCard,
                    "audio_pick_loading",
                    "Recherche de fichiers audio…",
                    "Dossiers Music et Download",
                    null
                ) {}
            }
            scannedAudioCandidates.isEmpty() -> {
                addGroupActionRow(
                    scanCard,
                    "audio_pick_empty",
                    "Aucun fichier audio détecté",
                    "Copiez vos fichiers .mp3 ou .ogg dans le dossier Music de la TV",
                    "Actualiser"
                ) {
                    openTvAudioPickerSubmenu()
                }
            }
            else -> {
                scannedAudioCandidates.forEachIndexed { idx, cand ->
                    val rowKey = "audio_cand_$idx"
                    addGroupActionRow(
                        card = scanCard,
                        key = rowKey,
                        title = cand.displayName,
                        subtitle = "${cand.sourceLabel} · OK pour ajouter à la playlist",
                        valueText = "Ajouter"
                    ) {
                        val targetSeason = if (prefs.ambientMusicAutoSeasonal) {
                            AmbientMusicMath.seasonTagFor(ambientMusic.activeSeason())
                        } else {
                            AmbientMusicMath.SEASON_ALL
                        }
                        importCustomAudioAsync(
                            uri = cand.uri,
                            file = cand.file,
                            fallbackName = cand.displayName,
                            seasonTag = targetSeason
                        )
                    }
                }
            }
        }
    }

    private fun findSettingsRowByTag(container: ViewGroup, focusKey: String?): View? {
        val all = ArrayList<View>()
        collectFocusableRows(container, all)
        return if (!focusKey.isNullOrBlank()) {
            all.firstOrNull { it.tag == focusKey } ?: all.firstOrNull()
        } else {
            all.firstOrNull()
        }
    }

    private fun focusSettingsContentRow(focusKey: String?) {
        val list = b.settingsView.settingsList
        if (findSettingsRowByTag(list, focusKey)?.requestFocus() == true) {
            return
        }
        list.post {
            if (currentScreen != Screen.SETTINGS || settingsFocusZone != SettingsFocusZone.CONTENT) {
                return@post
            }
            findSettingsRowByTag(list, focusKey)?.requestFocus()
        }
    }

    private fun focusSettingsRowByTag(container: ViewGroup, focusKey: String?) {
        container.post {
            findSettingsRowByTag(container, focusKey)?.requestFocus()
        }
    }

    private fun importCustomAudioAsync(
        uri: Uri? = null,
        file: File? = null,
        fallbackName: String? = null,
        seasonTag: String = AmbientMusicMath.SEASON_ALL
    ) {
        showToast("Ajout à la playlist…")
        executor.execute {
            val result = AmbientMusicController.importCustomAudio(
                context = applicationContext,
                prefs = prefs,
                uri = uri,
                file = file,
                fallbackName = fallbackName,
                seasonTag = seasonTag
            )
            mainHandler.post {
                result.onSuccess { track ->
                    prefs.ambientMusicEnabled = true
                    ambientMusic.refreshFromPrefs(userInitiated = true)
                    showToast("Ajouté et en lecture : ${track.title}")
                    if (currentScreen == Screen.SETTINGS) {
                        if (settingsSubpage == SettingsSubpage.AUDIO_PICKER) {
                            rebuildSettingsRightColumn("audio_pick_back")
                        } else {
                            rebuildSettingsRightColumn("ambient_music_track")
                        }
                    }
                }.onFailure { err ->
                    showToast("Fichier audio illisible (${err.message ?: "format"})")
                }
            }
        }
    }

    private fun rebuildWeatherSearchList(focusKey: String? = "weather_search_input") {
        setSettingsHeader(
            title = "Ville météo",
            subtitle = "Recherchez votre ville ou choisissez un raccourci"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val density = resources.displayMetrics.density

        val navCard = createSettingsGroupCard(list)
        addSettingsBackRow(navCard, "weather_search_back", "Sources & Tuiles") {
            popSettingsSubpage()
        }

        val curPreset = WeatherCities.resolveFromPrefs(prefs)
        addSettingsGroupLabel(list, "Rechercher une ville")

        val input = EditText(this).apply {
            tag = "weather_search_input"
            setText(weatherSearchQuery)
            setSelection(weatherSearchQuery.length)
            hint = "Ex : Lyon, Paris, Tokyo…"
            setHintTextColor(0x66F4F5F7)
            setTextColor(0xFFF4F5F7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = ResourcesCompat.getFont(this@MainActivity, R.font.manrope_medium)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            val padH = (12 * density).toInt()
            val padV = (10 * density).toInt()
            setPadding(padH, padV, padH, padV)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * density).toInt()
            }
            val updateInputBg = { focused: Boolean ->
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(if (focused) 0xFF1A1D26.toInt() else 0xFF13151C.toInt())
                    setStroke(
                        ((if (focused) 2f else 1f) * density).toInt().coerceAtLeast(1),
                        if (focused) 0xFFF5F5F7.toInt() else 0x33FFFFFF
                    )
                }
            }
            updateInputBg(false)
            setOnFocusChangeListener { _, hasFocus ->
                updateInputBg(hasFocus)
                if (hasFocus) {
                    settingsFocusZone = SettingsFocusZone.CONTENT
                    currentSettingsFocusKey = "weather_search_input"
                    updateSettingsFooterBackLabel()
                }
            }
            setOnEditorActionListener { _, actionId, event ->
                val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                    runWeatherCitySearch(text.toString())
                    true
                } else {
                    false
                }
            }
        }
        list.addView(input)

        val searchCard = createSettingsGroupCard(list)
        addGroupActionRow(
            card = searchCard,
            key = "weather_search_btn",
            title = if (weatherSearchInProgress) "Recherche en cours…" else "Rechercher cette ville",
            subtitle = "Ville actuelle : ${curPreset.label}",
            valueText = "Chercher ›"
        ) {
            runWeatherCitySearch(input.text.toString())
        }

        if (weatherSearchInProgress) {
            addSettingsGroupLabel(list, "Résultats")
            val loadCard = createSettingsGroupCard(list)
            addGroupActionRow(loadCard, "weather_loading", "Recherche en cours…", null, null) {}
        } else if (weatherSearchResults.isNotEmpty()) {
            addSettingsGroupLabel(list, "Résultats (${weatherSearchResults.size})")
            val resCard = createSettingsGroupCard(list)
            weatherSearchResults.forEachIndexed { idx, city ->
                val rowKey = "weather_res_$idx"
                val sub = city.subtitle()
                val coords = String.format(Locale.US, "%.2f, %.2f", city.latitude, city.longitude)
                addGroupActionRow(
                    card = resCard,
                    key = rowKey,
                    title = city.name,
                    subtitle = if (sub.isNotEmpty()) "$sub · $coords" else coords,
                    valueText = "Choisir"
                ) {
                    hideSoftKeyboard()
                    prefs.setCustomWeatherCity(city.name, city.latitude, city.longitude)
                    weatherController.clearFailureBackoff()
                    lastWeatherReading = weatherController.getCachedReading()
                    renderWeather(lastWeatherReading)
                    applySeasonalOverlay()
                    refreshWeatherAsync(force = true)
                    showToast("Météo : ${city.name}")
                    popSettingsSubpage()
                }
            }
        } else if (weatherSearchQuery.isNotBlank()) {
            addSettingsGroupLabel(list, "Résultats")
            val emptyCard = createSettingsGroupCard(list)
            addGroupActionRow(
                emptyCard,
                "weather_empty",
                if (weatherSearchError) "Service météo indisponible" else "Aucune ville trouvée",
                "Vérifiez l’orthographe ou réessayez",
                null
            ) {}
        } else {
            addSettingsGroupLabel(list, "Accès rapide")
            val quickCard = createSettingsGroupCard(list)
            val quickCities = listOf(
                WeatherCities.CityPreset(WeatherCities.KEY_DEFAULT, LauncherConfig.WEATHER_CITY ?: "Pont-à-Mousson", LauncherConfig.WEATHER_LAT ?: 48.9044, LauncherConfig.WEATHER_LON ?: 6.0542),
                WeatherCities.CityPreset("paris", "Paris", 48.8566, 2.3522),
                WeatherCities.CityPreset("new_york", "New York", 40.7128, -74.0060),
                WeatherCities.CityPreset("tokyo", "Tokyo", 35.6762, 139.6503),
                WeatherCities.CityPreset(WeatherCities.KEY_OFF, "Désactiver la météo", null, null)
            )
            quickCities.forEach { preset ->
                val rowKey = "weather_quick_${preset.key}"
                val isSelected = if (preset.key == WeatherCities.KEY_OFF) {
                    prefs.weatherCityKey == WeatherCities.KEY_OFF
                } else {
                    curPreset.label.equals(preset.label, ignoreCase = true)
                }
                val row = addGroupActionRow(
                    card = quickCard,
                    key = rowKey,
                    title = preset.label,
                    subtitle = null,
                    valueText = null
                ) {
                    hideSoftKeyboard()
                    if (preset.key == WeatherCities.KEY_OFF) {
                        prefs.weatherCityKey = WeatherCities.KEY_OFF
                    } else if (preset.key == WeatherCities.KEY_DEFAULT &&
                        LauncherConfig.WEATHER_LAT != null &&
                        LauncherConfig.WEATHER_LON != null
                    ) {
                        prefs.weatherCityKey = WeatherCities.KEY_DEFAULT
                    } else {
                        prefs.setCustomWeatherCity(preset.label, preset.lat!!, preset.lon!!)
                    }
                    weatherController.clearFailureBackoff()
                    lastWeatherReading = weatherController.getCachedReading()
                    renderWeather(lastWeatherReading)
                    applySeasonalOverlay()
                    refreshWeatherAsync(force = true)
                    showToast(if (preset.key == WeatherCities.KEY_OFF) "Météo désactivée" else "Météo : ${preset.label}")
                    popSettingsSubpage()
                }
                row.rowCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
            }
        }
    }

    private fun runWeatherCitySearch(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.length < 2) {
            showToast("Tapez au moins 2 lettres pour rechercher une ville")
            return
        }
        hideSoftKeyboard()
        weatherSearchQuery = q
        weatherSearchInProgress = true
        weatherSearchError = false
        weatherSearchResults = emptyList()
        rebuildSettingsRightColumn("weather_search_btn")

        weatherExecutor.execute {
            val result = runCatching { WeatherGeocoder.searchCities(q, count = 8) }
            mainHandler.post {
                if (currentScreen != Screen.SETTINGS || settingsSubpage != SettingsSubpage.WEATHER_SEARCH) return@post
                weatherSearchInProgress = false
                result.onSuccess { matches ->
                    weatherSearchError = false
                    weatherSearchResults = matches
                    val nextFocus = if (matches.isNotEmpty()) "weather_res_0" else "weather_search_input"
                    rebuildSettingsRightColumn(nextFocus)
                }.onFailure {
                    weatherSearchError = true
                    weatherSearchResults = emptyList()
                    rebuildSettingsRightColumn("weather_search_input")
                }
            }
        }
    }

    // ---------- OTA (GitHub Releases) & Sauvegarde .json ----------

    private fun checkOtaUpdateAsync() {
        otaChecking = true
        otaStatusText = "Interrogation de GitHub Releases…"
        otaAvailableRelease = null
        otaDownloadedApk = null
        if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
            rebuildSettingsRightColumn("ota_check")
        }
        executor.execute {
            val result = OtaUpdater.checkForUpdate()
            mainHandler.post {
                otaChecking = false
                when (result) {
                    is OtaUpdater.CheckResult.UpToDate -> {
                        otaAvailableRelease = null
                        otaStatusText = "À jour (v${result.currentVersionName}) ✓"
                        showToast("Le launcher est déjà à jour (v${result.currentVersionName})")
                    }
                    is OtaUpdater.CheckResult.UpdateAvailable -> {
                        otaAvailableRelease = result.release
                        otaStatusText = result.release.changelog.ifBlank {
                            "Nouvelle version v${result.release.versionName} disponible — OK pour télécharger"
                        }
                        showToast("Mise à jour v${result.release.versionName} disponible !")
                    }
                    is OtaUpdater.CheckResult.Error -> {
                        otaAvailableRelease = null
                        otaStatusText = result.message
                        showToast(result.message)
                    }
                }
                if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                    rebuildSettingsRightColumn("ota_check")
                }
            }
        }
    }

    private fun downloadAndInstallOta(release: OtaReleaseInfo) {
        otaDownloading = true
        otaDownloadPercent = 0
        otaStatusText = "Téléchargement de v${release.versionName}…"
        if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
            rebuildSettingsRightColumn("ota_check")
        }
        executor.execute {
            val res = OtaUpdater.downloadApk(applicationContext, release.apkUrl) { pct ->
                mainHandler.post {
                    otaDownloadPercent = pct
                    if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                        rebuildSettingsRightColumn("ota_check")
                    }
                }
            }
            mainHandler.post {
                otaDownloading = false
                res.onSuccess { apkFile ->
                    otaDownloadedApk = apkFile
                    otaStatusText = "v${release.versionName} téléchargée — lancement de l’installation"
                    installOtaApk(apkFile)
                }.onFailure { err ->
                    otaStatusText = "Erreur téléchargement : ${err.message ?: "réseau"}"
                    showToast(otaStatusText!!)
                }
                if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                    rebuildSettingsRightColumn("ota_check")
                }
            }
        }
    }

    private fun installOtaApk(apkFile: File) {
        when (OtaUpdater.launchApkInstall(this, apkFile)) {
            OtaUpdater.InstallLaunchResult.LAUNCHED -> {
                showToast("Installateur Android ouvert")
            }
            OtaUpdater.InstallLaunchResult.NEEDS_PERMISSION -> {
                otaStatusText = "Autorise les sources inconnues puis appuie à nouveau sur OK"
                showToast("Autorise l’installation depuis cette app puis réappuie sur OK")
            }
            OtaUpdater.InstallLaunchResult.FAILED -> {
                showToast("Impossible de lancer l’installation de l’APK")
            }
        }
    }

    private fun exportConfigJsonAsync() {
        executor.execute {
            val res = ConfigBackupManager.exportToLocalFile(applicationContext, prefs)
            mainHandler.post {
                res.onSuccess { file ->
                    showToast("Configuration exportée : ${file.name}")
                    if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                        rebuildSettingsRightColumn("config_export")
                    }
                }.onFailure { err ->
                    showToast("Échec export : ${err.message ?: "écriture"}")
                }
            }
        }
    }

    private fun importConfigJsonAsync() {
        executor.execute {
            val res = ConfigBackupManager.importFromLocalFile(applicationContext, prefs)
            mainHandler.post {
                res.onSuccess { file ->
                    applyAllPreferencesAfterImport()
                    showToast("Configuration restaurée depuis ${file.name} ✓")
                    if (currentScreen == Screen.SETTINGS && settingsCategory == SettingsCategory.SYSTEM && settingsSubpage == SettingsSubpage.NONE) {
                        rebuildSettingsRightColumn("config_import")
                    }
                }.onFailure { err ->
                    showToast(err.message ?: "Fichier launcher-config.json introuvable")
                }
            }
        }
    }

    private fun applyAllPreferencesAfterImport() {
        UiMotion.reducedMotion = prefs.performanceMode
        oledProtection.setProtectionEnabled(FlavorConfig.ENABLE_OLED_FEATURES && prefs.oledProtectionEnabled)
        oledProtection.setPerformanceMode(prefs.performanceMode)
        oledProtection.setAutoPureDelaySeconds(prefs.oledPureDelaySec)
        applyBackground()
        applySeasonalOverlay()
        renderHomeApps()
        renderConsoles()
        weatherController.clearFailureBackoff()
        lastWeatherReading = weatherController.getCachedReading()
        renderWeather(lastWeatherReading)
        refreshWeatherAsync(force = true)
        syncAudioConflictAndSpotifyUi()
        ambientMusic.refreshFromPrefs(userInitiated = false)
    }

    // ---------- Assistant de premier démarrage (Onboarding 4 étapes au D-pad) ----------

    private fun setupOnboardingButtons() {
        val bindBtnFocus = { tv: TextView, isPrimary: Boolean ->
            tv.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    tv.setTextColor(Color.BLACK)
                } else {
                    tv.setTextColor(if (isPrimary) 0xFFF4F5F7.toInt() else 0xCCF4F5F7.toInt())
                }
            }
        }
        bindBtnFocus(b.onboardingView.btnOnboardingSkip, false)
        bindBtnFocus(b.onboardingView.btnOnboardingPrev, false)
        bindBtnFocus(b.onboardingView.btnOnboardingNext, true)

        b.onboardingView.btnOnboardingSkip.setOnClickListener {
            finishOnboarding()
        }
        b.onboardingView.btnOnboardingPrev.setOnClickListener {
            if (onboardingStep > 0) {
                onboardingStep--
                renderOnboardingStep(keepFocus = false)
            }
        }
        b.onboardingView.btnOnboardingNext.setOnClickListener {
            if (onboardingStep < 3) {
                onboardingStep++
                renderOnboardingStep(keepFocus = false)
            } else {
                finishOnboarding()
            }
        }
    }

    private fun openOnboarding() {
        onboardingStep = 0
        onboardingWeatherQuery = ""
        onboardingWeatherBusy = false
        onboardingWeatherResults = emptyList()
        setScreen(Screen.ONBOARDING)
        renderOnboardingStep(keepFocus = false)
    }

    private fun finishOnboarding() {
        hideSoftKeyboard()
        prefs.onboardingCompleted = true
        UiMotion.reducedMotion = prefs.performanceMode
        oledProtection.setProtectionEnabled(FlavorConfig.ENABLE_OLED_FEATURES && prefs.oledProtectionEnabled)
        oledProtection.setPerformanceMode(prefs.performanceMode)
        weatherController.clearFailureBackoff()
        lastWeatherReading = weatherController.getCachedReading()
        renderWeather(lastWeatherReading)
        refreshWeatherAsync(force = true)
        renderHomeApps()
        renderConsoles()
        applySeasonalOverlay()
        syncAudioConflictAndSpotifyUi()
        setScreen(Screen.HOME)
        showToast("Configuration enregistrée ✓")
    }

    private fun renderOnboardingStep(keepFocus: Boolean, focusTag: String? = null) {
        val list = b.onboardingView.onboardingList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        b.onboardingView.onboardingStepBadge.text = "ÉTAPE ${onboardingStep + 1} / 4"
        b.onboardingView.btnOnboardingPrev.visibility = if (onboardingStep > 0) View.VISIBLE else View.GONE
        b.onboardingView.btnOnboardingNext.text = when (onboardingStep) {
            2 -> "Continuer ▶"
            3 -> "Terminer ✓"
            else -> "Suivant ▶"
        }

        fun bindOnboardingRowFocus(row: ItemSettingsRowBinding, tagKey: String, toggleChecked: Boolean? = null) {
            val hasValue = row.rowValue.visibility == View.VISIBLE ||
                row.rowArrowLeft.visibility == View.VISIBLE ||
                row.rowArrowRight.visibility == View.VISIBLE
            row.rowValuePill.visibility = if (hasValue) View.VISIBLE else View.GONE
            row.rowValuePill.setBackgroundResource(R.drawable.bg_value_pill_unfocused)
            row.root.tag = tagKey
            row.root.setOnFocusChangeListener { _, hasFocus ->
                row.rowLabel.setTextColor(if (hasFocus) 0xFF0B0E14.toInt() else 0xFFF1F5F9.toInt())
                row.rowSub.setTextColor(if (hasFocus) 0x9E0B0E14.toInt() else 0x8CF1F5F9.toInt())
                row.rowValue.setTextColor(if (hasFocus) 0xFF0B0E14.toInt() else 0xFFE2E8F0.toInt())
                row.rowArrowLeft.setTextColor(if (hasFocus) 0xB30B0E14.toInt() else 0x99F1F5F9.toInt())
                row.rowArrowRight.setTextColor(if (hasFocus) 0xB30B0E14.toInt() else 0x99F1F5F9.toInt())
                row.rowCheck.setTextColor(if (hasFocus) 0xFF0B0E14.toInt() else 0xFF4ADE80.toInt())
                if (hasValue) {
                    row.rowValuePill.setBackgroundResource(
                        if (hasFocus) R.drawable.bg_value_pill_focused else R.drawable.bg_value_pill_unfocused
                    )
                }
                if (toggleChecked != null) {
                    UiMotion.bindSquishyToggle(
                        track = row.rowSwitchTrack,
                        thumb = row.rowSwitchThumb,
                        checked = toggleChecked,
                        focused = hasFocus,
                        animate = false,
                        density = density
                    )
                }
                if (hasFocus) {
                    b.onboardingView.onboardingScroll.post {
                        val pad = (20 * density).toInt()
                        val top = row.root.top - pad
                        val bottom = row.root.bottom + pad
                        val sy = b.onboardingView.onboardingScroll.scrollY
                        val h = b.onboardingView.onboardingScroll.height
                        if (top < sy) b.onboardingView.onboardingScroll.smoothScrollTo(0, top.coerceAtLeast(0))
                        else if (bottom > sy + h) b.onboardingView.onboardingScroll.smoothScrollTo(0, bottom - h)
                    }
                }
            }
        }

        when (onboardingStep) {
            0 -> {
                if (FlavorConfig.ENABLE_OLED_FEATURES) {
                    b.onboardingView.onboardingTitle.text = "Ville météo & Type d’écran"
                    b.onboardingView.onboardingSubtitle.text =
                        "Choisis ta ville pour la météo locale et active la protection OLED uniquement si ta TV est OLED."

                    // Toggle Protection OLED
                    val oledRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                    oledRow.rowLabel.text = "Protection OLED"
                    oledRow.rowSub.visibility = View.VISIBLE
                    oledRow.rowSub.text = "Pixel shift + veille anti-burn-in (désactivé sur LED classique)"
                    oledRow.rowSwitchTrack.visibility = View.VISIBLE
                    UiMotion.bindSquishyToggle(
                        track = oledRow.rowSwitchTrack,
                        thumb = oledRow.rowSwitchThumb,
                        checked = prefs.oledProtectionEnabled,
                        focused = false,
                        animate = false,
                        density = density
                    )
                    val toggleOled = {
                        prefs.oledProtectionEnabled = !prefs.oledProtectionEnabled
                        oledProtection.setProtectionEnabled(prefs.oledProtectionEnabled)
                        renderOnboardingStep(keepFocus = true, focusTag = "onb_oled")
                    }
                    oledRow.root.setOnClickListener { toggleOled() }
                    bindOnboardingRowFocus(oledRow, "onb_oled", toggleChecked = prefs.oledProtectionEnabled)
                    list.addView(oledRow.root)
                } else {
                    b.onboardingView.onboardingTitle.text = "Ville météo"
                    b.onboardingView.onboardingSubtitle.text =
                        "Choisis ta ville pour afficher la météo locale sur l’accueil."
                }

                val curPreset = WeatherCities.resolveFromPrefs(prefs)
                addSettingsHeader(list, "Ville météo (actuelle : ${curPreset.label})")

                val input = EditText(this).apply {
                    tag = "onb_weather_input"
                    setText(onboardingWeatherQuery)
                    setSelection(onboardingWeatherQuery.length)
                    hint = "Rechercher une ville (ex : Lyon, Paris, Metz…)"
                    setHintTextColor(0x66F4F5F7)
                    setTextColor(0xFFF4F5F7.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = ResourcesCompat.getFont(this@MainActivity, R.font.manrope_medium)
                    isSingleLine = true
                    imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
                    val padH = (12 * density).toInt()
                    val padV = (9 * density).toInt()
                    setPadding(padH, padV, padH, padV)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * density).toInt() }
                    val updateBg = { focused: Boolean ->
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 8f * density
                            setColor(if (focused) 0xFF1A1D26.toInt() else 0xFF13151C.toInt())
                            setStroke(
                                ((if (focused) 2f else 1f) * density).toInt().coerceAtLeast(1),
                                if (focused) 0xFFF4F5F7.toInt() else 0x33FFFFFF
                            )
                        }
                    }
                    updateBg(false)
                    setOnFocusChangeListener { _, hasFocus -> updateBg(hasFocus) }
                    setOnEditorActionListener { _, actionId, event ->
                        val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                        if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                            runOnboardingWeatherSearch(text.toString())
                            true
                        } else {
                            false
                        }
                    }
                }
                list.addView(input)

                val searchRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                searchRow.rowLabel.text = if (onboardingWeatherBusy) "Recherche Open-Meteo…" else "Rechercher cette ville"
                searchRow.rowValue.visibility = View.VISIBLE
                searchRow.rowValue.text = "Chercher ▶"
                searchRow.root.setOnClickListener { runOnboardingWeatherSearch(input.text.toString()) }
                bindOnboardingRowFocus(searchRow, "onb_weather_search")
                list.addView(searchRow.root)

                if (onboardingWeatherResults.isNotEmpty()) {
                    onboardingWeatherResults.forEachIndexed { idx, city ->
                        val rowKey = "onb_wres_$idx"
                        val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                        row.rowLabel.text = city.name
                        row.rowSub.visibility = View.VISIBLE
                        row.rowSub.text = city.subtitle().ifEmpty { "Open-Meteo" }
                        row.rowValue.visibility = View.VISIBLE
                        row.rowValue.text = "Choisir"
                        row.root.setOnClickListener {
                            hideSoftKeyboard()
                            prefs.setCustomWeatherCity(city.name, city.latitude, city.longitude)
                            prefs.showWeatherWidget = true
                            onboardingWeatherResults = emptyList()
                            onboardingWeatherQuery = ""
                            showToast("Ville météo : ${city.name}")
                            renderOnboardingStep(
                                keepFocus = true,
                                focusTag = if (FlavorConfig.ENABLE_OLED_FEATURES) "onb_oled" else "onb_weather_input"
                            )
                        }
                        bindOnboardingRowFocus(row, rowKey)
                        list.addView(row.root)
                    }
                } else {
                    val quickList = listOf(
                        WeatherCities.CityPreset("paris", "Paris", 48.8566, 2.3522),
                        WeatherCities.CityPreset("lyon", "Lyon", 45.7640, 4.8357),
                        WeatherCities.CityPreset("marseille", "Marseille", 43.2965, 5.3698),
                        WeatherCities.CityPreset("strasbourg", "Strasbourg", 48.5734, 7.7521),
                        WeatherCities.CityPreset("pam", "Pont-à-Mousson", 48.9044, 6.0542),
                        WeatherCities.CityPreset(WeatherCities.KEY_OFF, "Désactiver la météo", null, null)
                    )
                    quickList.forEach { preset ->
                        val rowKey = "onb_city_${preset.key}"
                        val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                        row.rowLabel.text = preset.label
                        val selected = if (preset.key == WeatherCities.KEY_OFF) {
                            prefs.weatherCityKey == WeatherCities.KEY_OFF
                        } else {
                            curPreset.label.equals(preset.label, ignoreCase = true) && prefs.weatherCityKey != WeatherCities.KEY_OFF
                        }
                        row.rowCheck.visibility = if (selected) View.VISIBLE else View.GONE
                        row.root.setOnClickListener {
                            if (preset.key == WeatherCities.KEY_OFF) {
                                prefs.weatherCityKey = WeatherCities.KEY_OFF
                                prefs.showWeatherWidget = false
                            } else {
                                prefs.setCustomWeatherCity(preset.label, preset.lat!!, preset.lon!!)
                                prefs.showWeatherWidget = true
                            }
                            renderOnboardingStep(keepFocus = true, focusTag = rowKey)
                        }
                        bindOnboardingRowFocus(row, rowKey)
                        list.addView(row.root)
                    }
                }
            }

            1 -> {
                b.onboardingView.onboardingTitle.text = "Applications favorites"
                b.onboardingView.onboardingSubtitle.text =
                    "Appuie sur OK pour choisir les applis à afficher sur ton écran d’accueil."

                if (installedApps.isEmpty()) {
                    val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                    row.rowLabel.text = "Chargement des applications installées…"
                    bindOnboardingRowFocus(row, "onb_apps_loading")
                    list.addView(row.root)
                } else {
                    val currentPinned = currentDisplayedHomeApps().map { it.packageName }
                    val pinnedSet = currentPinned.toSet()
                    val orderedApps = installedApps.sortedWith(
                        compareByDescending<LauncherConfig.InstalledApp> { it.packageName in pinnedSet }
                            .thenByDescending { it.matchedSpec != null }
                            .thenBy { it.label.lowercase() }
                    )
                    orderedApps.forEach { app ->
                        val rowKey = "onb_app_${app.packageName}"
                        val isPinned = app.packageName in pinnedSet
                        val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                        bindAppPreviewIcon(row, app, density)
                        row.rowLabel.text = app.matchedSpec?.label ?: app.label
                        row.rowSub.visibility = View.VISIBLE
                        row.rowSub.text = if (isPinned) "Épinglée sur l’accueil · OK pour retirer" else "OK pour ajouter"
                        row.rowCheck.visibility = if (isPinned) View.VISIBLE else View.GONE
                        row.root.setOnClickListener {
                            val updated = PinnedAppsMath.toggle(currentPinned, app.packageName)
                            prefs.pinnedAppPackages = updated
                            renderHomeApps()
                            renderOnboardingStep(keepFocus = true, focusTag = rowKey)
                        }
                        bindOnboardingRowFocus(row, rowKey)
                        list.addView(row.root)
                    }
                }
            }

            2 -> {
                b.onboardingView.onboardingTitle.text = "Musique d’ambiance"
                b.onboardingView.onboardingSubtitle.text =
                    "Choisis ta source audio (modifiable à tout moment dans Paramètres). Aucune connexion n’est obligatoire."

                val isSpotify = prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY

                val localRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                localRow.rowLabel.text = "Musiques locales (par défaut)"
                localRow.rowSub.visibility = View.VISIBLE
                localRow.rowSub.text = "Pistes saisonnières intégrées & playlist hors-ligne · aucune connexion requise"
                localRow.rowValue.visibility = if (!isSpotify) View.VISIBLE else View.GONE
                localRow.rowValue.text = "Actif"
                localRow.rowCheck.visibility = if (!isSpotify) View.VISIBLE else View.GONE
                localRow.root.setOnClickListener {
                    prefs.audioSource = LauncherPrefs.AUDIO_SOURCE_LOCAL
                    syncAudioConflictAndSpotifyUi()
                    renderOnboardingStep(keepFocus = true, focusTag = "onb_audio_local")
                }
                bindOnboardingRowFocus(localRow, "onb_audio_local")
                list.addView(localRow.root)

                val spotifyRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                spotifyRow.rowPreview.visibility = View.VISIBLE
                spotifyRow.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
                val spPad = (3 * density).toInt()
                spotifyRow.rowPreview.setPadding(spPad, spPad, spPad, spPad)
                spotifyRow.rowPreview.setBackgroundColor(0x331ED760)
                spotifyRow.rowPreview.setImageResource(R.drawable.ic_brand_spotify)
                spotifyRow.rowLabel.text = "Spotify (optionnel)"
                spotifyRow.rowSub.visibility = View.VISIBLE
                spotifyRow.rowSub.text = "Mini-contrôleur dans le header · coupe automatiquement les musiques locales"
                spotifyRow.rowValue.visibility = if (isSpotify) View.VISIBLE else View.GONE
                spotifyRow.rowValue.text = "Actif"
                spotifyRow.rowCheck.visibility = if (isSpotify) View.VISIBLE else View.GONE
                spotifyRow.root.setOnClickListener {
                    prefs.audioSource = LauncherPrefs.AUDIO_SOURCE_SPOTIFY
                    syncAudioConflictAndSpotifyUi()
                    renderOnboardingStep(keepFocus = true, focusTag = "onb_spotify_qr")
                }
                bindOnboardingRowFocus(spotifyRow, "onb_audio_spotify")
                list.addView(spotifyRow.root)

                if (isSpotify) {
                    val qrRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                    qrRow.rowSub.visibility = View.VISIBLE
                    qrRow.rowValue.visibility = View.VISIBLE
                    val ready = spotifyController.isReady

                    if (spotifyController.isCloudOAuthMode) {
                        val connected = spotifyController.isConnected
                        if (!connected) {
                            qrRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
                        }
                        qrRow.rowLabel.text = if (connected) "Spotify connecté ✓" else "Connecter mon compte Spotify (QR Code)"
                        qrRow.rowSub.text = if (connected) {
                            "Prêt sur l’écran d’accueil · OK pour reconnecter via téléphone"
                        } else {
                            "Optionnel · scanne le QR code avec ton téléphone (OAuth PKCE)"
                        }
                        qrRow.rowValue.text = if (connected) "Connecté" else "QR ▶"
                        qrRow.root.setOnClickListener {
                            openImportModal(
                                anchor = qrRow.root,
                                returnScreen = Screen.ONBOARDING,
                                returnFocusKey = "onb_spotify_qr",
                                initialTab = "spotify"
                            )
                        }
                    } else if (!spotifyController.isSpotifyTvInstalled) {
                        qrRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
                        qrRow.rowLabel.text = "Installer Spotify TV"
                        qrRow.rowSub.text = "Ouvre le Play Store pour installer l’application Spotify TV"
                        qrRow.rowValue.text = "Play Store ▶"
                        qrRow.root.setOnClickListener {
                            if (!spotifyController.openSpotifyPlayStore()) {
                                showToast("Play Store indisponible — installe Spotify TV")
                            }
                        }
                    } else if (!spotifyController.isNotificationAccessGranted) {
                        qrRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
                        qrRow.rowLabel.text = "Autoriser l’accès aux notifications"
                        qrRow.rowSub.text = "Requis pour lire titre, artiste et piloter Spotify TV (ou via ADB)"
                        qrRow.rowValue.text = "Autoriser ▶"
                        qrRow.root.setOnClickListener {
                            if (!spotifyController.openNotificationAccessSettings()) {
                                showToast("Menu masqué sur cette TV — active via ADB (allow_listener)")
                            }
                        }
                    } else {
                        qrRow.rowLabel.text = "Spotify TV prêt ✓"
                        qrRow.rowSub.text = "Contrôle local actif (MediaSession) sur l’écran d’accueil"
                        qrRow.rowValue.text = "Actif"
                        qrRow.root.setOnClickListener {
                            ambientMusic.setSuppressedBySpotify(true)
                            spotifyController.launchSpotifyTvApp()
                        }
                    }
                    bindOnboardingRowFocus(qrRow, "onb_spotify_qr")
                    list.addView(qrRow.root)

                    if (!ready) {
                        val fallbackLocalRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                        fallbackLocalRow.rowLabel.text = "Passer · Utiliser les musiques locales"
                        fallbackLocalRow.rowSub.visibility = View.VISIBLE
                        fallbackLocalRow.rowSub.text = "Revient aux musiques locales et passe à l’étape suivante"
                        fallbackLocalRow.rowValue.visibility = View.VISIBLE
                        fallbackLocalRow.rowValue.text = "Continuer ▶"
                        fallbackLocalRow.root.setOnClickListener {
                            prefs.audioSource = LauncherPrefs.AUDIO_SOURCE_LOCAL
                            syncAudioConflictAndSpotifyUi()
                            onboardingStep = 3
                            renderOnboardingStep(keepFocus = false)
                        }
                        bindOnboardingRowFocus(fallbackLocalRow, "onb_audio_fallback_local")
                        list.addView(fallbackLocalRow.root)
                    }
                }
            }

            else -> {
                b.onboardingView.onboardingTitle.text = "Rôle des ports HDMI"
                b.onboardingView.onboardingSubtitle.text =
                    "Associe chaque port HDMI (PS5, Switch, Box TV, Blu-ray, Barre de son…) avec ◀ ▶ ou OK."

                val previewStrokePx = (1f * density).toInt().coerceAtLeast(1)
                for (console in LauncherConfig.DEFAULT_CONSOLES) {
                    val rowKey = "onb_hdmi_${console.id}"
                    val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
                    val manualKey = prefs.getHdmiStyleOverride(console.id)
                    val state = if (port > 0) hdmiStates[port] else null
                    val (resolvedStyle, resolvedName) = HdmiCecStyleResolver.resolveWithOverride(state?.cecDeviceName, manualKey)

                    val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                    row.rowPreview.visibility = View.VISIBLE
                    row.rowPreview.background = (resolvedStyle?.bg ?: console.bg).toDrawable(4f * density, previewStrokePx)
                    row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
                    val cp = (3 * density).toInt()
                    row.rowPreview.setPadding(cp, cp, cp, cp)
                    row.rowPreview.setImageResource(resolvedStyle?.iconRes ?: console.iconRes)
                    row.rowLabel.text = "HDMI ${console.defaultHdmi}"
                    row.rowSub.visibility = View.VISIBLE
                    row.rowSub.text = if (port == 0) {
                        "Port masqué sur l’accueil"
                    } else {
                        resolvedName?.let { "Affiché : $it" } ?: "Détection automatique CEC"
                    }
                    row.rowArrowLeft.visibility = View.VISIBLE
                    row.rowValue.visibility = View.VISIBLE
                    row.rowArrowRight.visibility = View.VISIBLE
                    row.rowValue.text = if (port == 0) "Masqué" else HdmiCecStyleResolver.presetLabel(manualKey)

                    val cycleRole = { delta: Int ->
                        val keys = HdmiCecStyleResolver.MANUAL_PRESETS.map { it.key } + "hidden"
                        val curKey = if (port == 0) "hidden" else manualKey
                        val idx = keys.indexOf(curKey).coerceAtLeast(0)
                        val nextKey = keys[((idx + delta) % keys.size + keys.size) % keys.size]
                        if (nextKey == "hidden") {
                            prefs.setHdmiPort(console.id, 0)
                        } else {
                            prefs.setHdmiPort(console.id, console.defaultHdmi)
                            prefs.setHdmiStyleOverride(console.id, nextKey)
                        }
                        renderConsoles()
                        renderOnboardingStep(keepFocus = true, focusTag = rowKey)
                    }
                    row.root.setOnClickListener { cycleRole(1) }
                    row.root.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                                cycleRole(-1)
                                return@setOnKeyListener true
                            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                                cycleRole(1)
                                return@setOnKeyListener true
                            }
                        }
                        false
                    }
                    bindOnboardingRowFocus(row, rowKey)
                    list.addView(row.root)
                }
            }
        }

        val targetFocus = if (keepFocus) focusTag else null
        focusSettingsRowByTag(list, targetFocus)
    }

    private fun runOnboardingWeatherSearch(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.length < 2) {
            showToast("Tape au moins 2 lettres")
            return
        }
        hideSoftKeyboard()
        onboardingWeatherQuery = q
        onboardingWeatherBusy = true
        onboardingWeatherResults = emptyList()
        renderOnboardingStep(keepFocus = true, focusTag = "onb_weather_search")

        weatherExecutor.execute {
            val res = runCatching { WeatherGeocoder.searchCities(q, count = 6) }
            mainHandler.post {
                if (currentScreen != Screen.ONBOARDING || onboardingStep != 0) return@post
                onboardingWeatherBusy = false
                onboardingWeatherResults = res.getOrDefault(emptyList())
                if (onboardingWeatherResults.isEmpty()) {
                    showToast("Aucune ville trouvée pour « $q »")
                }
                val nextFocus = if (onboardingWeatherResults.isNotEmpty()) "onb_wres_0" else "onb_weather_input"
                renderOnboardingStep(keepFocus = true, focusTag = nextFocus)
            }
        }
    }

    // ---------- Modale d'import / config téléphone (QR code + serveur local temporaire) ----------

    private fun openImportModal(
        anchor: View? = currentFocus,
        returnCategory: SettingsCategory = SettingsCategory.SLIDESHOW,
        returnSubpage: SettingsSubpage = SettingsSubpage.NONE,
        returnFocusKey: String = "import",
        returnScreen: Screen = Screen.SETTINGS,
        initialTab: String? = null
    ) {
        clearSettingsBackdropBlur()
        importReturnScreen = returnScreen
        importReturnCategory = returnCategory
        importReturnSubpage = returnSubpage
        importReturnFocusKey = returnFocusKey
        importInitialTab = initialTab
        setScreen(Screen.IMPORT)
        UiMotion.animateOriginReveal(b.importView.importModalCard, anchor, fromScale = 0.92f, durationMs = 220L)
        startImportSession()
    }

    private fun startImportSession() {
        if (importBusy) return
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
        val tabSuffix = importInitialTab?.takeIf { it.isNotBlank() }?.let { "?tab=$it" } ?: ""
        val url = "http://$ip:${srv.listeningPort}/u/$token$tabSuffix"
        val qrBmp = QrEncoder.toBitmap(QrEncoder.encode(url, QrEncoder.EccLevel.M), 420)
        releaseQrBitmap()
        qrBitmap = qrBmp
        b.importView.qrImage.setImageBitmap(qrBmp)
        b.importView.importUrl.text = url
        b.importView.importStatus.text = if (importInitialTab == "spotify") {
            "Scanne ce QR code pour connecter Spotify…"
        } else {
            "En attente du téléphone…"
        }
        mainHandler.post(importTicker)
    }

    private fun stopImportServer() {
        mainHandler.removeCallbacks(importTicker)
        runCatching { uploadServer?.stop() }
        uploadServer = null
    }

    override fun onPageOpened() {
        if (currentScreen != Screen.IMPORT || importBusy) return
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = if (importInitialTab == "spotify") {
            "Téléphone connecté — autorise Spotify depuis ton téléphone"
        } else {
            "Téléphone connecté — photos, musiques, Spotify ou météo"
        }
    }

    override fun onUploadProgress(progress: Float, batchIndex: Int, batchTotal: Int, kind: String) {
        if (currentScreen != Screen.IMPORT) return
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        val label = if (kind == "audio") "Audio" else "Photo"
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = if (batchTotal > 1) {
            "$label $batchIndex / $batchTotal — Réception… $pct %"
        } else {
            "$label — Réception… $pct %"
        }
        b.importView.importProgress.progress = pct
    }

    override fun onUploadReceived(
        tempFile: File,
        batchIndex: Int,
        batchTotal: Int,
        cropRect: Upscaler4K.NormalizedCropRect?,
        denoiseLevel: Upscaler4K.DenoiseLevel?
    ) {
        if (currentScreen != Screen.IMPORT) {
            tempFile.delete()
            return
        }
        if (denoiseLevel != null) {
            prefs.photoDenoiseLevel = denoiseLevel.key
        }
        val effectiveDenoise = denoiseLevel ?: Upscaler4K.DenoiseLevel.fromKey(prefs.photoDenoiseLevel)
        importBusy = true
        val isLastInBatch = batchIndex >= batchTotal
        b.importView.importProgress.progress = ((batchIndex * 100) / batchTotal).coerceIn(0, 100)
        b.importView.importSpinner.visibility = View.VISIBLE
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = if (batchTotal > 1) {
            "Photo $batchIndex / $batchTotal — Débruitage & 4K (${effectiveDenoise.label})…"
        } else if (effectiveDenoise != Upscaler4K.DenoiseLevel.OFF) {
            "Débruitage (${effectiveDenoise.label}) & adaptation 4K…"
        } else {
            "Adaptation 4K (Lanczos3 + netteté)…"
        }

        val slideshowDir = prefs.slideshowDir(this)
        val destFile = File(slideshowDir, "photo_${System.currentTimeMillis()}_${batchIndex}.jpg")
        executor.execute {
            val legacy = prefs.customPhotoFile(applicationContext)
            if (legacy.isFile && legacy.length() > 0L && slideshowDir.listFiles().isNullOrEmpty()) {
                runCatching { legacy.copyTo(File(slideshowDir, "photo_0000_legacy.jpg"), overwrite = false) }
            }
            val result = runCatching { Upscaler4K.processTo4K(tempFile, destFile, cropRect, effectiveDenoise) }
            tempFile.delete()
            mainHandler.post {
                result.onSuccess { res ->
                    prefs.bgMode = LauncherPrefs.BG_PHOTO
                    val totalSaved = slideshowController.currentPhotoCount()
                    if (isLastInBatch) {
                        importBusy = false
                        applyBackground()
                        b.importView.importSpinner.visibility = View.GONE
                        b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
                        b.importView.importStatus.text = "Photo(s) ajoutée(s) ($totalSaved dans le diaporama) ✓"
                        val sec = "%.1f".format(res.durationMs / 1000.0)
                        b.importView.importMeta.text =
                            "${res.origW}×${res.origH} → 3840×2160 ($sec s) · Retour pour fermer"
                        mainHandler.postDelayed(importTicker, 3500L)
                    } else {
                        b.importView.importMeta.text =
                            "Photo $batchIndex / $batchTotal prête ($totalSaved au total)…"
                    }
                }.onFailure { err ->
                    importBusy = false
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
                    b.importView.importStatus.text = "Image illisible (${err.message ?: "format"})"
                }
            }
        }
    }

    override fun onAudioUploadReceived(
        tempFile: File,
        originalFileName: String,
        seasonTag: String,
        batchIndex: Int,
        batchTotal: Int
    ) {
        if (currentScreen != Screen.IMPORT) {
            tempFile.delete()
            return
        }
        importBusy = true
        val isLastInBatch = batchIndex >= batchTotal
        val normalizedSeason = AmbientMusicMath.normalizeSeasonTag(seasonTag)
        val seasonLabel = AmbientMusicMath.seasonTagLabel(normalizedSeason)
        b.importView.importProgress.progress = ((batchIndex * 100) / batchTotal).coerceIn(0, 100)
        b.importView.importSpinner.visibility = View.VISIBLE
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = "Validation de la piste audio $batchIndex / $batchTotal ($seasonLabel)…"

        executor.execute {
            val result = AmbientMusicController.importCustomAudio(
                context = applicationContext,
                prefs = prefs,
                file = tempFile,
                fallbackName = originalFileName,
                seasonTag = normalizedSeason
            )
            tempFile.delete()
            mainHandler.post {
                if (isLastInBatch) importBusy = false
                result.onSuccess { track ->
                    prefs.ambientMusicEnabled = true
                    ambientMusic.refreshFromPrefs(userInitiated = true)
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
                    b.importView.importStatus.text = "Musique ajoutée ($seasonLabel) : ${track.title} ✓"
                }.onFailure { err ->
                    importBusy = false
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
                    b.importView.importStatus.text = "Audio illisible (${err.message ?: "format"})"
                }
            }
        }
    }

    override fun onWeatherCityUpdated(name: String?, lat: Double?, lon: Double?) {
        if (name == null || lat == null || lon == null) {
            prefs.weatherCityKey = WeatherCities.KEY_OFF
        } else {
            prefs.setCustomWeatherCity(name, lat, lon)
        }
        weatherController.clearFailureBackoff()
        lastWeatherReading = weatherController.getCachedReading()
        renderWeather(lastWeatherReading)
        refreshWeatherAsync(force = true)
        if (currentScreen == Screen.IMPORT) {
            b.importView.importSpinner.visibility = View.GONE
            b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
            b.importView.importStatus.text = if (name != null) {
                "Ville météo mise à jour : $name ✓"
            } else {
                "Météo désactivée ✓"
            }
        }
    }

    override fun onConfigJsonRequested(): String =
        ConfigBackupManager.exportToJsonString(prefs)

    override fun onConfigJsonImported(rawJson: String): Result<Unit> {
        val parsed = ConfigBackupManager.importFromJsonString(prefs, rawJson)
        return parsed.map {
            mainHandler.post {
                applyAllPreferencesAfterImport()
                if (currentScreen == Screen.IMPORT) {
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
                    b.importView.importStatus.text = "Configuration JSON restaurée ✓"
                }
            }
        }
    }

    override fun onPortalStatusRequested(): LocalUploadServer.PortalStatus {
        val season = ambientMusic.activeSeason()
        return LocalUploadServer.PortalStatus(
            weatherCity = WeatherCities.resolveFromPrefs(prefs).label,
            photoCount = prefs.slideshowPhotoFiles(this).size,
            musicCount = ambientMusic.allTracks().size,
            currentSeason = AmbientMusicMath.seasonTagFor(season),
            currentSeasonLabel = SeasonalCatalog.label(season),
            missingWinterSlots = ambientMusic.missingSlotsForSeason(Season.WINTER).map { it.title },
            spotifyConnected = spotifyController.isConnected,
            spotifyClientId = spotifyController.customClientId,
            spotifyHasClientId = spotifyController.hasValidClientId,
            spotifyUsingDefaultClientId = spotifyController.isUsingDefaultClientId,
            audioSource = prefs.audioSource,
            photoDenoiseLevel = prefs.photoDenoiseLevel,
            slideshowShuffle = prefs.slideshowShuffle
        )
    }

    override fun onSlideshowConfigUpdated(shuffle: Boolean?, denoiseLevel: String?) {
        if (shuffle != null) {
            prefs.slideshowShuffle = shuffle
            slideshowController.onShuffleChanged()
        }
        if (denoiseLevel != null) {
            prefs.photoDenoiseLevel = denoiseLevel
        }
    }

    override fun onSpotifyClientIdUpdated(clientId: String) {
        prefs.spotifyClientId = clientId
    }

    override fun onSpotifyAuthStartRequested(hostIp: String, port: Int): Result<String> =
        spotifyController.beginPkceFlow(hostIp, port)

    override fun onSpotifyCallbackReceived(code: String?, state: String?): Result<Unit> {
        val res = spotifyController.completePkceCallback(code, state)
        if (res.isSuccess) {
            mainHandler.post {
                prefs.audioSource = LauncherPrefs.AUDIO_SOURCE_SPOTIFY
                syncAudioConflictAndSpotifyUi()
                if (currentScreen == Screen.IMPORT) {
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFF4ADE80.toInt())
                    b.importView.importStatus.text = "Spotify connecté ✓ — Retour pour fermer"
                }
            }
        } else {
            val errMsg = res.exceptionOrNull()?.message ?: "Échec connexion Spotify"
            mainHandler.post {
                if (currentScreen == Screen.IMPORT) {
                    b.importView.importSpinner.visibility = View.GONE
                    b.importView.importStatus.setTextColor(0xFFFCA5A5.toInt())
                    b.importView.importStatus.text = errMsg
                }
            }
        }
        return res
    }

    override fun onSpotifyDisconnectRequested() {
        spotifyController.disconnect()
        mainHandler.post {
            if (currentScreen == Screen.IMPORT) {
                b.importView.importSpinner.visibility = View.GONE
                b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
                b.importView.importStatus.text = "Spotify déconnecté"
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
        importInitialTab = null
        when (importReturnScreen) {
            Screen.ONBOARDING -> {
                setScreen(Screen.ONBOARDING)
                renderOnboardingStep(keepFocus = true, focusTag = importReturnFocusKey)
            }
            Screen.HOME -> {
                setScreen(Screen.HOME)
                syncAudioConflictAndSpotifyUi()
            }
            else -> {
                val prevSuppress = suppressSidebarFocusChanges
                val sidebarList = b.settingsView.settingsCategoryList
                val prevSidebarFocusability = sidebarList.descendantFocusability
                suppressSidebarFocusChanges = true
                sidebarList.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                try {
                    settingsCategory = importReturnCategory
                    settingsSubpage = importReturnSubpage
                    settingsFocusZone = SettingsFocusZone.CONTENT
                    setScreen(Screen.SETTINGS)
                    currentSettingsStyle = resolveCurrentSettingsStyle()
                    applySettingsVisualStyle(currentSettingsStyle)
                    applySettingsBackdropBlurIfNeeded()
                    buildSettingsSidebar()
                    rebuildSettingsRightColumn(importReturnFocusKey)
                } finally {
                    sidebarList.descendantFocusability = prevSidebarFocusability
                    suppressSidebarFocusChanges = prevSuppress
                    refreshSidebarSelectionVisuals()
                }
            }
        }
    }

    // ---------- Navigation, états & raccourcis ----------

    private fun setScreen(screen: Screen) {
        val previousScreen = currentScreen
        if (screen != Screen.SETTINGS) {
            cancelSettingsScrollMotion()
            stopHealthMonitoring()
            clearSettingsBackdropBlur()
        }
        if (previousScreen == Screen.DRAWER && screen != Screen.DRAWER && ::drawerAdapter.isInitialized) {
            drawerAdapter.releaseIconCache(b.drawerView.drawerGrid)
        }
        if (previousScreen == Screen.SEARCH && screen != Screen.SEARCH) {
            hideSoftKeyboard()
            if (::searchAdapter.isInitialized) {
                searchAdapter.submit(emptyList())
            }
        }
        if (previousScreen == Screen.IMPORT && screen != Screen.IMPORT) {
            releaseQrBitmap()
        }
        if (previousScreen == Screen.SETTINGS && screen != Screen.SETTINGS) {
            releaseSettingsOverlayViews()
        }
        if (previousScreen == Screen.ONBOARDING && screen != Screen.ONBOARDING) {
            releaseOnboardingOverlayViews()
        }
        currentScreen = screen
        oledProtection.setHomeVisible(screen == Screen.HOME)
        updateSeasonalOverlayActive()
        b.drawerView.drawerRoot.visibility = if (screen == Screen.DRAWER) View.VISIBLE else View.GONE
        b.searchView.searchRoot.visibility = if (screen == Screen.SEARCH) View.VISIBLE else View.GONE
        b.settingsView.settingsRoot.visibility = if (screen == Screen.SETTINGS) View.VISIBLE else View.GONE
        b.importView.importRoot.visibility = if (screen == Screen.IMPORT) View.VISIBLE else View.GONE
        b.onboardingView.onboardingRoot.visibility = if (screen == Screen.ONBOARDING) View.VISIBLE else View.GONE

        // Masque proprement le header (horloge/météo/actions) tant que la modale de recherche est ouverte
        b.topHeaderBar.animate().cancel()
        if (screen == Screen.SEARCH) {
            b.topHeaderBar.alpha = 0f
            b.topHeaderBar.visibility = View.INVISIBLE
        } else if (b.topHeaderBar.visibility != View.VISIBLE || b.topHeaderBar.alpha < 1f) {
            b.topHeaderBar.visibility = View.VISIBLE
            if (UiMotion.reducedMotion) {
                b.topHeaderBar.alpha = 1f
            } else {
                b.topHeaderBar.animate()
                    .alpha(1f)
                    .setDuration(180L)
                    .setInterpolator(UiMotion.EASE_OUT)
                    .start()
            }
        }

        b.homeContainer.descendantFocusability = if (screen == Screen.HOME) {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        if (screen == Screen.HOME) {
            ensureHomeFocusContainersReady()
            syncHeaderFocusTargets()
        }

        if (screen == Screen.IMPORT) {
            b.importView.importRoot.requestFocus()
        }

        when (screen) {
            Screen.HOME -> {
                b.hintsBar.visibility = View.VISIBLE
                val homeHints = buildList {
                    add("OK" to "Ouvrir")
                    add("▲" to "Paramètres")
                    if (FlavorConfig.ENABLE_OLED_FEATURES) {
                        add("▼" to "Fond pur")
                    }
                }
                updateHints(homeHints)
                val target = listOfNotNull(lastFocusedHomeView, resolveHomeAppsFocusTarget(), b.appsRow.getChildAt(0))
                    .firstOrNull { it.isAttachedToWindow && it.visibility == View.VISIBLE && it.isFocusable }
                    ?: resolveHomeAppsFocusTarget()
                target?.post { target.requestFocus() }
            }
            Screen.DRAWER -> {
                b.hintsBar.visibility = View.VISIBLE
                updateHints(listOf("OK" to "Ouvrir", "Retour" to "Accueil"))
            }
            Screen.SEARCH -> {
                b.hintsBar.visibility = View.VISIBLE
                updateHints(listOf("OK" to "Taper / Ouvrir", "▼" to "Résultats", "Retour" to "Fermer"))
            }
            Screen.SETTINGS -> {
                b.hintsBar.visibility = View.GONE
            }
            Screen.IMPORT -> {
                b.hintsBar.visibility = View.VISIBLE
                updateHints(listOf("OK" to "Nouveau code", "Retour" to "Fermer & arrêter"))
            }
            Screen.ONBOARDING -> {
                b.hintsBar.visibility = View.VISIBLE
                updateHints(listOf("OK" to "Choisir", "◀ ▶" to "Régler", "Retour" to "Étape préc."))
            }
        }
    }

    private fun handleBack() {
        if (demoVideoPlaying) {
            if (!demoVideoIsFirstBoot) {
                b.demoVideoOverlay.skipAndHide()
            }
            return
        }
        when (currentScreen) {
            Screen.ONBOARDING -> {
                if (onboardingStep > 0) {
                    onboardingStep--
                    renderOnboardingStep(keepFocus = false)
                } else {
                    finishOnboarding()
                }
            }
            Screen.IMPORT -> closeImportToSettings()
            Screen.SEARCH -> closeSearchOverlay(restoreFocus = true)
            Screen.SETTINGS -> {
                when (SettingsNavigationMath.resolveBackAction(settingsFocusZone, settingsSubpage != SettingsSubpage.NONE)) {
                    SettingsBackOutcome.POP_SUBPAGE -> popSettingsSubpage()
                    SettingsBackOutcome.FOCUS_SIDEBAR -> focusSettingsSidebar(settingsCategory)
                    SettingsBackOutcome.CLOSE_SETTINGS -> setScreen(Screen.HOME)
                }
            }
            Screen.DRAWER -> setScreen(Screen.HOME)
            Screen.HOME -> if (!LauncherConfig.IS_HOME_LAUNCHER) finish()
        }
    }

    private fun isDescendantOf(view: View?, ancestor: ViewGroup): Boolean {
        var cur: Any? = view
        while (cur is View) {
            if (cur === ancestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun isFocusInHomeHeader(): Boolean {
        val focused = currentFocus
        return b.btnGear.isFocused ||
            b.btnSearch.isFocused ||
            b.btnSpotifyOpen.isFocused ||
            b.btnSpotifyPlayPause.isFocused ||
            b.btnSpotifyNext.isFocused ||
            isDescendantOf(focused, b.topHeaderBar)
    }

    private fun ensureHomeFocusContainersReady() {
        if (currentScreen == Screen.HOME) {
            b.homeContainer.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        b.topHeaderBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.appsSection.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.appsScroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.appsRow.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.consolesSection.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.consolesScroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        b.consolesRow.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    private fun resolveHomeAppsFocusTarget(): View? {
        val candidates = ArrayList<View>(b.appsRow.childCount + 1)
        lastFocusedAppView?.let { candidates.add(it) }
        for (i in 0 until b.appsRow.childCount) {
            b.appsRow.getChildAt(i)?.let { child ->
                if (child !== lastFocusedAppView) {
                    candidates.add(child)
                }
            }
        }
        val idx = HomeFocusMath.selectBestAppTileIndex(
            candidates.map { view ->
                HomeFocusMath.TileFocusState(
                    attached = view.isAttachedToWindow,
                    inAppsRow = view.parent === b.appsRow,
                    visible = view.visibility == View.VISIBLE,
                    focusable = view.isFocusable
                )
            }
        )
        return if (idx in candidates.indices) candidates[idx] else null
    }

    private fun syncHeaderFocusTargets() {
        val target = resolveHomeAppsFocusTarget()
        if (target != null && target.id == View.NO_ID) {
            target.id = View.generateViewId()
        }
        val nextDownId = target?.id ?: R.id.appsRow
        b.btnSearch.nextFocusDownId = nextDownId
        b.btnGear.nextFocusDownId = nextDownId
        b.btnSpotifyOpen.nextFocusDownId = nextDownId
        b.btnSpotifyPlayPause.nextFocusDownId = nextDownId
        b.btnSpotifyNext.nextFocusDownId = nextDownId
        b.weatherContainer.nextFocusDownId = nextDownId
    }

    private fun focusHomeAppsRow(): Boolean {
        if (currentScreen != Screen.HOME) return false
        ensureHomeFocusContainersReady()
        syncHeaderFocusTargets()
        val target = resolveHomeAppsFocusTarget()
        if (target != null) {
            if (target.requestFocus() || target.requestFocusFromTouch()) {
                scrollRowToChild(b.appsScroll, target)
                return true
            }
        }
        for (i in 0 until b.appsRow.childCount) {
            val child = b.appsRow.getChildAt(i) ?: continue
            if (child !== target && child.visibility == View.VISIBLE && child.isFocusable) {
                if (child.requestFocus() || child.requestFocusFromTouch()) {
                    scrollRowToChild(b.appsScroll, child)
                    return true
                }
            }
        }
        return false
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::oledProtection.isInitialized && pureModeConsumedKeyCode == null) {
            oledProtection.onUserActivity(allowWake = !oledProtection.isPureModeActive)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (demoVideoPlaying) {
            return when (
                DemoVideoPolicy.resolveKeyAction(
                    demoPlaying = true,
                    isFirstBoot = demoVideoIsFirstBoot,
                    keyCode = event.keyCode,
                    isActionDown = event.action == KeyEvent.ACTION_DOWN
                )
            ) {
                DemoKeyAction.CONSUME_BLOCKED -> true
                DemoKeyAction.SKIP_DEMO -> {
                    demoSkipConsumedKeyCode = event.keyCode
                    b.demoVideoOverlay.skipAndHide()
                    true
                }
                DemoKeyAction.PASS_THROUGH -> super.dispatchKeyEvent(event)
            }
        }
        val demoConsumed = demoSkipConsumedKeyCode
        if (demoConsumed != null && event.keyCode == demoConsumed) {
            if (event.action == KeyEvent.ACTION_UP) {
                demoSkipConsumedKeyCode = null
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) {
                return true
            }
        }
        if (welcomePlaying) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                welcomePlaying = false
                val finishCb = welcomeOnFinished
                welcomeOnFinished = null
                b.welcomeOverlay.cancelAndHide()
                finishCb?.invoke()
            }
            return true
        }
        // Consomme les répétitions et le relâchement (ACTION_UP) de la touche ayant basculé le mode Fond pur
        val consumedKey = pureModeConsumedKeyCode
        if (consumedKey != null && event.keyCode == consumedKey) {
            if (event.action == KeyEvent.ACTION_UP) {
                pureModeConsumedKeyCode = null
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) {
                return true
            }
        }

        if (::oledProtection.isInitialized && event.action == KeyEvent.ACTION_DOWN) {
            val isFreshPress = event.repeatCount == 0
            if (oledProtection.onUserActivity(allowWake = isFreshPress)) {
                // Réveil propre depuis le mode Fond pur uniquement sur un nouvel appui (repeatCount == 0)
                if (isFreshPress) {
                    pureModeConsumedKeyCode = event.keyCode
                }
                return true
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (currentScreen == Screen.HOME) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        lastDpadDirection = -1
                        lastDpadNavTimeMs = System.currentTimeMillis()
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        lastDpadDirection = 1
                        lastDpadNavTimeMs = System.currentTimeMillis()
                    }
                }
            }
            if (currentScreen == Screen.SEARCH) {
                if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    closeSearchOverlay(restoreFocus = true)
                    return true
                }
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                    (b.searchView.searchInput.isFocused || b.searchView.btnSearchClear.isFocused) &&
                    searchAdapter.itemCount > 0
                ) {
                    hideSoftKeyboard()
                    b.searchView.searchResultsList.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                        ?: b.searchView.searchResultsList.getChildAt(0)?.requestFocus()
                    return true
                }
            }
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
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                HomeFocusMath.shouldRouteHeaderDownToApps(
                    isHomeScreen = currentScreen == Screen.HOME,
                    focusInHeader = isFocusInHomeHeader(),
                    appsCount = b.appsRow.childCount
                )
            ) {
                if (focusHomeAppsRow()) {
                    return true
                }
            }
            if (currentScreen == Screen.HOME && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                val focused = currentFocus
                val onBottomRow = if (b.consolesSection.visibility == View.VISIBLE) {
                    isDescendantOf(focused, b.consolesRow)
                } else {
                    isDescendantOf(focused, b.appsRow)
                }
                if (onBottomRow) {
                    // Ignore les répétitions d'appui long en bas de grille : aucun saut de focus ni clignotement
                    if (event.repeatCount > 0) {
                        return true
                    }
                    if (FlavorConfig.ENABLE_OLED_FEATURES && oledProtection.enterManualPureMode()) {
                        pureModeConsumedKeyCode = event.keyCode
                    }
                    return true
                }
            }
            if (currentScreen == Screen.SETTINGS && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                when (
                    SettingsNavigationMath.resolveDpadLeftAction(
                        zone = settingsFocusZone,
                        hasSubpage = settingsSubpage != SettingsSubpage.NONE,
                        focusedRowTag = currentFocus?.tag as? String,
                        isEditingText = currentFocus is EditText
                    )
                ) {
                    DpadLeftOutcome.PASS_TO_VIEW -> return super.dispatchKeyEvent(event)
                    DpadLeftOutcome.NO_OP -> return true
                    DpadLeftOutcome.POP_SUBPAGE -> {
                        popSettingsSubpage()
                        return true
                    }
                    DpadLeftOutcome.FOCUS_SIDEBAR -> {
                        focusSettingsSidebar(settingsCategory)
                        return true
                    }
                }
            }
            if (currentScreen == Screen.SETTINGS && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (settingsFocusZone == SettingsFocusZone.SIDEBAR) {
                    enterSettingsRightColumn()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
            HomeFocusMath.shouldRouteHeaderDownToApps(
                isHomeScreen = currentScreen == Screen.HOME,
                focusInHeader = isFocusInHomeHeader(),
                appsCount = b.appsRow.childCount
            )
        ) {
            if (focusHomeAppsRow()) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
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
                text = ": $descLabel"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(0xFFB3B8C3.toInt())
                typeface = fontMedium
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (5 * density).toInt()
                }
            }
            group.addView(keyView)
            group.addView(descView)
            bar.addView(group)
        }
    }

    private fun formatWordmark(wordmark: String, accentColor: Int?): CharSequence {
        if (accentColor == null) return wordmark
        val plusIdx = wordmark.indexOf('+')
        if (plusIdx < 0) return wordmark
        return SpannableString(wordmark).apply {
            setSpan(
                ForegroundColorSpan(accentColor),
                plusIdx,
                plusIdx + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun showToast(message: String) {
        mainHandler.removeCallbacks(toastHideRunnable)
        b.toastView.text = message
        b.toastView.visibility = View.VISIBLE
        b.toastView.animate().alpha(1f).setDuration(160).start()
        mainHandler.postDelayed(toastHideRunnable, 3000L)
    }

    companion object {
        // Garantit que l'animation de bienvenue ne se lance qu'au vrai démarrage à froid du processus.
        private var coldBootWelcomeConsumed = false
    }
}

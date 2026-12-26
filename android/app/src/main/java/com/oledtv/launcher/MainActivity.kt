package com.oledtv.launcher

import android.Manifest
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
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
import com.oledtv.launcher.databinding.ItemSettingsRowBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), LocalUploadServer.Listener {

    private enum class Screen { HOME, DRAWER, SEARCH, SETTINGS, IMPORT, ONBOARDING }
    private enum class SettingsSubmenu {
        MAIN,
        HOME,
        APPEARANCE,
        SYSTEM,
        HOME_APPS,
        AUDIO_PICKER,
        HDMI_OVERRIDES,
        WEATHER_SEARCH,
        TV_HEALTH
    }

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

    private lateinit var settingsFocusIndicator: UiMotion.SlidingIndicatorController
    private var pendingSettingsScrollRunnable: Runnable? = null
    private var unlockSettingsIndicatorRunnable: Runnable? = null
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
    private var importReturnSubmenu = SettingsSubmenu.APPEARANCE
    private var importReturnFocusKey = "import"
    private var importInitialTab: String? = null
    private var currentSettingsFocusKey: String? = null
    private var settingsSubmenu = SettingsSubmenu.MAIN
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
            if (activityResumed && currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.TV_HEALTH) {
                updateTvHealthRowsInPlace()
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }
    private var healthRamRowRef: ItemSettingsRowBinding? = null
    private var healthFpsRowRef: ItemSettingsRowBinding? = null
    private var healthGpuRowRef: ItemSettingsRowBinding? = null
    private var healthOledRowRef: ItemSettingsRowBinding? = null
    private var mediaVolumeRowRef: ItemSettingsRowBinding? = null
    private val systemAudioManager: AudioManager? by lazy {
        getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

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

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val streamType = intent?.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC)
                ?: AudioManager.STREAM_MUSIC
            if (streamType == AudioManager.STREAM_MUSIC) {
                refreshMediaVolumeRowIfVisible()
            }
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
        settingsFocusIndicator = UiMotion.SlidingIndicatorController(b.settingsView.settingsFocusIndicator)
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
        val volumeFilter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
        }
        runCatching {
            ContextCompat.registerReceiver(this, volumeReceiver, volumeFilter, ContextCompat.RECEIVER_EXPORTED)
        }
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
            (settingsSubmenu == SettingsSubmenu.APPEARANCE || settingsSubmenu == SettingsSubmenu.MAIN)
        ) {
            rebuildSettingsList(currentSettingsFocusKey)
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
        if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.TV_HEALTH) {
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
        runCatching { unregisterReceiver(clockReceiver) }
        runCatching { unregisterReceiver(volumeReceiver) }
        unregisterNetworkCallback()
        hdmiController.unregisterChangeListener()
        updateSeasonalOverlayActive()
        oledProtection.stop()
        slideshowController.pause()
        spotifyController.onHostStop()
        ambientMusic.onHostStop()
        stopImportServer()
        if (::drawerAdapter.isInitialized) {
            drawerAdapter.releaseIconCache(b.drawerView.drawerGrid)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        if (::drawerAdapter.isInitialized) {
            drawerAdapter.releaseIconCache(b.drawerView.drawerGrid)
        }
        homeVisualCache.clear()
        pendingHomeVisualLoads.clear()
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

        when (mode) {
            LauncherPrefs.BG_BLACK -> {
                auroraLoadGen++
                slideshowController.stop(clearViews = true)
                releaseAuroraBitmap()
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.setImageDrawable(null)
                b.bgImage.visibility = View.GONE
                b.bgVeil.visibility = View.GONE
                applyHeaderReadability(false)
                oledProtection.setBackgroundAnimated(false)
            }
            LauncherPrefs.BG_STARS -> {
                auroraLoadGen++
                slideshowController.stop(clearViews = true)
                releaseAuroraBitmap()
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                applyHeaderReadability(false)
                b.bgImage.setImageResource(R.drawable.bg_milky_way)
                oledProtection.setBackgroundAnimated(true)
            }
            LauncherPrefs.BG_PHOTO -> {
                auroraLoadGen++
                releaseAuroraBitmap()
                oledProtection.setPhotoMode(true)
                oledProtection.setBackgroundAnimated(false)
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                slideshowController.start(resetIndex = false)
            }
            else -> {
                slideshowController.stop(clearViews = true)
                oledProtection.setPhotoMode(false)
                b.bgImage.animate().cancel()
                b.bgImage.alpha = 1f
                b.bgImage.visibility = View.VISIBLE
                b.bgVeil.visibility = View.VISIBLE
                applyHeaderReadability(false)
                oledProtection.setBackgroundAnimated(true)
                val cached = auroraBitmap
                if (cached != null && !cached.isRecycled) {
                    b.bgImage.setImageBitmap(cached)
                } else {
                    val gen = ++auroraLoadGen
                    executor.execute {
                        val bmp = AuroraRenderer.loadOrGenerate(applicationContext)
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

    private fun releaseAuroraBitmap() {
        val bmp = auroraBitmap ?: return
        auroraBitmap = null
        b.bgImage.setImageDrawable(null)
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
            if (settingsSubmenu == SettingsSubmenu.APPEARANCE || settingsSubmenu == SettingsSubmenu.MAIN) {
                rebuildSettingsList(currentSettingsFocusKey)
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
                    if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                        rebuildSettingsSystemList("demo_video_replay")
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
                    if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                        rebuildSettingsSystemList("demo_video_replay")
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
            row.rowSub.text = "Launcher : ${snap.appPssMb} Mo PSS · Mémoire libre système"
        }
        healthFpsRowRef?.let { row ->
            row.rowValue.text = if (snap.fps > 0) "${snap.fps} FPS" else "Mesure…"
            row.rowSub.text = if (snap.avgFrameTimeMs > 0f) {
                String.format(Locale.FRANCE, "Frame-time moyen : %.1f ms (cible ≤ 16,7 ms)", snap.avgFrameTimeMs)
            } else {
                "Échantillonnage Choreographer en cours…"
            }
        }
        healthGpuRowRef?.let { row ->
            row.rowValue.text = "${snap.perfScore} / ${snap.perfMaxScore}"
            row.rowSub.text = "GPU : ${snap.glRenderer} · Intro : ${snap.welcomeDecisionLabel}"
        }
        healthOledRowRef?.let { row ->
            if (snap.oledFlavorEnabled) {
                row.rowValue.text = if (snap.oledProtectionActive) "Actif" else "Inactif"
                val pureTxt = if (snap.isPureModeActive) "Mode pur actif" else "Veille : ${snap.oledAutoPureDelayLabel}"
                row.rowSub.text = "Pixel-shift Lissajous ±6/±4 dp · $pureTxt"
            } else {
                row.rowValue.text = "TV LED/LCD"
                row.rowSub.text = "Édition TV standard · module OLED désactivé"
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
                if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.HOME_APPS) {
                    rebuildHomeAppsPickerList(currentSettingsFocusKey)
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

    // ---------- Panneau Paramètres (catégories courtes & fluides) ----------

    private fun openSettings(anchor: View? = b.btnGear) {
        cancelSettingsScrollMotion()
        b.settingsView.settingsScroll.scrollTo(0, 0)
        settingsSubmenu = SettingsSubmenu.MAIN
        setScreen(Screen.SETTINGS)
        settingsFocusIndicator.reset()
        UiMotion.animateOriginReveal(b.settingsView.settingsPanel, anchor, fromScale = 0.93f, durationMs = 220L)
        rebuildSettingsList("cat_home")
    }

    private fun navigateSettingsSubmenu(
        target: SettingsSubmenu,
        focusKey: String?,
        forward: Boolean = true,
        anchorView: View? = null
    ) {
        val pivotRatio = if (anchorView != null && b.settingsView.settingsList.height > 0) {
            ((anchorView.top + anchorView.height * 0.5f) / b.settingsView.settingsList.height.toFloat()).coerceIn(0.08f, 0.92f)
        } else {
            0.22f
        }
        cancelSettingsScrollMotion()
        b.settingsView.settingsScroll.scrollTo(0, 0)
        hideSoftKeyboard()
        settingsSubmenu = target
        settingsFocusIndicator.reset()
        rebuildSettingsList(focusKey)
        UiMotion.animateSubmenuTransition(b.settingsView.settingsList, pivotRatio, forward)
    }

    private fun cancelSettingsScrollMotion() {
        val scroll = b.settingsView.settingsScroll
        pendingSettingsScrollRunnable?.let { scroll.removeCallbacks(it) }
        pendingSettingsScrollRunnable = null
        unlockSettingsIndicatorRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockSettingsIndicatorRunnable = null
        settingsFocusIndicator.setScrollLocked(false)
    }

    private fun scrollSettingsToRow(rowView: View) {
        val scroll = b.settingsView.settingsScroll
        pendingSettingsScrollRunnable?.let { scroll.removeCallbacks(it) }
        val r = Runnable {
            pendingSettingsScrollRunnable = null
            val h = scroll.height
            val child = scroll.getChildAt(0)
            if (h <= 0 || child == null) {
                if (rowView.isFocused) settingsFocusIndicator.moveTo(rowView)
                return@Runnable
            }
            val maxScrollY = (child.height - h).coerceAtLeast(0)
            val pad = (24 * resources.displayMetrics.density).toInt()
            val listTop = b.settingsView.settingsList.top
            val top = listTop + rowView.top - pad
            val bottom = listTop + rowView.bottom + pad
            val sy = scroll.scrollY
            val targetY = when {
                top < sy -> top.coerceIn(0, maxScrollY)
                bottom > sy + h -> (bottom - h).coerceIn(0, maxScrollY)
                else -> sy
            }
            if (targetY != sy) {
                settingsFocusIndicator.setScrollLocked(true)
                scroll.scrollTo(0, targetY)
                if (rowView.isFocused) {
                    settingsFocusIndicator.moveTo(rowView, instant = true)
                }
                unlockSettingsIndicatorRunnable?.let { mainHandler.removeCallbacks(it) }
                val unlock = Runnable {
                    unlockSettingsIndicatorRunnable = null
                    settingsFocusIndicator.setScrollLocked(false)
                }
                unlockSettingsIndicatorRunnable = unlock
                mainHandler.postDelayed(unlock, 180L)
            } else if (rowView.isFocused) {
                settingsFocusIndicator.moveTo(rowView)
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

    private fun addSettingsHeader(list: LinearLayout, title: String) {
        val density = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = title.uppercase(Locale.getDefault())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(0x8594A3B8.toInt())
            letterSpacing = 0.14f
            typeface = ResourcesCompat.getFont(this@MainActivity, R.font.manrope_bold)
            setPadding((6 * density).toInt(), (14 * density).toInt(), 0, (7 * density).toInt())
        }
        list.addView(tv)
    }

    private fun addSettingsBackRow(
        list: LinearLayout,
        key: String,
        label: String,
        onBack: () -> Unit
    ) {
        val row = ItemSettingsRowBinding.inflate(LayoutInflater.from(this), list, false)
        row.rowLabel.text = "◀  $label"
        row.root.setOnClickListener { onBack() }
        bindRowFocus(row, key, isAction = false)
        list.addView(row.root)
    }

    private fun setSettingsHeader(
        breadcrumb: String,
        title: String,
        subtitle: String,
        isRoot: Boolean = false
    ) {
        b.settingsView.settingsBreadcrumb.text = breadcrumb
        b.settingsView.settingsTitle.text = title
        b.settingsView.settingsSubtitle.text = subtitle
        b.settingsView.settingsSubtitle.visibility = if (subtitle.isNotBlank()) View.VISIBLE else View.GONE
        b.settingsView.settingsFooterBackLabel.text = if (isRoot) "Fermer" else "Précédent"
    }

    private fun rebuildSettingsList(focusKey: String? = currentSettingsFocusKey) {
        if (settingsSubmenu != SettingsSubmenu.TV_HEALTH) {
            stopHealthMonitoring()
        }
        if (settingsSubmenu != SettingsSubmenu.APPEARANCE) {
            mediaVolumeRowRef = null
        }
        when (settingsSubmenu) {
            SettingsSubmenu.MAIN -> rebuildSettingsMainList(focusKey)
            SettingsSubmenu.HOME -> rebuildSettingsHomeList(focusKey)
            SettingsSubmenu.APPEARANCE -> rebuildSettingsAppearanceList(focusKey)
            SettingsSubmenu.SYSTEM -> rebuildSettingsSystemList(focusKey)
            SettingsSubmenu.HOME_APPS -> rebuildHomeAppsPickerList(focusKey)
            SettingsSubmenu.AUDIO_PICKER -> rebuildAudioPickerList(focusKey)
            SettingsSubmenu.HDMI_OVERRIDES -> rebuildHdmiOverridesList(focusKey)
            SettingsSubmenu.WEATHER_SEARCH -> rebuildWeatherSearchList(focusKey)
            SettingsSubmenu.TV_HEALTH -> rebuildTvHealthList(focusKey)
        }
    }

    private fun rebuildSettingsMainList(focusKey: String? = "cat_home") {
        setSettingsHeader(
            breadcrumb = if (FlavorConfig.ENABLE_OLED_FEATURES) "OLED TV LAUNCHER" else "TV LAUNCHER",
            title = getString(R.string.settings_title),
            subtitle = "Personnalisation, effets saisonniers & système",
            isRoot = true
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)

        fun addCategoryRow(
            key: String,
            title: String,
            subtitle: String,
            target: SettingsSubmenu,
            initialFocus: String
        ) {
            val row = ItemSettingsRowBinding.inflate(inflater, list, false)
            row.rowLabel.text = title
            row.rowSub.visibility = View.VISIBLE
            row.rowSub.text = subtitle
            row.rowValue.visibility = View.VISIBLE
            row.rowValue.text = "▶"
            row.root.setOnClickListener {
                navigateSettingsSubmenu(target, initialFocus, forward = true, anchorView = row.root)
            }
            bindRowFocus(row, key, isAction = false)
            list.addView(row.root)
        }

        val displayedCount = currentDisplayedHomeApps().size
        val weatherLabel = WeatherCities.resolveFromPrefs(prefs).label
        addCategoryRow(
            key = "cat_home",
            title = "Écran d’accueil",
            subtitle = "$displayedCount applis · Météo ($weatherLabel) · Entrées HDMI",
            target = SettingsSubmenu.HOME,
            initialFocus = "home_apps_menu"
        )

        val bgLabel = when (prefs.bgMode) {
            LauncherPrefs.BG_BLACK -> getString(R.string.bg_black_title)
            LauncherPrefs.BG_STARS -> "Étoiles"
            LauncherPrefs.BG_PHOTO -> if (slideshowController.currentPhotoCount() > 1) "Diaporama" else "Photo"
            else -> "Aurore"
        }
        val effectsSummary = if (prefs.performanceMode) {
            "Mode Performance"
        } else {
            SeasonalCatalog.effectModeLabel(prefs.seasonalEffectMode)
        }
        val audioSummary = if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
            if (spotifyController.isReady) "Spotify ✓" else "Spotify"
        } else {
            "Musique"
        }
        addCategoryRow(
            key = "cat_appearance",
            title = "Apparence & Effets",
            subtitle = "$bgLabel · $effectsSummary · $audioSummary",
            target = SettingsSubmenu.APPEARANCE,
            initialFocus = "bg_mode_cycle"
        )

        val phoneRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        phoneRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        phoneRow.rowPreview.visibility = View.VISIBLE
        phoneRow.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        phoneRow.rowPreview.setBackgroundColor(0x40818CF8)
        val p = (3 * resources.displayMetrics.density).toInt()
        phoneRow.rowPreview.setPadding(p, p, p, p)
        phoneRow.rowPreview.setImageResource(R.drawable.ic_phone_upload)
        phoneRow.rowLabel.text = "Importer / Configurer depuis le téléphone"
        phoneRow.rowSub.visibility = View.VISIBLE
        phoneRow.rowSub.text = "QR Code · Photos, musiques, Spotify & météo"
        phoneRow.rowValue.visibility = View.VISIBLE
        phoneRow.rowValue.text = "QR ▶"
        phoneRow.root.setOnClickListener {
            openImportModal(
                anchor = phoneRow.root,
                returnSubmenu = SettingsSubmenu.MAIN,
                returnFocusKey = "cat_phone_portal"
            )
        }
        bindRowFocus(phoneRow, "cat_phone_portal", isAction = true)
        list.addView(phoneRow.root)

        val autoPerf = DevicePerfProbe.evaluateNow(this, prefs)
        addCategoryRow(
            key = "cat_tv_health",
            title = "Santé TV",
            subtitle = "RAM live · FPS interface · Score GPU (${autoPerf.score}/${autoPerf.maxScore})",
            target = SettingsSubmenu.TV_HEALTH,
            initialFocus = "health_back"
        )

        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            val oledLabel = if (prefs.oledProtectionEnabled) {
                "OLED ON (${OledProtectionMath.formatDelay(prefs.oledPureDelaySec)})"
            } else {
                "Protection OLED OFF"
            }
            addCategoryRow(
                key = "cat_system",
                title = "Système / OLED",
                subtitle = "$oledLabel · OTA v${BuildConfig.VERSION_NAME} · Export JSON",
                target = SettingsSubmenu.SYSTEM,
                initialFocus = "oled_protection_toggle"
            )
        } else {
            addCategoryRow(
                key = "cat_system",
                title = "Système",
                subtitle = "OTA v${BuildConfig.VERSION_NAME} · Sauvegarde JSON",
                target = SettingsSubmenu.SYSTEM,
                initialFocus = "ota_check"
            )
        }

        focusSettingsRowByTag(list, focusKey)
    }

    private fun rebuildSettingsHomeList(focusKey: String? = "home_apps_menu") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Écran d’accueil",
            title = "Écran d’accueil",
            subtitle = "Applications favorites, météo locale & entrées HDMI"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val previewStrokePx = (1f * density).toInt().coerceAtLeast(1)

        addSettingsBackRow(list, "home_back", "Paramètres") {
            navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_home", forward = false)
        }

        // Applications favorites (sélection + ordre)
        val displayedCount = currentDisplayedHomeApps().size
        val favAppsRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        favAppsRow.rowLabel.text = "Applications favorites"
        favAppsRow.rowSub.visibility = View.VISIBLE
        favAppsRow.rowSub.text = "$displayedCount affichée(s) · cocher et réordonner"
        favAppsRow.rowValue.visibility = View.VISIBLE
        favAppsRow.rowValue.text = "Choisir ▶"
        favAppsRow.root.setOnClickListener {
            navigateSettingsSubmenu(SettingsSubmenu.HOME_APPS, "home_apps_back", forward = true, anchorView = favAppsRow.root)
        }
        bindRowFocus(favAppsRow, "home_apps_menu", isAction = false)
        list.addView(favAppsRow.root)

        // Météo (visible par défaut, désactivable)
        val weatherToggleRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        weatherToggleRow.rowLabel.text = "Afficher la météo"
        weatherToggleRow.rowSub.visibility = View.VISIBLE
        weatherToggleRow.rowSub.text = "Pilule météo Open-Meteo en haut à droite"
        val toggleWeatherWidget = {
            prefs.showWeatherWidget = !prefs.showWeatherWidget
            updateSquishyToggleInPlace(weatherToggleRow, prefs.showWeatherWidget, animate = true)
            renderWeather(lastWeatherReading)
            if (prefs.showWeatherWidget) refreshWeatherAsync(force = false)
        }
        bindSquishyToggleRow(weatherToggleRow, "weather_widget_toggle", { prefs.showWeatherWidget }, toggleWeatherWidget)
        list.addView(weatherToggleRow.root)

        // Météo / recherche libre de ville (Open-Meteo)
        val weatherRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        val weatherKey = "weather_city"
        val curWeatherPreset = WeatherCities.resolveFromPrefs(prefs)
        weatherRow.rowLabel.text = "Météo / Ville"
        weatherRow.rowSub.visibility = View.VISIBLE
        weatherRow.rowSub.text = "Rechercher n’importe quelle ville (Open-Meteo)"
        weatherRow.rowValue.visibility = View.VISIBLE
        weatherRow.rowValue.text = "${curWeatherPreset.label} ▶"
        weatherRow.root.setOnClickListener {
            weatherSearchQuery = ""
            weatherSearchResults = emptyList()
            weatherSearchError = false
            weatherSearchInProgress = false
            navigateSettingsSubmenu(SettingsSubmenu.WEATHER_SEARCH, "weather_search_input", forward = true, anchorView = weatherRow.root)
        }
        bindRowFocus(weatherRow, weatherKey, isAction = false)
        list.addView(weatherRow.root)

        addSettingsHeader(list, getString(R.string.settings_section_inputs))

        // Option pour masquer ou afficher la tuile « Barre de son »
        val soundbarRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        soundbarRow.rowLabel.text = "Afficher la barre de son"
        soundbarRow.rowSub.visibility = View.VISIBLE
        soundbarRow.rowSub.text = "Masquer ou afficher les appareils Audio System / Samsung"
        val toggleSoundbar = {
            prefs.showSoundbarTile = !prefs.showSoundbarTile
            updateSquishyToggleInPlace(soundbarRow, prefs.showSoundbarTile, animate = true)
            renderConsoles()
        }
        bindSquishyToggleRow(soundbarRow, "show_soundbar_toggle", { prefs.showSoundbarTile }, toggleSoundbar)
        list.addView(soundbarRow.root)
        val portStatesCount = LauncherConfig.MAX_HDMI_PORTS + 1
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            val rowKey = "console_${console.id}"
            val row = ItemSettingsRowBinding.inflate(inflater, list, false)
            val cp = (3 * density).toInt()
            row.rowPreview.visibility = View.VISIBLE
            row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
            row.rowPreview.setPadding(cp, cp, cp, cp)
            row.rowLabel.text = console.label
            row.rowArrowLeft.visibility = View.VISIBLE
            row.rowValue.visibility = View.VISIBLE
            row.rowArrowRight.visibility = View.VISIBLE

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
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        cycle(-1)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        cycle(1)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(row, rowKey, isAction = false)
            list.addView(row.root)
        }

        val hdmiOverrideRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        hdmiOverrideRow.rowLabel.text = "Box TV & appareils HDMI"
        hdmiOverrideRow.rowSub.visibility = View.VISIBLE
        hdmiOverrideRow.rowSub.text = "Orange, Bbox, Freebox, Canal+, consoles…"
        hdmiOverrideRow.rowValue.visibility = View.VISIBLE
        hdmiOverrideRow.rowValue.text = "Choisir ▶"
        hdmiOverrideRow.root.setOnClickListener {
            navigateSettingsSubmenu(
                SettingsSubmenu.HDMI_OVERRIDES,
                "hdmi_style_${LauncherConfig.DEFAULT_CONSOLES.first().id}",
                forward = true,
                anchorView = hdmiOverrideRow.root
            )
        }
        bindRowFocus(hdmiOverrideRow, "hdmi_overrides_menu", isAction = false)
        list.addView(hdmiOverrideRow.root)

        focusSettingsRowByTag(list, focusKey)
    }

    private fun updateBgPreview(preview: ImageView, mode: String) {
        when (mode) {
            LauncherPrefs.BG_BLACK -> {
                preview.setImageDrawable(null)
                preview.setBackgroundColor(Color.BLACK)
            }
            LauncherPrefs.BG_STARS -> {
                preview.setBackgroundColor(Color.TRANSPARENT)
                preview.setImageResource(R.drawable.bg_milky_way)
            }
            LauncherPrefs.BG_PHOTO -> {
                preview.setBackgroundColor(0xFF252730.toInt())
                val firstFile = prefs.slideshowPhotoFiles(this).firstOrNull()
                if (firstFile != null) {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = 16
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val bmp = runCatching { BitmapFactory.decodeFile(firstFile.absolutePath, opts) }.getOrNull()
                    preview.setImageBitmap(bmp)
                } else {
                    preview.setImageDrawable(null)
                }
            }
            else -> {
                preview.setBackgroundColor(Color.TRANSPARENT)
                val cached = auroraBitmap
                if (cached != null && !cached.isRecycled) preview.setImageBitmap(cached)
                else preview.setImageDrawable(
                    GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(0xFF18348C.toInt(), 0xFF4E1C8C.toInt(), 0xFF05050B.toInt())
                    )
                )
            }
        }
    }

    private fun rebuildSettingsAppearanceList(focusKey: String? = "bg_mode_cycle") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Apparence & Effets",
            title = "Apparence & Effets",
            subtitle = "Fond d’écran, saisons, mode performance & musique"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        addSettingsBackRow(list, "appearance_back", "Paramètres") {
            navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_appearance", forward = false)
        }

        val photoCount = slideshowController.currentPhotoCount()
        val bgOptions = buildList {
            add(LauncherPrefs.BG_AURORA to "Aurore boréale")
            add(LauncherPrefs.BG_BLACK to getString(R.string.bg_black_title))
            add(LauncherPrefs.BG_STARS to "Espace étoilé")
            if (photoCount > 0) {
                add(LauncherPrefs.BG_PHOTO to if (photoCount > 1) "Diaporama ($photoCount)" else "Photo importée")
            }
        }
        val bgRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        bgRow.rowLabel.text = "Fond d’écran"
        bgRow.rowPreview.visibility = View.VISIBLE
        bgRow.rowArrowLeft.visibility = View.VISIBLE
        bgRow.rowValue.visibility = View.VISIBLE
        bgRow.rowArrowRight.visibility = View.VISIBLE
        val refreshBgRow = {
            val curIdx = bgOptions.indexOfFirst { it.first == prefs.bgMode }.coerceAtLeast(0)
            updateBgPreview(bgRow.rowPreview, prefs.bgMode)
            bgRow.rowValue.text = bgOptions[curIdx].second
        }
        refreshBgRow()
        val cycleBg = { delta: Int ->
            val curIdx = bgOptions.indexOfFirst { it.first == prefs.bgMode }.coerceAtLeast(0)
            val nextIdx = ((curIdx + delta) % bgOptions.size + bgOptions.size) % bgOptions.size
            prefs.bgMode = bgOptions[nextIdx].first
            refreshBgRow()
            applyBackground()
        }
        bgRow.root.setOnClickListener { cycleBg(1) }
        bgRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    cycleBg(-1)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycleBg(1)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(bgRow, "bg_mode_cycle", isAction = false)
        list.addView(bgRow.root)

        if (photoCount > 0) {
            val intervalRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            intervalRow.rowLabel.text = "Durée par image"
            intervalRow.rowArrowLeft.visibility = View.VISIBLE
            intervalRow.rowValue.visibility = View.VISIBLE
            intervalRow.rowArrowRight.visibility = View.VISIBLE
            val refreshIntervalRow = {
                val cur = prefs.slideshowIntervalSec
                intervalRow.rowValue.text = SlideshowMath.formatInterval(cur)
                val (canLeft, canRight) = SlideshowMath.arrowBounds(SlideshowMath.INTERVALS_SEC, cur)
                updateBoundedArrows(intervalRow, canLeft, canRight)
            }
            refreshIntervalRow()
            val adjustInterval = { delta: Int, wrap: Boolean ->
                val next = SlideshowMath.stepInterval(prefs.slideshowIntervalSec, delta, wrap)
                if (next != prefs.slideshowIntervalSec) {
                    prefs.slideshowIntervalSec = next
                    slideshowController.onIntervalChanged()
                }
                refreshIntervalRow()
            }
            intervalRow.root.setOnClickListener { adjustInterval(1, true) }
            intervalRow.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        adjustInterval(-1, false)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        adjustInterval(1, false)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(intervalRow, "slideshow_interval", isAction = false)
            list.addView(intervalRow.root)
        }

        val importRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        importRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        importRow.rowPreview.visibility = View.VISIBLE
        importRow.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        importRow.rowPreview.setBackgroundColor(0x40818CF8)
        val p = (3 * density).toInt()
        importRow.rowPreview.setPadding(p, p, p, p)
        importRow.rowPreview.setImageResource(R.drawable.ic_phone_upload)
        importRow.rowLabel.text = "Importer / Configurer (téléphone)"
        importRow.rowSub.visibility = View.VISIBLE
        importRow.rowSub.text = if (photoCount > 0) {
            "$photoCount photo(s) · Musiques & météo via QR Wi-Fi local"
        } else {
            "Photos diaporama, musiques & météo via QR Wi-Fi local"
        }
        bindRowFocus(importRow, "import", isAction = true)
        importRow.root.setOnClickListener {
            openImportModal(
                anchor = importRow.root,
                returnSubmenu = SettingsSubmenu.APPEARANCE,
                returnFocusKey = "import"
            )
        }
        list.addView(importRow.root)

        if (photoCount > 0) {
            val clearPhotosRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            clearPhotosRow.rowLabel.text = "Effacer la galerie photo"
            clearPhotosRow.rowValue.visibility = View.VISIBLE
            clearPhotosRow.rowValue.text = "$photoCount photo(s)"
            clearPhotosRow.root.setOnClickListener {
                prefs.clearSlideshowPhotos(this)
                if (prefs.bgMode == LauncherPrefs.BG_PHOTO) {
                    prefs.bgMode = LauncherPrefs.BG_AURORA
                }
                applyBackground()
                showToast("Galerie photo effacée")
                rebuildSettingsAppearanceList("import")
            }
            bindRowFocus(clearPhotosRow, "slideshow_clear", isAction = false)
            list.addView(clearPhotosRow.root)
        }

        addSettingsHeader(list, "Effets & Performance")

        val perfRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        val effectModeRow = ItemSettingsRowBinding.inflate(inflater, list, false)

        val refreshEffectModeSub = {
            effectModeRow.rowSub.text = if (prefs.performanceMode) {
                "En pause (Mode Performance actif)"
            } else {
                "4 saisons (Hiver, Printemps, Été, Automne) ou Météo live"
            }
        }

        perfRow.rowLabel.text = "Mode Performance (sans effets)"
        perfRow.rowSub.visibility = View.VISIBLE
        perfRow.rowSub.text = "Coupe effets saisonniers, météo live et animations lourdes"
        val togglePerf = {
            prefs.performanceMode = !prefs.performanceMode
            UiMotion.reducedMotion = prefs.performanceMode
            oledProtection.setPerformanceMode(prefs.performanceMode)
            applySeasonalOverlay()
            updateSquishyToggleInPlace(perfRow, prefs.performanceMode, animate = true)
            refreshEffectModeSub()
        }
        bindSquishyToggleRow(perfRow, "performance_mode_toggle", { prefs.performanceMode }, togglePerf)
        list.addView(perfRow.root)

        var autoSeasonalRowRef: ItemSettingsRowBinding? = null
        var trackRowRef: ItemSettingsRowBinding? = null
        var customAudioRowRef: ItemSettingsRowBinding? = null

        effectModeRow.rowLabel.text = "Effets saisonniers & météo"
        effectModeRow.rowSub.visibility = View.VISIBLE
        refreshEffectModeSub()
        effectModeRow.rowArrowLeft.visibility = View.VISIBLE
        effectModeRow.rowValue.visibility = View.VISIBLE
        effectModeRow.rowArrowRight.visibility = View.VISIBLE
        effectModeRow.rowValue.text = SeasonalCatalog.effectModeLabel(prefs.seasonalEffectMode)
        val cycleEffect = { delta: Int ->
            val next = SeasonalCatalog.cycleEffectMode(prefs.seasonalEffectMode, delta)
            prefs.seasonalEffectMode = next
            if (next != LauncherPrefs.EFFECT_MODE_OFF && prefs.performanceMode) {
                prefs.performanceMode = false
                UiMotion.reducedMotion = false
                oledProtection.setPerformanceMode(false)
                updateSquishyToggleInPlace(perfRow, false, animate = true)
            }
            effectModeRow.rowValue.text = SeasonalCatalog.effectModeLabel(next)
            refreshEffectModeSub()
            applySeasonalOverlay()
            ambientMusic.refreshFromPrefs(userInitiated = false)
            val season = ambientMusic.activeSeason()
            val tracks = ambientMusic.availableTracks(season)
            autoSeasonalRowRef?.rowSub?.text = if (prefs.ambientMusicAutoSeasonal) {
                "Saison active : ${SeasonalCatalog.label(season)} (${tracks.size} piste(s))"
            } else {
                "Toutes saisons (${tracks.size} piste(s))"
            }
            trackRowRef?.rowValue?.text = ambientMusic.currentTrack(season)?.title ?: "—"
            val customCnt = tracks.count { it.isCustom }
            customAudioRowRef?.rowSub?.text = if (customCnt > 0) {
                "$customCnt piste(s) perso ajoutée(s)"
            } else {
                "Importer des .mp3 / .ogg depuis le stockage TV"
            }
        }
        effectModeRow.root.setOnClickListener { cycleEffect(1) }
        effectModeRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    cycleEffect(-1)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycleEffect(1)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(effectModeRow, "seasonal_effect_mode", isAction = false)
        list.addView(effectModeRow.root)

        val decorRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        decorRow.rowLabel.text = "Guirlande de Noël"
        decorRow.rowSub.visibility = View.VISIBLE
        decorRow.rowSub.text = "Lumière blanche/argentée sobre en mode Hiver"
        val toggleDecor = {
            prefs.seasonalDecorMode = if (prefs.isGarlandEnabled) {
                LauncherPrefs.DECOR_OFF
            } else {
                LauncherPrefs.DECOR_GARLAND
            }
            updateSquishyToggleInPlace(decorRow, prefs.isGarlandEnabled, animate = true)
            applySeasonalOverlay()
        }
        bindSquishyToggleRow(decorRow, "seasonal_decor", { prefs.isGarlandEnabled }, toggleDecor)
        list.addView(decorRow.root)

        val pureSnowRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        pureSnowRow.rowLabel.text = "Flocons sur fond pur uniquement"
        pureSnowRow.rowSub.visibility = View.VISIBLE
        pureSnowRow.rowSub.text = "Masque la neige sur les tuiles pour éviter l’overdraw (auto si GPU ≤ 4/9)"
        val currentPureSnow = {
            val score = DevicePerfProbe.evaluateNow(this, prefs).score
            prefs.resolveSnowOnlyOnPureBg(score)
        }
        val togglePureSnow = {
            val next = !currentPureSnow()
            prefs.snowOnlyOnPureBgPref = if (next) 1 else 0
            updateSquishyToggleInPlace(pureSnowRow, next, animate = true)
            applySeasonalOverlay()
        }
        bindSquishyToggleRow(pureSnowRow, "seasonal_pure_bg_only", currentPureSnow, togglePureSnow)
        list.addView(pureSnowRow.root)

        addSettingsHeader(list, "Musique d’ambiance")

        val audioSourceRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        audioSourceRow.rowLabel.text = "Source audio"
        audioSourceRow.rowSub.visibility = View.VISIBLE
        audioSourceRow.rowSub.text = "Musiques locales (défaut) ou mini-contrôleur Spotify"
        audioSourceRow.rowArrowLeft.visibility = View.VISIBLE
        audioSourceRow.rowValue.visibility = View.VISIBLE
        audioSourceRow.rowArrowRight.visibility = View.VISIBLE
        audioSourceRow.rowValue.text = if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
            "Spotify"
        } else {
            "Musiques locales"
        }
        val toggleAudioSource = {
            prefs.audioSource = if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
                LauncherPrefs.AUDIO_SOURCE_LOCAL
            } else {
                LauncherPrefs.AUDIO_SOURCE_SPOTIFY
            }
            syncAudioConflictAndSpotifyUi()
            rebuildSettingsAppearanceList("ambient_audio_source")
        }
        audioSourceRow.root.setOnClickListener { toggleAudioSource() }
        audioSourceRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
            ) {
                toggleAudioSource()
                return@setOnKeyListener true
            }
            false
        }
        bindRowFocus(audioSourceRow, "ambient_audio_source", isAction = false)
        list.addView(audioSourceRow.root)

        val spotifyAccountRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        spotifyAccountRow.rowPreview.visibility = View.VISIBLE
        spotifyAccountRow.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
        val spPad = (3 * density).toInt()
        spotifyAccountRow.rowPreview.setPadding(spPad, spPad, spPad, spPad)
        spotifyAccountRow.rowPreview.setBackgroundColor(0x331ED760)
        spotifyAccountRow.rowPreview.setImageResource(R.drawable.ic_brand_spotify)
        spotifyAccountRow.rowSub.visibility = View.VISIBLE
        spotifyAccountRow.rowValue.visibility = View.VISIBLE

        if (spotifyController.isCloudOAuthMode) {
            val spotifyConnected = spotifyController.isConnected
            spotifyAccountRow.rowLabel.text = if (spotifyConnected) "Spotify Cloud connecté" else "Connecter Spotify Cloud"
            spotifyAccountRow.rowSub.text = if (spotifyConnected) {
                "Mode OAuth avancé · OK pour déconnecter"
            } else {
                "Mode OAuth avancé via QR code téléphone"
            }
            spotifyAccountRow.rowValue.text = if (spotifyConnected) "Déconnecter" else "QR ▶"
            spotifyAccountRow.root.setOnClickListener {
                if (spotifyController.isConnected) {
                    spotifyController.disconnect()
                    showToast("Spotify déconnecté")
                    rebuildSettingsAppearanceList("spotify_account")
                } else {
                    openImportModal(
                        anchor = spotifyAccountRow.root,
                        returnScreen = Screen.SETTINGS,
                        returnSubmenu = SettingsSubmenu.APPEARANCE,
                        returnFocusKey = "spotify_account",
                        initialTab = "spotify"
                    )
                }
            }
            bindRowFocus(spotifyAccountRow, "spotify_account", isAction = !spotifyConnected)
        } else {
            val spotifyInstalled = spotifyController.isSpotifyTvInstalled
            val notifGranted = spotifyController.isNotificationAccessGranted
            when {
                !spotifyInstalled -> {
                    spotifyAccountRow.rowLabel.text = "Installer Spotify TV"
                    spotifyAccountRow.rowSub.text = "Requis pour contrôler Spotify localement sans compte OAuth"
                    spotifyAccountRow.rowValue.text = "Play Store ▶"
                    spotifyAccountRow.root.setOnClickListener {
                        if (!spotifyController.openSpotifyPlayStore()) {
                            showToast("Play Store indisponible — installe Spotify TV")
                        }
                    }
                    bindRowFocus(spotifyAccountRow, "spotify_account", isAction = true)
                }
                !notifGranted -> {
                    spotifyAccountRow.rowLabel.text = "Accès notifications Spotify"
                    spotifyAccountRow.rowSub.text = "Autorise la lecture du titre et des commandes MediaSession"
                    spotifyAccountRow.rowValue.text = "Autoriser ▶"
                    spotifyAccountRow.root.setOnClickListener {
                        if (!spotifyController.openNotificationAccessSettings()) {
                            showToast("Menu masqué sur cette TV — active via ADB (allow_listener)")
                        }
                    }
                    bindRowFocus(spotifyAccountRow, "spotify_account", isAction = true)
                }
                else -> {
                    spotifyAccountRow.rowLabel.text = "Spotify TV prêt"
                    spotifyAccountRow.rowSub.text = "Contrôle local actif (MediaSession) · OK pour ouvrir Spotify TV"
                    spotifyAccountRow.rowValue.text = "Actif ✓"
                    spotifyAccountRow.root.setOnClickListener {
                        ambientMusic.setSuppressedBySpotify(true)
                        if (!spotifyController.launchSpotifyTvApp()) {
                            spotifyController.openSpotifyPlayStore()
                        }
                    }
                    bindRowFocus(spotifyAccountRow, "spotify_account", isAction = false)
                }
            }
        }
        list.addView(spotifyAccountRow.root)

        val activeMusicSeason = ambientMusic.activeSeason()
        val playlistTracks = ambientMusic.availableTracks(activeMusicSeason)

        val musicToggleRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        musicToggleRow.rowLabel.text = "Musique d’ambiance locale"
        if (prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY) {
            musicToggleRow.rowSub.visibility = View.VISIBLE
            musicToggleRow.rowSub.text = "En pause tant que la source Spotify est sélectionnée"
        }
        val toggleMusic = {
            prefs.ambientMusicEnabled = !prefs.ambientMusicEnabled
            updateSquishyToggleInPlace(musicToggleRow, prefs.ambientMusicEnabled, animate = true)
            ambientMusic.refreshFromPrefs(userInitiated = true)
        }
        bindSquishyToggleRow(musicToggleRow, "ambient_music_toggle", { prefs.ambientMusicEnabled }, toggleMusic)
        list.addView(musicToggleRow.root)

        val autoSeasonalRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        autoSeasonalRowRef = autoSeasonalRow
        autoSeasonalRow.rowLabel.text = "Playlist automatique selon la saison"
        autoSeasonalRow.rowSub.visibility = View.VISIBLE
        val refreshAutoSeasonalSub = {
            val s = ambientMusic.activeSeason()
            val tracks = ambientMusic.availableTracks(s)
            autoSeasonalRow.rowSub.text = if (prefs.ambientMusicAutoSeasonal) {
                "Saison active : ${SeasonalCatalog.label(s)} (${tracks.size} piste(s))"
            } else {
                "Toutes saisons (${tracks.size} piste(s))"
            }
            tracks
        }
        refreshAutoSeasonalSub()
        val toggleAutoSeasonal = {
            val hadTracks = playlistTracks.isNotEmpty()
            prefs.ambientMusicAutoSeasonal = !prefs.ambientMusicAutoSeasonal
            ambientMusic.refreshFromPrefs(userInitiated = true)
            val newTracks = refreshAutoSeasonalSub()
            if (hadTracks == newTracks.isNotEmpty()) {
                updateSquishyToggleInPlace(autoSeasonalRow, prefs.ambientMusicAutoSeasonal, animate = true)
                trackRowRef?.rowValue?.text = ambientMusic.currentTrack(ambientMusic.activeSeason())?.title ?: "—"
                val customCnt = newTracks.count { it.isCustom }
                customAudioRowRef?.rowSub?.text = if (customCnt > 0) {
                    "$customCnt piste(s) perso ajoutée(s)"
                } else {
                    "Importer des .mp3 / .ogg depuis le stockage TV"
                }
            } else {
                rebuildSettingsAppearanceList("ambient_music_auto_seasonal")
            }
        }
        bindSquishyToggleRow(
            autoSeasonalRow,
            "ambient_music_auto_seasonal",
            { prefs.ambientMusicAutoSeasonal },
            toggleAutoSeasonal
        )
        list.addView(autoSeasonalRow.root)

        if (playlistTracks.isNotEmpty()) {
            val activeTrack = ambientMusic.currentTrack(activeMusicSeason)
            val trackRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            trackRowRef = trackRow
            trackRow.rowLabel.text = "Piste musicale"
            trackRow.rowArrowLeft.visibility = View.VISIBLE
            trackRow.rowValue.visibility = View.VISIBLE
            trackRow.rowArrowRight.visibility = View.VISIBLE
            trackRow.rowValue.text = activeTrack?.title ?: "—"
            val switchTrack = { delta: Int ->
                val wasEnabled = prefs.ambientMusicEnabled
                prefs.ambientMusicEnabled = true
                ambientMusic.selectTrackByDelta(delta)
                trackRow.rowValue.text = ambientMusic.currentTrack(ambientMusic.activeSeason())?.title ?: "—"
                if (!wasEnabled) {
                    updateSquishyToggleInPlace(musicToggleRow, true, animate = true)
                }
            }
            trackRow.root.setOnClickListener { switchTrack(1) }
            trackRow.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        switchTrack(-1)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        switchTrack(1)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(trackRow, "ambient_music_track", isAction = false)
            list.addView(trackRow.root)

            val modeRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            modeRow.rowLabel.text = "Mode de lecture"
            modeRow.rowArrowLeft.visibility = View.VISIBLE
            modeRow.rowValue.visibility = View.VISIBLE
            modeRow.rowArrowRight.visibility = View.VISIBLE
            modeRow.rowValue.text = AmbientMusicMath.modeLabel(prefs.ambientMusicMode)
            val cycleMode = { delta: Int ->
                val nextMode = AmbientMusicMath.cycleMode(prefs.ambientMusicMode, delta)
                prefs.ambientMusicMode = nextMode
                ambientMusic.refreshFromPrefs(userInitiated = true)
                modeRow.rowValue.text = AmbientMusicMath.modeLabel(nextMode)
            }
            modeRow.root.setOnClickListener { cycleMode(1) }
            modeRow.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        cycleMode(-1)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        cycleMode(1)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(modeRow, "ambient_music_mode", isAction = false)
            list.addView(modeRow.root)
        }

        val mediaVolRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        mediaVolRow.rowLabel.text = "Volume musique"
        mediaVolRow.rowSub.visibility = View.VISIBLE
        mediaVolRow.rowSub.text = "Volume multimédia système (Spotify, musique, TV)"
        mediaVolRow.rowArrowLeft.visibility = View.VISIBLE
        mediaVolRow.rowValue.visibility = View.VISIBLE
        mediaVolRow.rowArrowRight.visibility = View.VISIBLE
        mediaVolumeRowRef = mediaVolRow
        refreshMediaVolumeRow(mediaVolRow)
        val adjustMediaVolume = { delta: Int, wrap: Boolean ->
            val am = systemAudioManager
            if (am != null) {
                val maxVol = runCatching { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
                if (maxVol > 0) {
                    val isMuted = runCatching { am.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)
                    val curVol = if (isMuted) 0 else runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
                    val nextVol = SystemVolumeMath.stepStreamVolume(curVol, maxVol, delta, wrap)
                    runCatching {
                        if (isMuted && nextVol > 0) {
                            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                        }
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                    }
                }
            }
            refreshMediaVolumeRow(mediaVolRow)
        }
        mediaVolRow.root.setOnClickListener { adjustMediaVolume(1, true) }
        mediaVolRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    adjustMediaVolume(-1, false)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    adjustMediaVolume(1, false)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(mediaVolRow, "media_music_volume", isAction = false)
        list.addView(mediaVolRow.root)

        val musicVolRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        musicVolRow.rowLabel.text = "Volume ambiance (local)"
        musicVolRow.rowSub.visibility = View.VISIBLE
        musicVolRow.rowSub.text = "Gain interne des pistes locales du launcher"
        musicVolRow.rowArrowLeft.visibility = View.VISIBLE
        musicVolRow.rowValue.visibility = View.VISIBLE
        musicVolRow.rowArrowRight.visibility = View.VISIBLE
        val refreshMusicVolRow = {
            val cur = prefs.ambientMusicVolumePercent
            musicVolRow.rowValue.text = if (cur == 0) "0 % (Muet)" else "$cur %"
            val (canLeft, canRight) = SlideshowMath.arrowBounds(AmbientMusicMath.VOLUME_STEPS, cur)
            updateBoundedArrows(musicVolRow, canLeft, canRight)
        }
        refreshMusicVolRow()
        val adjustMusicVolume = { delta: Int, wrap: Boolean ->
            val next = AmbientMusicMath.stepVolume(prefs.ambientMusicVolumePercent, delta, wrap)
            if (next != prefs.ambientMusicVolumePercent) {
                prefs.ambientMusicVolumePercent = next
                ambientMusic.applyVolumeNow()
                ambientMusic.refreshFromPrefs(userInitiated = true)
            }
            refreshMusicVolRow()
        }
        musicVolRow.root.setOnClickListener { adjustMusicVolume(1, true) }
        musicVolRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    adjustMusicVolume(-1, false)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    adjustMusicVolume(1, false)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(musicVolRow, "ambient_music_volume", isAction = false)
        list.addView(musicVolRow.root)

        val customAudioRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        customAudioRowRef = customAudioRow
        val customTracksCount = playlistTracks.count { it.isCustom }
        customAudioRow.rowLabel.text = "Ajouter des musiques (TV)"
        customAudioRow.rowSub.visibility = View.VISIBLE
        customAudioRow.rowSub.text = if (customTracksCount > 0) {
            "$customTracksCount piste(s) perso ajoutée(s)"
        } else {
            "Importer des .mp3 / .ogg depuis le stockage TV"
        }
        customAudioRow.rowValue.visibility = View.VISIBLE
        customAudioRow.rowValue.text = "Playlist ▶"
        customAudioRow.root.setOnClickListener { onChooseCustomAudioClicked() }
        bindRowFocus(customAudioRow, "ambient_music_custom", isAction = false)
        list.addView(customAudioRow.root)

        focusSettingsRowByTag(list, focusKey)
    }

    private fun rebuildSettingsSystemList(
        focusKey: String? = if (FlavorConfig.ENABLE_OLED_FEATURES) "oled_protection_toggle" else "ota_check"
    ) {
        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            setSettingsHeader(
                breadcrumb = "Paramètres  ›  Système / OLED",
                title = "Système / OLED",
                subtitle = "Protection dalle OLED, mises à jour OTA & sauvegarde"
            )
        } else {
            setSettingsHeader(
                breadcrumb = "Paramètres  ›  Système",
                title = "Système",
                subtitle = "Mises à jour OTA, sauvegarde & assistant"
            )
        }
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)

        addSettingsBackRow(list, "system_back", "Paramètres") {
            navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_system", forward = false)
        }

        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            val oledToggleRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            val delayRow = ItemSettingsRowBinding.inflate(inflater, list, false)

            oledToggleRow.rowLabel.text = "Protection OLED"
            oledToggleRow.rowSub.visibility = View.VISIBLE
            oledToggleRow.rowSub.text = "Pixel shift + veille anti-burn-in (uniquement sur dalle OLED)"
            val toggleOled = {
                prefs.oledProtectionEnabled = !prefs.oledProtectionEnabled
                oledProtection.setProtectionEnabled(prefs.oledProtectionEnabled)
                updateSquishyToggleInPlace(oledToggleRow, prefs.oledProtectionEnabled, animate = true)
                delayRow.root.visibility = if (prefs.oledProtectionEnabled) View.VISIBLE else View.GONE
            }
            bindSquishyToggleRow(oledToggleRow, "oled_protection_toggle", { prefs.oledProtectionEnabled }, toggleOled)
            list.addView(oledToggleRow.root)

            delayRow.rowLabel.text = "Veille OLED (fond pur)"
            delayRow.rowSub.visibility = View.VISIBLE
            delayRow.rowSub.text = "Masque l’UI après inactivité (anti-burn-in)"
            delayRow.rowArrowLeft.visibility = View.VISIBLE
            delayRow.rowValue.visibility = View.VISIBLE
            delayRow.rowArrowRight.visibility = View.VISIBLE
            val refreshDelayRow = {
                val cur = prefs.oledPureDelaySec
                delayRow.rowValue.text = OledProtectionMath.formatDelay(cur)
                val (canLeft, canRight) = SlideshowMath.arrowBounds(LauncherPrefs.OLED_PURE_DELAYS_SEC, cur)
                updateBoundedArrows(delayRow, canLeft, canRight)
            }
            refreshDelayRow()
            val adjustDelay = { delta: Int, wrap: Boolean ->
                val next = OledProtectionMath.stepDelay(prefs.oledPureDelaySec, delta, wrap)
                prefs.oledPureDelaySec = next
                oledProtection.setAutoPureDelaySeconds(next)
                refreshDelayRow()
            }
            delayRow.root.setOnClickListener { adjustDelay(1, true) }
            delayRow.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        adjustDelay(-1, false)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        adjustDelay(1, false)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(delayRow, "oled_pure_delay", isAction = false)
            delayRow.root.visibility = if (prefs.oledProtectionEnabled) View.VISIBLE else View.GONE
            list.addView(delayRow.root)

            val photoCount = slideshowController.currentPhotoCount()
            val pureRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            pureRow.rowLabel.text = "Lancer le mode fond pur"
            pureRow.rowSub.visibility = View.VISIBLE
            pureRow.rowSub.text = "Aussi accessible via ▼ tout en bas de l’accueil"
            pureRow.rowValue.visibility = View.VISIBLE
            pureRow.rowValue.text = if (photoCount > 0) "Diaporama" else "Fond pur"
            pureRow.root.setOnClickListener {
                setScreen(Screen.HOME)
                b.root.post { oledProtection.enterManualPureMode() }
            }
            bindRowFocus(pureRow, "pure_wallpaper", isAction = false)
            list.addView(pureRow.root)
        }

        addSettingsHeader(list, "Animation & Santé TV")

        val welcomeTriggerRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        welcomeTriggerRow.rowLabel.text = "Animation de bienvenue"
        welcomeTriggerRow.rowSub.visibility = View.VISIBLE
        welcomeTriggerRow.rowSub.text = "Interruptible instantanément sur n’importe quelle touche"
        welcomeTriggerRow.rowArrowLeft.visibility = View.VISIBLE
        welcomeTriggerRow.rowValue.visibility = View.VISIBLE
        welcomeTriggerRow.rowArrowRight.visibility = View.VISIBLE
        val triggerLabel = { t: String ->
            when (t) {
                LauncherPrefs.WELCOME_TRIGGER_FIRST_LAUNCH -> "Premier lancement"
                LauncherPrefs.WELCOME_TRIGGER_OFF -> "Désactivée"
                else -> "À chaque démarrage"
            }
        }
        welcomeTriggerRow.rowValue.text = triggerLabel(prefs.welcomeAnimTrigger)
        val cycleTrigger = { delta: Int ->
            val opts = LauncherPrefs.WELCOME_TRIGGERS
            val idx = opts.indexOf(prefs.welcomeAnimTrigger).coerceAtLeast(0)
            val next = opts[((idx + delta) % opts.size + opts.size) % opts.size]
            prefs.welcomeAnimTrigger = next
            welcomeTriggerRow.rowValue.text = triggerLabel(next)
        }
        welcomeTriggerRow.root.setOnClickListener { cycleTrigger(1) }
        welcomeTriggerRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { cycleTrigger(-1); return@setOnKeyListener true }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { cycleTrigger(1); return@setOnKeyListener true }
            }
            false
        }
        bindRowFocus(welcomeTriggerRow, "welcome_anim_trigger", isAction = false)
        list.addView(welcomeTriggerRow.root)

        val welcomeModeRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        welcomeModeRow.rowLabel.text = "Qualité de l’animation"
        welcomeModeRow.rowSub.visibility = View.VISIBLE
        welcomeModeRow.rowSub.text = "S’adapte automatiquement au GPU/RAM de la TV"
        welcomeModeRow.rowArrowLeft.visibility = View.VISIBLE
        welcomeModeRow.rowValue.visibility = View.VISIBLE
        welcomeModeRow.rowArrowRight.visibility = View.VISIBLE
        val refreshWelcomeModeRow = {
            welcomeModeRow.rowValue.text = DevicePerfScorer.formatModeLabel(prefs.welcomeAnimMode)
        }
        refreshWelcomeModeRow()
        val cycleWelcomeMode = { delta: Int ->
            val modes = LauncherPrefs.WELCOME_MODES
            val curIdx = modes.indexOf(prefs.welcomeAnimMode).coerceAtLeast(0)
            val nextIdx = ((curIdx + delta) % modes.size + modes.size) % modes.size
            prefs.welcomeAnimMode = modes[nextIdx]
            refreshWelcomeModeRow()
        }
        welcomeModeRow.root.setOnClickListener { cycleWelcomeMode(1) }
        welcomeModeRow.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    cycleWelcomeMode(-1)
                    return@setOnKeyListener true
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cycleWelcomeMode(1)
                    return@setOnKeyListener true
                }
            }
            false
        }
        bindRowFocus(welcomeModeRow, "welcome_anim_mode", isAction = false)
        list.addView(welcomeModeRow.root)

        val replayWelcomeRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        replayWelcomeRow.rowLabel.text = "Rejouer l’animation de bienvenue"
        replayWelcomeRow.rowSub.visibility = View.VISIBLE
        replayWelcomeRow.rowSub.text = "Teste le rendu sur cet écran (OK ou Retour pour passer)"
        replayWelcomeRow.rowValue.visibility = View.VISIBLE
        replayWelcomeRow.rowValue.text = "Lire ▶"
        replayWelcomeRow.root.setOnClickListener {
            setScreen(Screen.HOME)
            val forced = when (prefs.welcomeAnimMode) {
                LauncherPrefs.WELCOME_MODE_FALLBACK -> WelcomeAnimDecision.FALLBACK
                LauncherPrefs.WELCOME_MODE_OFF -> WelcomeAnimDecision.FULL
                else -> null
            }
            b.root.post { maybePlayWelcomeAnimation(forced, triggerSource = "replay") }
        }
        bindRowFocus(replayWelcomeRow, "welcome_anim_replay", isAction = false)
        list.addView(replayWelcomeRow.root)

        val replayDemoRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        replayDemoRow.rowLabel.text = "Rejouer la démo vidéo"
        replayDemoRow.rowSub.visibility = View.VISIBLE
        replayDemoRow.rowSub.text = "Streaming 1080p 30 fps (OK ou Retour pour passer)"
        replayDemoRow.rowValue.visibility = View.VISIBLE
        replayDemoRow.rowValue.text = "Lire ▶"
        replayDemoRow.root.setOnClickListener {
            b.root.post { replayDemoVideoFromSettings() }
        }
        bindRowFocus(replayDemoRow, "demo_video_replay", isAction = false)
        list.addView(replayDemoRow.root)

        addSettingsHeader(list, "Mises à jour & Sauvegarde")

        // Mise à jour OTA (GitHub Releases, 100 % à la demande)
        val otaRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        val avail = otaAvailableRelease
        otaRow.rowLabel.text = when {
            otaDownloading -> "Téléchargement de la mise à jour…"
            otaChecking -> "Vérification GitHub Releases…"
            avail != null -> "Installer la mise à jour v${avail.versionName}"
            else -> "Vérifier les mises à jour (OTA)"
        }
        otaRow.rowSub.visibility = View.VISIBLE
        otaRow.rowSub.text = when {
            otaDownloading -> "Téléchargement APK en cours : $otaDownloadPercent %"
            otaStatusText != null -> otaStatusText
            avail != null && avail.changelog.isNotBlank() -> avail.changelog
            else -> "${getString(R.string.app_name)} · v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID}) · à la demande"
        }
        otaRow.rowValue.visibility = View.VISIBLE
        otaRow.rowValue.text = when {
            otaDownloading -> "$otaDownloadPercent %"
            otaChecking -> "…"
            avail != null -> "Installer ▶"
            else -> "Vérifier"
        }
        otaRow.root.setOnClickListener {
            if (otaChecking || otaDownloading) return@setOnClickListener
            val existingApk = otaDownloadedApk
            if (avail != null && existingApk != null && existingApk.isFile) {
                installOtaApk(existingApk)
            } else if (avail != null) {
                downloadAndInstallOta(avail)
            } else {
                checkOtaUpdateAsync()
            }
        }
        bindRowFocus(otaRow, "ota_check", isAction = avail != null)
        list.addView(otaRow.root)

        // Export configuration (.json)
        val exportRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        exportRow.rowLabel.text = "Exporter la configuration (.json)"
        exportRow.rowSub.visibility = View.VISIBLE
        exportRow.rowSub.text = "Sauvegarde toutes les préférences dans ${ConfigBackupManager.BACKUP_FILENAME}"
        exportRow.rowValue.visibility = View.VISIBLE
        exportRow.rowValue.text = "Exporter"
        exportRow.root.setOnClickListener { exportConfigJsonAsync() }
        bindRowFocus(exportRow, "config_export", isAction = false)
        list.addView(exportRow.root)

        // Import configuration (.json)
        val importCfgRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        importCfgRow.rowLabel.text = "Importer une configuration (.json)"
        importCfgRow.rowSub.visibility = View.VISIBLE
        val existingBackup = ConfigBackupManager.findImportableBackupFile(this)
        importCfgRow.rowSub.text = if (existingBackup != null) {
            "Restaurer depuis ${existingBackup.name} (${existingBackup.parentFile?.name ?: "local"})"
        } else {
            "Lit ${ConfigBackupManager.BACKUP_FILENAME} (ou via le portail téléphone QR)"
        }
        importCfgRow.rowValue.visibility = View.VISIBLE
        importCfgRow.rowValue.text = "Importer"
        importCfgRow.root.setOnClickListener { importConfigJsonAsync() }
        bindRowFocus(importCfgRow, "config_import", isAction = false)
        list.addView(importCfgRow.root)

        // Relancer l'assistant 4 étapes
        val wizardRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        wizardRow.rowLabel.text = "Assistant de configuration"
        wizardRow.rowSub.visibility = View.VISIBLE
        wizardRow.rowSub.text = "Météo → Applis favorites → Musique / Spotify → Ports HDMI"
        wizardRow.rowValue.visibility = View.VISIBLE
        wizardRow.rowValue.text = "Lancer ▶"
        wizardRow.root.setOnClickListener { openOnboarding() }
        bindRowFocus(wizardRow, "launch_onboarding", isAction = false)
        list.addView(wizardRow.root)

        addSettingsHeader(list, "Système")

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

        val spotifyCloudRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        spotifyCloudRow.rowLabel.text = "Mode Spotify Cloud (OAuth avancé)"
        spotifyCloudRow.rowSub.visibility = View.VISIBLE
        spotifyCloudRow.rowSub.text = "Option avancée · Par défaut : contrôle local MediaSession"
        val toggleSpotifyCloud = {
            val next = !prefs.spotifyCloudOAuthEnabled
            spotifyController.setCloudOAuthMode(next)
            syncAudioConflictAndSpotifyUi()
            updateSquishyToggleInPlace(spotifyCloudRow, next, animate = true)
            showToast(
                if (next) "Mode Spotify Cloud (OAuth) activé" else "Mode Spotify local (MediaSession) activé"
            )
        }
        bindSquishyToggleRow(
            spotifyCloudRow,
            "sys_spotify_cloud_oauth",
            { prefs.spotifyCloudOAuthEnabled },
            toggleSpotifyCloud
        )
        list.addView(spotifyCloudRow.root)

        focusSettingsRowByTag(list, focusKey)
    }

    private fun rebuildTvHealthList(focusKey: String? = "health_back") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Santé TV",
            title = "Tableau de bord « Santé TV »",
            subtitle = "Mesures en direct · sonde arrêtée dès fermeture de cet écran"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)

        addSettingsBackRow(list, "health_back", "Paramètres") {
            navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_tv_health", forward = false)
        }

        val ramRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        ramRow.rowLabel.text = "Mémoire RAM"
        ramRow.rowSub.visibility = View.VISIBLE
        ramRow.rowValue.visibility = View.VISIBLE
        bindRowFocus(ramRow, "health_ram", isAction = false)
        list.addView(ramRow.root)
        healthRamRowRef = ramRow

        val fpsRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        fpsRow.rowLabel.text = "Fluidité de l’interface"
        fpsRow.rowSub.visibility = View.VISIBLE
        fpsRow.rowValue.visibility = View.VISIBLE
        bindRowFocus(fpsRow, "health_fps", isAction = false)
        list.addView(fpsRow.root)
        healthFpsRowRef = fpsRow

        val gpuRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        gpuRow.rowLabel.text = "Score GPU & Animation"
        gpuRow.rowSub.visibility = View.VISIBLE
        gpuRow.rowValue.visibility = View.VISIBLE
        bindRowFocus(gpuRow, "health_gpu", isAction = false)
        list.addView(gpuRow.root)
        healthGpuRowRef = gpuRow

        val oledRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        oledRow.rowLabel.text = "Protections OLED"
        oledRow.rowSub.visibility = View.VISIBLE
        oledRow.rowValue.visibility = View.VISIBLE
        bindRowFocus(oledRow, "health_oled", isAction = false)
        list.addView(oledRow.root)
        healthOledRowRef = oledRow

        val testAnimRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        testAnimRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        testAnimRow.rowLabel.text = "Tester l’animation de bienvenue"
        testAnimRow.rowSub.visibility = View.VISIBLE
        testAnimRow.rowSub.text = "Rejoue l’intro selon le mode configuré"
        testAnimRow.rowValue.visibility = View.VISIBLE
        testAnimRow.rowValue.text = "Lire ▶"
        testAnimRow.root.setOnClickListener {
            stopHealthMonitoring()
            setScreen(Screen.HOME)
            b.root.post { maybePlayWelcomeAnimation(triggerSource = "replay") }
        }
        bindRowFocus(testAnimRow, "health_test_anim", isAction = true)
        list.addView(testAnimRow.root)

        val recalcGpuRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        recalcGpuRow.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        recalcGpuRow.rowLabel.text = "Recalculer le score GPU"
        recalcGpuRow.rowSub.visibility = View.VISIBLE
        recalcGpuRow.rowSub.text = "Relance la sonde EGL/GPU et met à jour le cache"
        recalcGpuRow.rowValue.visibility = View.VISIBLE
        recalcGpuRow.rowValue.text = "Recalculer ↻"
        recalcGpuRow.root.setOnClickListener {
            recalcGpuRow.rowValue.text = "Mesure…"
            DevicePerfProbe.recalibrateNow(applicationContext, prefs, executor) { result ->
                mainHandler.post {
                    recalcGpuRow.rowValue.text = "Recalculer ↻"
                    updateTvHealthRowsInPlace()
                    applySeasonalOverlay()
                    showToast("Score GPU : ${result.score}/${result.maxScore} (${result.glRenderer})")
                }
            }
        }
        bindRowFocus(recalcGpuRow, "health_recalc_gpu", isAction = true)
        list.addView(recalcGpuRow.root)

        updateTvHealthRowsInPlace()
        startHealthMonitoring()
        focusSettingsRowByTag(list, focusKey)
    }

    private fun rebuildHomeAppsPickerList(focusKey: String? = "home_apps_back") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Accueil  ›  Applis",
            title = "Applications favorites",
            subtitle = "OK pour épingler · ◀ ▶ pour réordonner"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        addSettingsBackRow(list, "home_apps_back", "Écran d’accueil") {
            navigateSettingsSubmenu(SettingsSubmenu.HOME, "home_apps_menu", forward = false)
        }

        if (installedApps.isEmpty()) {
            val loadingRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            loadingRow.rowLabel.text = "Chargement des applications…"
            bindRowFocus(loadingRow, "home_apps_loading", isAction = false)
            list.addView(loadingRow.root)
            focusSettingsRowByTag(list, focusKey)
            return
        }

        val currentOrdered = currentDisplayedHomeApps().map { it.packageName }
        val currentSet = currentOrdered.toSet()
        val byPkg = installedApps.associateBy { it.packageName }
        val pinnedApps = currentOrdered.mapNotNull { byPkg[it] }
        val otherApps = installedApps.filter { it.packageName !in currentSet }

        addSettingsHeader(list, "Affichées sur l’accueil (${pinnedApps.size})")
        if (pinnedApps.isEmpty()) {
            val emptyRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            emptyRow.rowLabel.text = "Aucune appli épinglée"
            emptyRow.rowSub.visibility = View.VISIBLE
            emptyRow.rowSub.text = "Appuie sur OK sur une appli ci-dessous pour l’ajouter"
            bindRowFocus(emptyRow, "home_apps_empty", isAction = false)
            list.addView(emptyRow.root)
        } else {
            pinnedApps.forEachIndexed { idx, app ->
                val rowKey = "fav_app_${app.packageName}"
                val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                bindAppPreviewIcon(row, app, density)
                row.rowLabel.text = app.matchedSpec?.label ?: app.label
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = "#${idx + 1} · OK : masquer · ◀ ▶ : déplacer"
                row.rowArrowLeft.visibility = if (idx > 0) View.VISIBLE else View.GONE
                row.rowArrowRight.visibility = if (idx < pinnedApps.lastIndex) View.VISIBLE else View.GONE
                row.rowCheck.visibility = View.VISIBLE

                row.root.setOnClickListener {
                    val updated = PinnedAppsMath.toggle(currentOrdered, app.packageName)
                    prefs.pinnedAppPackages = updated
                    renderHomeApps()
                    rebuildHomeAppsPickerList(rowKey)
                }
                row.root.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && idx > 0) {
                            prefs.pinnedAppPackages = PinnedAppsMath.move(currentOrdered, app.packageName, -1)
                            renderHomeApps()
                            rebuildHomeAppsPickerList(rowKey)
                            return@setOnKeyListener true
                        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && idx < pinnedApps.lastIndex) {
                            prefs.pinnedAppPackages = PinnedAppsMath.move(currentOrdered, app.packageName, 1)
                            renderHomeApps()
                            rebuildHomeAppsPickerList(rowKey)
                            return@setOnKeyListener true
                        }
                    }
                    false
                }
                bindRowFocus(row, rowKey, isAction = false)
                list.addView(row.root)
            }
        }

        if (otherApps.isNotEmpty()) {
            addSettingsHeader(list, "Autres applis installées (${otherApps.size})")
            for (app in otherApps) {
                val rowKey = "fav_app_${app.packageName}"
                val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                bindAppPreviewIcon(row, app, density)
                row.rowLabel.text = app.matchedSpec?.label ?: app.label
                row.rowSub.visibility = View.VISIBLE
                row.rowSub.text = "OK : ajouter sur l’accueil"
                row.root.setOnClickListener {
                    val updated = PinnedAppsMath.toggle(currentOrdered, app.packageName)
                    prefs.pinnedAppPackages = updated
                    renderHomeApps()
                    rebuildHomeAppsPickerList(rowKey)
                }
                bindRowFocus(row, rowKey, isAction = false)
                list.addView(row.root)
            }
        }

        val resetRow = ItemSettingsRowBinding.inflate(inflater, list, false)
        resetRow.rowLabel.text = "Réinitialiser la sélection par défaut"
        resetRow.rowSub.visibility = View.VISIBLE
        resetRow.rowSub.text = "Restaure les applications recommandées"
        resetRow.root.setOnClickListener {
            prefs.resetPinnedApps()
            renderHomeApps()
            showToast("Sélection par défaut restaurée")
            rebuildHomeAppsPickerList("home_apps_back")
        }
        bindRowFocus(resetRow, "home_apps_reset", isAction = false)
        list.addView(resetRow.root)

        focusSettingsRowByTag(list, focusKey)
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

    private fun refreshMediaVolumeRow(row: ItemSettingsRowBinding) {
        val am = systemAudioManager
        val maxVol = am?.let { runCatching { it.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0) } ?: 0
        val curVol = am?.let { runCatching { it.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0) } ?: 0
        val isMuted = am?.let { runCatching { it.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false) } ?: false
        row.rowValue.text = SystemVolumeMath.formatVolumeLabel(curVol, maxVol, isMuted)
        val (canLeft, canRight) = SystemVolumeMath.arrowBounds(curVol, maxVol, isMuted)
        updateBoundedArrows(row, canLeft, canRight)
    }

    private fun refreshMediaVolumeRowIfVisible() {
        val row = mediaVolumeRowRef ?: return
        if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.APPEARANCE && row.root.isAttachedToWindow) {
            refreshMediaVolumeRow(row)
        }
    }

    private fun updateBoundedArrows(row: ItemSettingsRowBinding, canLeft: Boolean, canRight: Boolean) {
        row.rowArrowLeft.alpha = if (canLeft) 1f else 0.25f
        row.rowArrowRight.alpha = if (canRight) 1f else 0.25f
    }

    private fun updateSquishyToggleInPlace(
        row: ItemSettingsRowBinding,
        checked: Boolean,
        animate: Boolean = true
    ) {
        UiMotion.bindSquishyToggle(
            track = row.rowSwitchTrack,
            thumb = row.rowSwitchThumb,
            checked = checked,
            focused = row.root.isFocused,
            animate = animate,
            density = resources.displayMetrics.density
        )
    }

    private fun bindSquishyToggleRow(
        row: ItemSettingsRowBinding,
        key: String,
        checkedProvider: () -> Boolean,
        onToggle: () -> Unit
    ) {
        val density = resources.displayMetrics.density
        row.rowSwitchTrack.visibility = View.VISIBLE
        UiMotion.bindSquishyToggle(
            track = row.rowSwitchTrack,
            thumb = row.rowSwitchThumb,
            checked = checkedProvider(),
            focused = false,
            animate = false,
            density = density
        )
        row.root.setOnClickListener { onToggle() }
        bindRowFocus(row, key, isAction = false, toggleStateProvider = checkedProvider)
    }

    private fun bindRowFocus(
        row: ItemSettingsRowBinding,
        key: String,
        isAction: Boolean,
        toggleStateProvider: (() -> Boolean)? = null
    ) {
        val hasValue = row.rowValue.visibility == View.VISIBLE ||
            row.rowArrowLeft.visibility == View.VISIBLE ||
            row.rowArrowRight.visibility == View.VISIBLE
        row.rowValuePill.visibility = if (hasValue) View.VISIBLE else View.GONE
        row.rowValuePill.setBackgroundResource(R.drawable.bg_value_pill_unfocused)

        row.root.tag = key
        row.root.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                currentSettingsFocusKey = key
                scrollSettingsToRow(row.root)
            }
            row.root.scaleX = 1f
            row.root.scaleY = 1f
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
            if (toggleStateProvider != null) {
                UiMotion.bindSquishyToggle(
                    track = row.rowSwitchTrack,
                    thumb = row.rowSwitchThumb,
                    checked = toggleStateProvider(),
                    focused = hasFocus,
                    animate = false,
                    density = resources.displayMetrics.density
                )
            }
            if (isAction) {
                row.rowPreview.setBackgroundColor(if (hasFocus) 0xFF1E1B4B.toInt() else 0x40818CF8)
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
        settingsSubmenu = SettingsSubmenu.AUDIO_PICKER
        settingsFocusIndicator.reset()
        audioScanInProgress = true
        scannedAudioCandidates = emptyList()
        rebuildAudioPickerList("audio_pick_back")

        executor.execute {
            val found = AmbientMusicController.scanTvStorageAudio(applicationContext)
            mainHandler.post {
                audioScanInProgress = false
                scannedAudioCandidates = found
                if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.AUDIO_PICKER) {
                    val focus = if (found.isNotEmpty()) "audio_cand_0" else "audio_track_0"
                    rebuildAudioPickerList(focus)
                }
            }
        }
    }

    private fun rebuildHdmiOverridesList(focusKey: String? = "hdmi_override_back") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Accueil  ›  HDMI",
            title = "Appareils HDMI",
            subtitle = "Associer un type d’appareil à chaque port"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density
        val previewStrokePx = (1f * density).toInt().coerceAtLeast(1)

        addSettingsBackRow(list, "hdmi_override_back", "Écran d’accueil") {
            navigateSettingsSubmenu(SettingsSubmenu.HOME, "hdmi_overrides_menu", forward = false)
        }

        addSettingsHeader(list, "Type d’appareil par port HDMI")
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            val rowKey = "hdmi_style_${console.id}"
            val row = ItemSettingsRowBinding.inflate(inflater, list, false)
            val cp = (3 * density).toInt()
            row.rowPreview.visibility = View.VISIBLE
            row.rowPreview.scaleType = ImageView.ScaleType.FIT_CENTER
            row.rowPreview.setPadding(cp, cp, cp, cp)
            row.rowSub.visibility = View.VISIBLE
            row.rowArrowLeft.visibility = View.VISIBLE
            row.rowValue.visibility = View.VISIBLE
            row.rowArrowRight.visibility = View.VISIBLE

            val refreshHdmiOverrideRow = {
                val port = prefs.getHdmiPort(console.id, console.defaultHdmi)
                val manualKey = prefs.getHdmiStyleOverride(console.id)
                val state = if (port > 0) hdmiStates[port] else null
                val (resolvedStyle, resolvedName) = HdmiCecStyleResolver.resolveWithOverride(state?.cecDeviceName, manualKey)
                row.rowPreview.background = (resolvedStyle?.bg ?: console.bg).toDrawable(4f * density, previewStrokePx)
                row.rowPreview.setImageResource(resolvedStyle?.iconRes ?: console.iconRes)
                row.rowLabel.text = if (port > 0) "HDMI $port" else "${console.label} (masquée)"
                row.rowSub.text = resolvedName?.let { "Affiché : $it" } ?: "Détection automatique CEC"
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
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        cycleStyle(-1)
                        return@setOnKeyListener true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        cycleStyle(1)
                        return@setOnKeyListener true
                    }
                }
                false
            }
            bindRowFocus(row, rowKey, isAction = false)
            list.addView(row.root)
        }

        focusSettingsRowByTag(list, focusKey)
    }

    private fun rebuildAudioPickerList(focusKey: String? = "audio_pick_back") {
        setSettingsHeader(
            breadcrumb = "Paramètres  ›  Apparence  ›  Musique",
            title = "Playlist audio",
            subtitle = "Pistes saisonnières & import depuis le stockage TV"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)

        addSettingsBackRow(list, "audio_pick_back", "Apparence & Effets") {
            navigateSettingsSubmenu(SettingsSubmenu.APPEARANCE, "ambient_music_custom", forward = false)
        }

        val activeSeason = ambientMusic.activeSeason()
        val tracks = ambientMusic.availableTracks(activeSeason)
        val activeTrackId = ambientMusic.currentTrack(activeSeason)?.id
        val headerTitle = if (prefs.ambientMusicAutoSeasonal) {
            "Playlist ${SeasonalCatalog.label(activeSeason)} (${tracks.size})"
        } else {
            "Playlist complète (${tracks.size})"
        }
        addSettingsHeader(list, headerTitle)
        tracks.forEachIndexed { idx, track ->
            val rowKey = "audio_track_$idx"
            val row = ItemSettingsRowBinding.inflate(inflater, list, false)
            row.rowLabel.text = track.title
            row.rowSub.visibility = View.VISIBLE
            val origin = if (track.isCustom) "Piste personnalisée" else "Piste intégrée"
            row.rowSub.text = "$origin · ${AmbientMusicMath.seasonTagLabel(track.seasonTag)}"
            row.rowCheck.visibility = if (track.id == activeTrackId) View.VISIBLE else View.GONE
            row.root.setOnClickListener {
                prefs.ambientMusicEnabled = true
                ambientMusic.selectTrack(track.id)
                showToast("Lecture : ${track.title}")
                rebuildAudioPickerList(rowKey)
            }
            bindRowFocus(row, rowKey, isAction = false)
            list.addView(row.root)
        }

        val missingSlots = ambientMusic.missingSlotsForActiveSeason()
        if (missingSlots.isNotEmpty()) {
            addSettingsHeader(list, "Slots saisonniers à importer")
            missingSlots.forEachIndexed { idx, slot ->
                val slotKey = "audio_slot_$idx"
                val slotRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                slotRow.rowLabel.text = slot.title
                slotRow.rowSub.visibility = View.VISIBLE
                slotRow.rowSub.text = "Importer depuis le téléphone (QR) dans ${AmbientMusicMath.seasonTagLabel(slot.seasonTag)}"
                slotRow.rowValue.visibility = View.VISIBLE
                slotRow.rowValue.text = "QR ▶"
                slotRow.root.setOnClickListener {
                    openImportModal(slotRow.root, SettingsSubmenu.AUDIO_PICKER, slotKey)
                }
                bindRowFocus(slotRow, slotKey, isAction = false)
                list.addView(slotRow.root)
            }
        }

        if (prefs.hasCustomAudio(this)) {
            val clearRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            clearRow.rowLabel.text = "Supprimer les pistes importées"
            clearRow.rowSub.visibility = View.VISIBLE
            clearRow.rowSub.text = "Conserve uniquement les pistes saisonnières intégrées"
            clearRow.root.setOnClickListener {
                prefs.clearCustomAudio(this)
                prefs.ambientMusicTrackId = ""
                ambientMusic.refreshFromPrefs(userInitiated = true)
                showToast("Pistes importées supprimées")
                rebuildAudioPickerList("audio_track_0")
            }
            bindRowFocus(clearRow, "audio_clear_custom", isAction = false)
            list.addView(clearRow.root)
        }

        addSettingsHeader(list, "Ajouter depuis le stockage TV")
        when {
            audioScanInProgress -> {
                val loadingRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                loadingRow.rowLabel.text = "Recherche de fichiers audio…"
                loadingRow.rowSub.visibility = View.VISIBLE
                loadingRow.rowSub.text = "Music, Download et dossier du launcher"
                bindRowFocus(loadingRow, "audio_pick_loading", isAction = false)
                list.addView(loadingRow.root)
            }
            scannedAudioCandidates.isEmpty() -> {
                val emptyRow = ItemSettingsRowBinding.inflate(inflater, list, false)
                emptyRow.rowLabel.text = "Aucun fichier audio détecté"
                emptyRow.rowSub.visibility = View.VISIBLE
                emptyRow.rowSub.text =
                    "Copie tes .mp3 / .ogg dans /sdcard/Music ou Android/data/$packageName/files/Music"
                emptyRow.root.setOnClickListener { openTvAudioPickerSubmenu() }
                bindRowFocus(emptyRow, "audio_pick_empty", isAction = false)
                list.addView(emptyRow.root)
            }
            else -> {
                scannedAudioCandidates.forEachIndexed { idx, cand ->
                    val rowKey = "audio_cand_$idx"
                    val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                    row.rowLabel.text = cand.displayName
                    row.rowSub.visibility = View.VISIBLE
                    row.rowSub.text = "${cand.sourceLabel} · OK pour ajouter à la playlist"
                    row.root.setOnClickListener {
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
                    bindRowFocus(row, rowKey, isAction = false)
                    list.addView(row.root)
                }
            }
        }

        focusSettingsRowByTag(list, focusKey)
    }

    private fun focusSettingsRowByTag(list: LinearLayout, focusKey: String?) {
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
                        if (settingsSubmenu == SettingsSubmenu.AUDIO_PICKER) {
                            rebuildAudioPickerList("audio_pick_back")
                        } else {
                            rebuildSettingsList("ambient_music_track")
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
            breadcrumb = "Paramètres  ›  Accueil  ›  Météo",
            title = "Ville météo",
            subtitle = "Recherche Open-Meteo & accès rapide"
        )
        val list = b.settingsView.settingsList
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val density = resources.displayMetrics.density

        addSettingsBackRow(list, "weather_search_back", "Écran d’accueil") {
            navigateSettingsSubmenu(SettingsSubmenu.HOME, "weather_city", forward = false)
        }

        val curPreset = WeatherCities.resolveFromPrefs(prefs)
        addSettingsHeader(list, "Recherche libre (Open-Meteo)")

        val input = EditText(this).apply {
            tag = "weather_search_input"
            setText(weatherSearchQuery)
            setSelection(weatherSearchQuery.length)
            hint = "Ex: New York, Paris, Tokyo…"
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
                bottomMargin = (6 * density).toInt()
            }
            val updateInputBg = { focused: Boolean ->
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(if (focused) 0xFF1A1D26.toInt() else 0xFF13151C.toInt())
                    setStroke(
                        (if (focused) 2f else 1f).let { (it * density).toInt().coerceAtLeast(1) },
                        if (focused) 0xFFF4F5F7.toInt() else 0x33FFFFFF
                    )
                }
            }
            updateInputBg(false)
            setOnFocusChangeListener { v, hasFocus ->
                updateInputBg(hasFocus)
                if (hasFocus) {
                    currentSettingsFocusKey = "weather_search_input"
                    b.settingsView.settingsList.post {
                        if (v.isFocused) settingsFocusIndicator.moveTo(v)
                    }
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

        val searchBtn = ItemSettingsRowBinding.inflate(inflater, list, false)
        searchBtn.root.setBackgroundResource(R.drawable.bg_settings_action_selector)
        searchBtn.rowLabel.text = if (weatherSearchInProgress) "Recherche en cours…" else "Rechercher cette ville"
        searchBtn.rowSub.visibility = View.VISIBLE
        searchBtn.rowSub.text = "Actuelle : ${curPreset.label}"
        searchBtn.rowValue.visibility = View.VISIBLE
        searchBtn.rowValue.text = "OK ▶"
        searchBtn.root.setOnClickListener {
            runWeatherCitySearch(input.text.toString())
        }
        bindRowFocus(searchBtn, "weather_search_btn", isAction = true)
        list.addView(searchBtn.root)

        if (weatherSearchInProgress) {
            addSettingsHeader(list, "Résultats")
            val loadingRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            loadingRow.rowLabel.text = "Interrogation d’Open-Meteo…"
            bindRowFocus(loadingRow, "weather_loading", isAction = false)
            list.addView(loadingRow.root)
        } else if (weatherSearchResults.isNotEmpty()) {
            addSettingsHeader(list, "Résultats (${weatherSearchResults.size})")
            weatherSearchResults.forEachIndexed { idx, city ->
                val rowKey = "weather_res_$idx"
                val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                row.rowLabel.text = city.name
                row.rowSub.visibility = View.VISIBLE
                val sub = city.subtitle()
                val coords = String.format(Locale.US, "%.2f, %.2f", city.latitude, city.longitude)
                row.rowSub.text = if (sub.isNotEmpty()) "$sub · $coords" else coords
                row.rowValue.visibility = View.VISIBLE
                row.rowValue.text = "Choisir"
                row.root.setOnClickListener {
                    hideSoftKeyboard()
                    prefs.setCustomWeatherCity(city.name, city.latitude, city.longitude)
                    weatherController.clearFailureBackoff()
                    lastWeatherReading = weatherController.getCachedReading()
                    renderWeather(lastWeatherReading)
                    applySeasonalOverlay()
                    refreshWeatherAsync(force = true)
                    showToast("Météo : ${city.name}")
                    navigateSettingsSubmenu(SettingsSubmenu.HOME, "weather_city", forward = false)
                }
                bindRowFocus(row, rowKey, isAction = false)
                list.addView(row.root)
            }
        } else if (weatherSearchQuery.isNotBlank()) {
            addSettingsHeader(list, "Résultats")
            val emptyRow = ItemSettingsRowBinding.inflate(inflater, list, false)
            emptyRow.rowLabel.text = if (weatherSearchError) "Erreur réseau Open-Meteo" else "Aucune ville trouvée"
            emptyRow.rowSub.visibility = View.VISIBLE
            emptyRow.rowSub.text = "Vérifie l’orthographe ou réessaie"
            bindRowFocus(emptyRow, "weather_empty", isAction = false)
            list.addView(emptyRow.root)
        } else {
            addSettingsHeader(list, "Accès rapide")
            val quickCities = listOf(
                WeatherCities.CityPreset(WeatherCities.KEY_DEFAULT, LauncherConfig.WEATHER_CITY ?: "Pont-à-Mousson", LauncherConfig.WEATHER_LAT ?: 48.9044, LauncherConfig.WEATHER_LON ?: 6.0542),
                WeatherCities.CityPreset("paris", "Paris", 48.8566, 2.3522),
                WeatherCities.CityPreset("new_york", "New York", 40.7128, -74.0060),
                WeatherCities.CityPreset("tokyo", "Tokyo", 35.6762, 139.6503),
                WeatherCities.CityPreset(WeatherCities.KEY_OFF, "Désactiver la météo", null, null)
            )
            quickCities.forEach { preset ->
                val rowKey = "weather_quick_${preset.key}"
                val row = ItemSettingsRowBinding.inflate(inflater, list, false)
                row.rowLabel.text = preset.label
                val isSelected = if (preset.key == WeatherCities.KEY_OFF) {
                    prefs.weatherCityKey == WeatherCities.KEY_OFF
                } else {
                    curPreset.label.equals(preset.label, ignoreCase = true)
                }
                row.rowCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
                row.root.setOnClickListener {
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
                    navigateSettingsSubmenu(SettingsSubmenu.HOME, "weather_city", forward = false)
                }
                bindRowFocus(row, rowKey, isAction = false)
                list.addView(row.root)
            }
        }

        focusSettingsRowByTag(list, focusKey)
    }

    private fun runWeatherCitySearch(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.length < 2) {
            showToast("Tape au moins 2 lettres pour rechercher une ville")
            return
        }
        hideSoftKeyboard()
        weatherSearchQuery = q
        weatherSearchInProgress = true
        weatherSearchError = false
        weatherSearchResults = emptyList()
        rebuildWeatherSearchList("weather_search_btn")

        weatherExecutor.execute {
            val result = runCatching { WeatherGeocoder.searchCities(q, count = 8) }
            mainHandler.post {
                if (currentScreen != Screen.SETTINGS || settingsSubmenu != SettingsSubmenu.WEATHER_SEARCH) return@post
                weatherSearchInProgress = false
                result.onSuccess { matches ->
                    weatherSearchError = false
                    weatherSearchResults = matches
                    val nextFocus = if (matches.isNotEmpty()) "weather_res_0" else "weather_search_input"
                    rebuildWeatherSearchList(nextFocus)
                }.onFailure {
                    weatherSearchError = true
                    weatherSearchResults = emptyList()
                    rebuildWeatherSearchList("weather_search_input")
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
        if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
            rebuildSettingsSystemList("ota_check")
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
                if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                    rebuildSettingsSystemList("ota_check")
                }
            }
        }
    }

    private fun downloadAndInstallOta(release: OtaReleaseInfo) {
        otaDownloading = true
        otaDownloadPercent = 0
        otaStatusText = "Téléchargement de v${release.versionName}…"
        if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
            rebuildSettingsSystemList("ota_check")
        }
        executor.execute {
            val res = OtaUpdater.downloadApk(applicationContext, release.apkUrl) { pct ->
                mainHandler.post {
                    otaDownloadPercent = pct
                    if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                        rebuildSettingsSystemList("ota_check")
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
                if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                    rebuildSettingsSystemList("ota_check")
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
                    if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                        rebuildSettingsSystemList("config_export")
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
                    if (currentScreen == Screen.SETTINGS && settingsSubmenu == SettingsSubmenu.SYSTEM) {
                        rebuildSettingsSystemList("config_import")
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
        returnSubmenu: SettingsSubmenu = SettingsSubmenu.APPEARANCE,
        returnFocusKey: String = "import",
        returnScreen: Screen = Screen.SETTINGS,
        initialTab: String? = null
    ) {
        importReturnScreen = returnScreen
        importReturnSubmenu = returnSubmenu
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

    override fun onUploadReceived(tempFile: File, batchIndex: Int, batchTotal: Int) {
        if (currentScreen != Screen.IMPORT) {
            tempFile.delete()
            return
        }
        importBusy = true
        val isLastInBatch = batchIndex >= batchTotal
        b.importView.importProgress.progress = ((batchIndex * 100) / batchTotal).coerceIn(0, 100)
        b.importView.importSpinner.visibility = View.VISIBLE
        b.importView.importStatus.setTextColor(0xFFF4F5F7.toInt())
        b.importView.importStatus.text = if (batchTotal > 1) {
            "Photo $batchIndex / $batchTotal — Adaptation 4K…"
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
            val result = runCatching { Upscaler4K.processTo4K(tempFile, destFile) }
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
            audioSource = prefs.audioSource
        )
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
                setScreen(Screen.SETTINGS)
                settingsSubmenu = importReturnSubmenu
                rebuildSettingsList(importReturnFocusKey)
            }
        }
    }

    // ---------- Navigation, états & raccourcis ----------

    private fun setScreen(screen: Screen) {
        val previousScreen = currentScreen
        if (screen != Screen.SETTINGS) {
            cancelSettingsScrollMotion()
            stopHealthMonitoring()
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
                when (settingsSubmenu) {
                    SettingsSubmenu.HOME_APPS -> {
                        navigateSettingsSubmenu(SettingsSubmenu.HOME, "home_apps_menu", forward = false)
                    }
                    SettingsSubmenu.HDMI_OVERRIDES -> {
                        navigateSettingsSubmenu(SettingsSubmenu.HOME, "hdmi_overrides_menu", forward = false)
                    }
                    SettingsSubmenu.WEATHER_SEARCH -> {
                        navigateSettingsSubmenu(SettingsSubmenu.HOME, "weather_city", forward = false)
                    }
                    SettingsSubmenu.TV_HEALTH -> {
                        stopHealthMonitoring()
                        navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_tv_health", forward = false)
                    }
                    SettingsSubmenu.AUDIO_PICKER -> {
                        navigateSettingsSubmenu(SettingsSubmenu.APPEARANCE, "ambient_music_custom", forward = false)
                    }
                    SettingsSubmenu.HOME -> {
                        navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_home", forward = false)
                    }
                    SettingsSubmenu.APPEARANCE -> {
                        navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_appearance", forward = false)
                    }
                    SettingsSubmenu.SYSTEM -> {
                        navigateSettingsSubmenu(SettingsSubmenu.MAIN, "cat_system", forward = false)
                    }
                    SettingsSubmenu.MAIN -> setScreen(Screen.HOME)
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
            if (currentScreen == Screen.SETTINGS &&
                (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                    event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                    event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE)
            ) {
                mainHandler.post { refreshMediaVolumeRowIfVisible() }
            }
            if (currentScreen == Screen.SETTINGS && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (currentFocus is EditText) {
                    return super.dispatchKeyEvent(event)
                }
                val tag = currentFocus?.tag as? String
                if (!SettingsKeyMath.consumesDpadLeft(tag)) {
                    handleBack()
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

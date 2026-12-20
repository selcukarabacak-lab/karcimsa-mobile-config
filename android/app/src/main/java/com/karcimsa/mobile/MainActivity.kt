package com.karcimsa.mobile

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.karcimsa.mobile.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("karcimsa_mobile", MODE_PRIVATE) }
    private val configUrl = "https://raw.githubusercontent.com/selcukarabacak-lab/karcimsa-mobile-config/main/cloudflare_url.json"
    private var currentPanelUrl: String? = null
    private var initialPageLoaded = false
    private var reconnectJob: Job? = null
    private var mainFrameFailed = false
    private var truckAnimator: AnimatorSet? = null
    private var pageAllowsSwipeRefresh = true

    private var pendingFocusPlate: String? = null
    private var pendingFocusEventType: String? = null
    private var pendingFocusStartTime: String? = null

    companion object {
        const val VEHICLE_CHANNEL_ID = "karcimsa_vehicle_alerts"
        const val OLD_FCM_TOPIC = "karcimsa_ops"
        const val FCM_TOPIC_SALES = "karcimsa_sales"
        const val FCM_TOPIC_CEM1 = "karcimsa_cem1"
        const val PREF_NOTIFY_SALES = "notify_sales"
        const val PREF_NOTIFY_CEM1 = "notify_cem1"
        const val PREF_KEEP_SCREEN_ON = "keep_screen_on"
        const val PREF_FORCE_REFRESH = "force_refresh"
        const val PREF_CLEAR_CACHE = "clear_cache"
        const val EXTRA_EVENT_TYPE = "event_type"
        const val EXTRA_PLATE = "plate"
        const val EXTRA_START_TIME = "start_time"
        private const val NOTIFICATION_PERMISSION_REQUEST = 1101
        private const val RECONNECT_CHECK_MS = 6000L
        private const val STATE_CURRENT_PANEL_URL = "state_current_panel_url"
        private const val STATE_INITIAL_PAGE_LOADED = "state_initial_page_loaded"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSafeArea()
        updateInteractionForOrientation(resources.configuration)

        captureNotificationIntent(intent)
        createVehicleNotificationChannel()
        requestNotificationPermissionIfNeeded()
        syncNotificationTopics()
        setupWebView()

        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val restoredWebView = savedInstanceState != null &&
            binding.webView.restoreState(savedInstanceState) != null

        if (!restoredWebView) {
            binding.webView.clearCache(true)
            binding.webView.clearHistory()
            binding.swipeRefresh.visibility = View.INVISIBLE
            binding.webView.visibility = View.INVISIBLE
        }

        binding.swipeRefresh.setOnRefreshListener {
            binding.swipeRefresh.isRefreshing = false
            reconnectJob?.cancel()
            resolveHealthyPanel(showLoading = true)
        }
        binding.retryButton.setOnClickListener {
            reconnectJob?.cancel()
            resolveHealthyPanel(showLoading = true)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val web = binding.webView
                val page = web.url
                web.evaluateJavascript(
                    "(function(){var d=document.getElementById('kcQuickMenu');" +
                        "if(d && d.open && d.close){d.close();return true}return false})()"
                ) { dismissed ->
                    if (dismissed != "true" && !isFinishing && !isDestroyed && web.url == page) {
                        if (web.canGoBack()) web.goBack() else finish()
                    }
                }
            }
        })

        applyKeepScreenOnPreference()

        if (restoredWebView) {
            currentPanelUrl = savedInstanceState?.getString(STATE_CURRENT_PANEL_URL)
            initialPageLoaded = savedInstanceState?.getBoolean(STATE_INITIAL_PAGE_LOADED, true) ?: true
            stopTruckAnimation()
            binding.statusPanel.visibility = View.GONE
            binding.swipeRefresh.visibility = View.VISIBLE
            binding.webView.visibility = View.VISIBLE
            binding.root.post { notifyWebPageResized() }
        } else {
            showLoading()
            resolveHealthyPanel(showLoading = false)
        }
    }

    private val headerScript by lazy {
        assets.open("kc_mobile_header.js").bufferedReader().use { it.readText() }
    }
    private var headerJob: Job? = null
    private var headerEpoch = 0
    private var headerPopup: android.widget.PopupMenu? = null
    private var headerState = ""
    private var headerUser = ""
    private var headerAdmin = false

    private fun headerDp(value: Int) =
        (resources.displayMetrics.density * value + 0.5f).toInt()

    private var connectionPulse: ValueAnimator? = null
    private var connectionStatus = ""

    private fun iconSurface(
        icon: Int, description: String, tint: Int, fill: Int, stroke: Int,
        buttonWidth: Int = 48, iconSize: Int = 24
    ): android.widget.FrameLayout {
        val surface = android.widget.FrameLayout(this).apply {
            contentDescription = description
            tooltipText = description
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            val plate = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = headerDp(12).toFloat()
                setColor(fill)
                setStroke(headerDp(1), stroke)
            }
            val inset = android.graphics.drawable.InsetDrawable(plate,
                headerDp(3), headerDp(4), headerDp(3), headerDp(4))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x227bbad7), inset, null)
        }
        val image = android.widget.ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(tint)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        surface.addView(image,android.widget.FrameLayout.LayoutParams(
            headerDp(iconSize), headerDp(iconSize), android.view.Gravity.CENTER))
        binding.appHeader.addView(surface,android.widget.LinearLayout.LayoutParams(
            headerDp(buttonWidth),headerDp(48)))
        return surface
    }

    private val connectionButton by lazy {
        iconSurface(R.drawable.kc_header_live,"Bağlantı durumu",0xff67e0b2.toInt(),
            0xff10251f.toInt(),0xff26483c.toInt(),48,26).apply {
            setOnClickListener {
                android.widget.Toast.makeText(this@MainActivity,
                    contentDescription,android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    private val alertsButton by lazy {
        iconSurface(R.drawable.kc_header_alert,"Uyarı Merkezi",0xffc7d9e8.toInt(),
            0xff142532.toInt(),0xff293e4f.toInt()).apply {
            setOnClickListener { portalClick("#alertCenterButton") }
        }
    }
    private val alertBadge by lazy {
        android.widget.TextView(this).apply {
            gravity = android.view.Gravity.CENTER
            setTextColor(0xffffffff.toInt())
            textSize = 10f
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            includeFontPadding = false
            minWidth = headerDp(17)
            setPadding(headerDp(4),0,headerDp(4),0)
            maxLines = 1
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = headerDp(9).toFloat()
                setColor(0xffda4856.toInt())
                setStroke(headerDp(1),0xff101d29.toInt())
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
            alertsButton.addView(this,android.widget.FrameLayout.LayoutParams(
                -2,headerDp(19),android.view.Gravity.TOP or android.view.Gravity.END).apply {
                    topMargin = headerDp(1)
                    marginEnd = headerDp(1)
                })
        }
    }
    private val profileLabel by lazy {
        iconSurface(R.drawable.kc_header_profile,"Hesabım",0xffc5ecff.toInt(),
            0xff173040.toInt(),0xff365469.toInt(),54,27).apply {
            setOnClickListener { showAccountMenu() }
        }
    }

    private fun stopConnectionPulse() {
        connectionPulse?.cancel()
        connectionPulse = null
        if (connectionButton.visibility == View.VISIBLE) {
            connectionButton.getChildAt(0).alpha = 1f
        }
    }

    private fun updateConnectionIcon(status: String) {
        val icon = connectionButton.getChildAt(0) as android.widget.ImageView
        val live = status == "CANLI BAĞLI"
        if (connectionStatus != status) {
            stopConnectionPulse()
            connectionStatus = status
        }
        val color = when (status) {
            "CANLI BAĞLI" -> 0xff67e0b2.toInt()
            "BAĞLANTI YOK" -> 0xfff47d83.toInt()
            "VERİ GECİKİYOR" -> 0xfff4c16e.toInt()
            else -> 0xff97aabb.toInt()
        }
        icon.setColorFilter(color)
        val description = when (status) {
            "CANLI BAĞLI" -> "Canlı bağlı"
            "BAĞLANTI YOK" -> "Bağlantı yok"
            "VERİ GECİKİYOR" -> "Veri gecikiyor"
            else -> "Bağlantı durumu bilinmiyor"
        }
        connectionButton.contentDescription = description
        connectionButton.tooltipText = description
        if (live && connectionPulse == null && ValueAnimator.areAnimatorsEnabled()) {
            connectionPulse = ValueAnimator.ofFloat(1f,0.44f).apply {
                duration = 850L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { icon.alpha = it.animatedValue as Float }
                start()
            }
        } else if (!live) {
            stopConnectionPulse()
        }
    }

    private fun portalClick(selector: String) {
        val target = JSONObject.quote(selector)
        binding.webView.evaluateJavascript("document.querySelector($target)?.click()",null)
    }

    private fun showAccountMenu() {
        val popup = android.widget.PopupMenu(this,profileLabel,android.view.Gravity.END)
        headerPopup = popup
        if (headerUser.isNotBlank()) popup.menu.add(headerUser).isEnabled = false
        popup.menu.add("Ayarlar").setOnMenuItemClickListener { binding.settingsButton.performClick() }
        fun action(title: String, selector: String) {
            popup.menu.add(title).setOnMenuItemClickListener { portalClick(selector); true }
        }
        action("Şifre değiştir","#kcProfile a[href='/hesap']")
        if (headerAdmin) action("Yönetim","#kcProfile a.admin[href='/yonetim']")
        action("Çıkış","#kcExit")
        popup.setOnDismissListener { headerPopup = null }
        popup.show()
    }

    private fun renderHeader(value: String) {
        if (headerState == value) return
        val state = runCatching { JSONObject(value) }.getOrNull()
        if (state == null || headerUser != state.optString("name") || headerAdmin != state.optBoolean("admin")) {
            headerPopup?.dismiss()
        }
        headerUser = state?.optString("name").orEmpty()
        headerAdmin = state?.optBoolean("admin") == true
        headerState = value
        binding.settingsButton.visibility = if (state == null) View.VISIBLE else View.GONE
        val visibility = if (state == null) View.GONE else View.VISIBLE
        connectionButton.visibility = visibility
        alertsButton.visibility = visibility
        profileLabel.visibility = visibility
        if (state == null) {
            stopConnectionPulse()
            connectionStatus = ""
            return
        }
        updateConnectionIcon(state.optString("status"))
        val count = state.optInt("count",0).coerceAtLeast(0)
        val bell = alertsButton.getChildAt(0) as android.widget.ImageView
        bell.setColorFilter(if (count > 0) 0xffffd18a.toInt() else 0xffc7d9e8.toInt())
        alertBadge.text = if (count > 99) "99+" else count.toString()
        alertBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
        alertsButton.contentDescription = "Uyarı Merkezi, $count"
        alertsButton.tooltipText = "Uyarılar ($count)"
        profileLabel.contentDescription = if (headerUser.isBlank()) "Hesabım" else "Hesabım, $headerUser"
    }

    private fun watchHeader() {
        headerJob?.cancel()
        headerJob = lifecycleScope.launch {
            while (true) {
                if (binding.webView.isShown && !mainFrameFailed) {
                    val epoch = headerEpoch
                    binding.webView.evaluateJavascript(headerScript) { result ->
                        if (epoch == headerEpoch && !isDestroyed && !isFinishing) {
                            renderHeader(result.orEmpty())
                        }
                    }
                } else {
                    renderHeader("null")
                }
                delay(1000L)
            }
        }
    }

    override fun onPause() {
        headerEpoch++
        headerJob?.cancel()
        headerPopup?.dismiss()
        stopConnectionPulse()
        headerState = ""
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        watchHeader()
        syncNotificationTopics()
        applyKeepScreenOnPreference()
        consumeMaintenanceRequests()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationIntent(intent)

        if (initialPageLoaded) {
            focusNotificationTarget()
        } else {
            resolveHealthyPanel(showLoading = true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateInteractionForOrientation(newConfig)
        ViewCompat.requestApplyInsets(binding.root)
        binding.root.post {
            binding.webView.requestLayout()
            if (initialPageLoaded) notifyWebPageResized()
        }
    }

    private fun setupSafeArea() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val safeInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                safeInsets.left,
                safeInsets.top,
                safeInsets.right,
                safeInsets.bottom
            )
            windowInsets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun updateInteractionForOrientation(config: Configuration) {
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        binding.swipeRefresh.isEnabled = pageAllowsSwipeRefresh && !landscape
        binding.webView.isVerticalScrollBarEnabled = true
    }

    private inner class KarcimsaNativeBridge {
        @JavascriptInterface
        fun setSwipeRefreshEnabled(enabled: Boolean) {
            runOnUiThread {
                pageAllowsSwipeRefresh = enabled
                updateInteractionForOrientation(resources.configuration)
            }
        }
    }

    private fun applyKeepScreenOnPreference() {
        if (prefs.getBoolean(PREF_KEEP_SCREEN_ON, false)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun consumeMaintenanceRequests() {
        val clearCache = prefs.getBoolean(PREF_CLEAR_CACHE, false)
        val forceRefresh = prefs.getBoolean(PREF_FORCE_REFRESH, false)

        if (!clearCache && !forceRefresh) return

        if (clearCache) {
            binding.webView.clearCache(true)
            binding.webView.clearHistory()
        }

        prefs.edit()
            .putBoolean(PREF_CLEAR_CACHE, false)
            .putBoolean(PREF_FORCE_REFRESH, false)
            .apply()

        reconnectJob?.cancel()
        resolveHealthyPanel(showLoading = true)
    }

    private fun captureNotificationIntent(sourceIntent: Intent?) {
        val plate = sourceIntent?.getStringExtra(EXTRA_PLATE)?.trim().orEmpty()
        val eventType = sourceIntent?.getStringExtra(EXTRA_EVENT_TYPE)?.trim().orEmpty()
        val startTime = sourceIntent?.getStringExtra(EXTRA_START_TIME)?.trim().orEmpty()

        if (plate.isNotBlank()) {
            pendingFocusPlate = plate
            pendingFocusEventType = eventType
            pendingFocusStartTime = startTime
        }
    }

    private fun createVehicleNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val soundUri = Uri.parse("android.resource://$packageName/${R.raw.karcimsa_vehicle_alert}")
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channel = NotificationChannel(
            VEHICLE_CHANNEL_ID,
            "KARÇİMSA Araç Bildirimleri",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "CEM I, satış aracı ve fabrika durum bildirimleri"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 90, 55, 120)
            setSound(soundUri, audioAttributes)
        }

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
        }
    }

    private fun syncNotificationTopics() {
        PushRegistration.sync(this)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (
            requestCode == NOTIFICATION_PERMISSION_REQUEST &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            PushRegistration.sync(this)
        }
    }

    private fun startTruckAnimation() {
        if (truckAnimator?.isRunning == true) return

        val road = ObjectAnimator.ofFloat(binding.truckContainer, View.TRANSLATION_X, -42f, 42f).apply {
            duration = 1250
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }

        val bounce = ObjectAnimator.ofFloat(binding.truckContainer, View.TRANSLATION_Y, -3f, 3f).apply {
            duration = 330
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        val glow = ObjectAnimator.ofFloat(binding.truckContainer, View.ALPHA, 0.86f, 1f).apply {
            duration = 650
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        truckAnimator = AnimatorSet().apply {
            playTogether(road, bounce, glow)
            start()
        }
    }

    private fun stopTruckAnimation() {
        truckAnimator?.cancel()
        truckAnimator = null
        binding.truckContainer.translationX = 0f
        binding.truckContainer.translationY = 0f
        binding.truckContainer.alpha = 1f
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        with(binding.webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
        }

        binding.webView.addJavascriptInterface(
            KarcimsaNativeBridge(),
            "KarcimsaNative"
        )

        binding.webView.webChromeClient = WebChromeClient()
        binding.webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                headerEpoch++
                renderHeader("null")
                mainFrameFailed = false
                binding.swipeRefresh.isRefreshing = false
                binding.swipeRefresh.visibility = View.INVISIBLE
                binding.webView.visibility = View.INVISIBLE
                showLoading()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.swipeRefresh.isRefreshing = false
                if (!mainFrameFailed && !url.isNullOrBlank() && url != "about:blank") {
                    initialPageLoaded = true
                    reconnectJob?.cancel()
                    stopTruckAnimation()
                    binding.statusPanel.visibility = View.GONE
                    binding.swipeRefresh.visibility = View.VISIBLE
                    binding.webView.visibility = View.VISIBLE
                    notifyWebPageResized()
                    focusNotificationTarget()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) handleMainFrameFailure()
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 500) {
                    handleMainFrameFailure()
                }
            }
        }
    }

    private fun focusNotificationTarget() {
        val plate = pendingFocusPlate?.trim().orEmpty()
        if (plate.isBlank()) return

        val eventType = pendingFocusEventType.orEmpty()
        val startTime = pendingFocusStartTime.orEmpty()
        val plateJs = JSONObject.quote(plate)
        val eventJs = JSONObject.quote(eventType)
        val startJs = JSONObject.quote(startTime)

        val script = """
            (function(){
              const targetPlate = $plateJs;
              const eventType = $eventJs;
              const startTime = $startJs;
              let tries = 0;
              function norm(v){ return String(v || '').replace(/\s+/g,' ').trim().toUpperCase(); }
              function findTarget(){
                tries++;
                const target = norm(targetPlate);
                const selectors = eventType === 'cem1_entry'
                  ? ['#trucks .truck','.truck','[class*="truck"]','tr','[class*="card"]']
                  : ['[class*="waiting"]','[class*="truck"]','.truck','tr','[class*="card"]'];
                let candidates=[];
                selectors.forEach(function(sel){ try { candidates=candidates.concat(Array.from(document.querySelectorAll(sel))); } catch(e){} });
                if(!candidates.length) candidates=Array.from(document.querySelectorAll('div,li,tr'));
                const seen=new Set();
                candidates=candidates.filter(function(el){
                  if(!el || seen.has(el)) return false;
                  seen.add(el);
                  return norm(el.innerText).includes(target);
                });
                let el=candidates.find(function(x){
                  const txt=norm(x.innerText);
                  return startTime ? txt.includes(norm(startTime)) : true;
                }) || candidates[0];
                if(!el){ if(tries<14) setTimeout(findTarget,500); return; }
                const row=el.closest('.truck,tr,[class*="waiting"],[class*="vehicle"],[class*="card"]') || el;
                row.scrollIntoView({behavior:'smooth',block:'center'});
                const oo=row.style.outline, os=row.style.boxShadow, ot=row.style.transition;
                row.style.transition='outline .2s ease, box-shadow .2s ease';
                row.style.outline='3px solid rgba(255,193,7,.95)';
                row.style.boxShadow='0 0 0 6px rgba(255,193,7,.18),0 8px 28px rgba(0,0,0,.35)';
                setTimeout(function(){ row.style.outline=oo; row.style.boxShadow=os; row.style.transition=ot; },3500);
              }
              setTimeout(findTarget,650);
            })();
        """.trimIndent()

        binding.webView.evaluateJavascript(script, null)
        pendingFocusPlate = null
        pendingFocusEventType = null
        pendingFocusStartTime = null
    }

    private fun handleMainFrameFailure() {
        mainFrameFailed = true
        initialPageLoaded = false
        binding.swipeRefresh.visibility = View.INVISIBLE
        binding.webView.visibility = View.INVISIBLE
        binding.webView.stopLoading()
        binding.webView.loadUrl("about:blank")
        showReconnecting()
        startHealthWatch()
    }

    private fun resolveHealthyPanel(showLoading: Boolean) {
        if (showLoading) showLoading()

        lifecycleScope.launch {
            val remote = fetchRemotePanelUrl()
            val cached = prefs.getString("last_working_url", null)
            val candidates = linkedSetOf<String>()
            if (!remote.isNullOrBlank()) candidates.add(remote)
            if (!cached.isNullOrBlank()) candidates.add(cached)

            val healthy = candidates.firstOrNull { isPanelHealthy(it) }
            if (healthy != null) {
                prefs.edit().putString("last_working_url", healthy).apply()
                currentPanelUrl = healthy
                binding.webView.clearCache(true)
                loadFreshUrl(healthy)
            } else {
                binding.swipeRefresh.visibility = View.INVISIBLE
                binding.webView.visibility = View.INVISIBLE
                binding.webView.stopLoading()
                binding.webView.loadUrl("about:blank")
                showReconnecting()
                startHealthWatch()
            }
        }
    }

    private fun startHealthWatch() {
        if (isFinishing || isDestroyed) return
        if (reconnectJob?.isActive == true) return

        reconnectJob = lifecycleScope.launch {
            while (!isFinishing && !isDestroyed) {
                delay(RECONNECT_CHECK_MS)
                val remote = fetchRemotePanelUrl()
                val cached = prefs.getString("last_working_url", null)
                val candidates = linkedSetOf<String>()
                if (!remote.isNullOrBlank()) candidates.add(remote)
                if (!cached.isNullOrBlank()) candidates.add(cached)

                val healthy = candidates.firstOrNull { isPanelHealthy(it) }
                if (healthy != null) {
                    prefs.edit().putString("last_working_url", healthy).apply()
                    currentPanelUrl = healthy
                    binding.webView.clearCache(true)
                    loadFreshUrl(healthy)
                    return@launch
                }
            }
        }
    }

    private fun loadFreshUrl(target: String) {
        showLoading()
        binding.swipeRefresh.visibility = View.INVISIBLE
        binding.webView.visibility = View.INVISIBLE
        val separator = if (target.contains("?")) "&" else "?"
        val freshTarget = "$target${separator}app_ts=${System.currentTimeMillis()}"
        binding.webView.loadUrl(freshTarget)
    }

    private suspend fun isPanelHealthy(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val healthUrl = baseUrl.trimEnd('/') + "/data/latest.json?health_ts=${System.currentTimeMillis()}"
            val c = URL(healthUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 3500
            c.readTimeout = 3500
            c.instanceFollowRedirects = true
            c.useCaches = false
            c.setRequestProperty("Cache-Control", "no-cache")
            c.setRequestProperty("User-Agent", "KARCIMSA-Mobile/${BuildConfig.VERSION_NAME}")
            val code = c.responseCode
            c.disconnect()
            code in 200..299
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun fetchRemotePanelUrl(): String? = withContext(Dispatchers.IO) {
        try {
            val c = URL("$configUrl?ts=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
            c.connectTimeout = 3500
            c.readTimeout = 3500
            c.useCaches = false
            c.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
            c.setRequestProperty("Pragma", "no-cache")
            c.setRequestProperty("User-Agent", "KARCIMSA-Mobile/${BuildConfig.VERSION_NAME}")
            c.inputStream.bufferedReader().use {
                JSONObject(it.readText()).optString("url").trim().takeIf { u ->
                    u.startsWith("https://") && u.contains(".trycloudflare.com")
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showLoading() {
        binding.swipeRefresh.isRefreshing = false
        binding.swipeRefresh.visibility = View.INVISIBLE
        binding.webView.visibility = View.INVISIBLE
        binding.statusTitle.text = "Sunucuya Bağlanırken Lütfen Bekleyin..."
        binding.statusText.text = "KARÇİMSA sunucusunun güvenli bağlantısı hazırlanıyor."
        binding.waitHint.text = "Bu işlem 1-2 dakika sürebilir."
        binding.progressBar.visibility = View.VISIBLE
        binding.retryButton.visibility = View.GONE
        binding.statusPanel.visibility = View.VISIBLE
        startTruckAnimation()
    }

    private fun showReconnecting() {
        binding.swipeRefresh.isRefreshing = false
        binding.swipeRefresh.visibility = View.INVISIBLE
        binding.webView.visibility = View.INVISIBLE
        binding.statusTitle.text = "Sunucuya Bağlanırken Lütfen Bekleyin..."
        binding.statusText.text = "Cloudflare bağlantısı hazırlanıyor ve güncel sunucu adresi kontrol ediliyor."
        binding.waitHint.text = "Bu işlem 1-2 dakika sürebilir."
        binding.progressBar.visibility = View.VISIBLE
        binding.retryButton.visibility = View.GONE
        binding.statusPanel.visibility = View.VISIBLE
        startTruckAnimation()
    }

    private val quickMenuScript by lazy {
        runCatching { assets.open("kc_quick_menu.js").bufferedReader().use { it.readText() } }
            .getOrDefault("")
    }

    private fun notifyWebPageResized() {
        val script = """
            (function(){
              var styleId = 'karcimsa-native-landscape-fix';
              var style = document.getElementById(styleId);
              if (!style) {
                style = document.createElement('style');
                style.id = styleId;
                document.head.appendChild(style);
              }
              style.textContent = `
                @media (orientation: landscape) and (max-height: 700px) {
                  html {
                    height: auto !important;
                    min-height: 100% !important;
                    max-height: none !important;
                    overflow-y: auto !important;
                  }

                  body:not(.sales-modal-open) {
                    height: auto !important;
                    min-height: 100% !important;
                    max-height: none !important;
                    overflow-y: auto !important;
                    overscroll-behavior-y: auto !important;
                  }

                  body:not(.sales-modal-open) .container {
                    width: 96% !important;
                    height: auto !important;
                    min-height: 100% !important;
                    max-height: none !important;
                    overflow: visible !important;
                    padding-top: 12px !important;
                    padding-bottom: max(36px, env(safe-area-inset-bottom)) !important;
                  }

                  body:not(.sales-modal-open) .silo-sticky-section {
                    position: relative !important;
                    top: auto !important;
                    z-index: auto !important;
                    height: auto !important;
                    max-height: none !important;
                    overflow: visible !important;
                  }

                  body:not(.sales-modal-open) .silos,
                  body:not(.sales-modal-open) .silo-card,
                  body:not(.sales-modal-open) .trucks-section,
                  body:not(.sales-modal-open) .truck-panel {
                    height: auto !important;
                    max-height: none !important;
                    overflow: visible !important;
                  }
                }
              `;
              window.dispatchEvent(new Event('resize'));
              window.dispatchEvent(new Event('orientationchange'));
              if (document.scrollingElement) {
                document.scrollingElement.style.overflowY = 'auto';
              }
              setTimeout(function(){
                window.dispatchEvent(new Event('resize'));
              }, 120);
            })();
        """.trimIndent()

        binding.webView.evaluateJavascript(script, null)
        if (quickMenuScript.isNotEmpty()) binding.webView.evaluateJavascript(quickMenuScript, null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_CURRENT_PANEL_URL, currentPanelUrl)
        outState.putBoolean(STATE_INITIAL_PAGE_LOADED, initialPageLoaded)
        binding.webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        reconnectJob?.cancel()
        stopTruckAnimation()
        super.onDestroy()
    }
}

package cn.openp2p.ui

import android.app.Activity
import android.Manifest
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import cn.openp2p.Logger
import cn.openp2p.DeviceNameResolver
import cn.openp2p.OpenP2PService
import cn.openp2p.R
import cn.openp2p.management.ApiException
import cn.openp2p.management.MANAGEMENT_SESSION_EXPIRED
import cn.openp2p.management.ManagementSession
import cn.openp2p.security.SecureCredentialStore
import cn.openp2p.security.tokenValidationError
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import openp2p.Openp2p

class MainActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var pager: ViewPager
    private val pageHosts = mutableMapOf<Int, FrameLayout>()
    private fun tabIds() = if (managedNavigation) listOf(HOME, DEVICES, NETWORK, LOGS) else listOf(HOME, LOGS)
    private lateinit var navigation: FloatingTabBar
    private lateinit var coreButton: MaterialButton
    private lateinit var miniBar: LinearLayout
    private lateinit var miniBarHost: FrameLayout
    private lateinit var session: ManagementSession
    private lateinit var authSheets: ManagementAuthSheets
    private var accountDetails: BottomSheetDialog? = null
    private lateinit var secureStore: SecureCredentialStore
    private var selected = HOME
    private var homeBusy = false
    private var managedNavigation = false
    private var rebuildingNavigation = false
    private var tokenDraft: String? = null
    private var lastShownTab: Int? = null
    private var navigationInitialized = false
    private var miniBarWidthAnimator: ValueAnimator? = null
    private var lastCoreRunning: Boolean? = null
    private var homeScrollY = 0
    private var appearanceOpen = false
    private var receiverRegistered = false
    private var deviceScreen: DeviceScreen? = null
    private var networkScreen: NetworkScreen? = null
    private var retainedNetwork: NetworkScreen.Snapshot? = null
    private var foregroundCheckJob: Job? = null
    private val logHandler = Handler(Looper.getMainLooper())

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == OpenP2PService.ACTION_STATUS_CHANGED) homeBusy = false
            updateCoreToggle()
            if (selected == HOME) showHome()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearancePreferences.applyMode(this)
        super.onCreate(savedInstanceState)
        Logger.init(getExternalFilesDir("log") ?: filesDir)
        session = ManagementSession.get(this)
        authSheets = ManagementAuthSheets(this, session, ::openAgreement)
        retainedNetwork = lastCustomNonConfigurationInstance as? NetworkScreen.Snapshot
        secureStore = SecureCredentialStore.get(this)
        selected = savedInstanceState?.getInt(STATE_SELECTED, HOME) ?: HOME
        tokenDraft = savedInstanceState?.getString("token_draft")

        root = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.surface_page))
        }
        content = FrameLayout(this)
        pager = ViewPager(this).apply {
            id = ViewCompat.generateViewId()
            offscreenPageLimit = 3
            adapter = object : PagerAdapter() {
                override fun getCount() = tabIds().size
                override fun isViewFromObject(view: View, item: Any) = view === item
                override fun getItemPosition(item: Any) = POSITION_NONE
                override fun instantiateItem(container: android.view.ViewGroup, position: Int): Any {
                    val tabId = tabIds()[position]
                    val host = pageHosts.getOrPut(tabId) { FrameLayout(this@MainActivity) }
                    ensurePagePopulated(tabId, host)
                    (host.parent as? android.view.ViewGroup)?.removeView(host)
                    container.addView(host)
                    return host
                }
                override fun destroyItem(container: android.view.ViewGroup, position: Int, item: Any) {
                    container.removeView(item as View)
                }
            }
            addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
                override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                    if (!rebuildingNavigation) {
                        navigation.setScrollPosition(position + positionOffset)
                    }
                }
                override fun onPageSelected(position: Int) {
                    val tab = tabIds().getOrNull(position) ?: return
                    if (!rebuildingNavigation && (selected != tab || lastShownTab != tab)) {
                        selected = tab
                        navigation.setSelected(tab, animate = true)
                        showSelected()
                    }
                }
            })
        }
        navigation = FloatingTabBar(this).apply {
            setOnTabSelectedListener { tabId ->
                val targetIndex = tabIds().indexOf(tabId).coerceAtLeast(0)
                selected = tabId
                setSelected(tabId, animate = true)
                if (pager.currentItem != targetIndex) {
                    pager.setCurrentItem(targetIndex, true)
                } else {
                    animateIndicatorTo(tabId)
                    if (lastShownTab != tabId) showSelected()
                }
            }
        }
        coreButton = MaterialButton(this).apply {
            minWidth = dp(56)
            minimumWidth = dp(56)
            minHeight = dp(56)
            cornerRadius = dp(28)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = 0
            iconSize = dp(24)
            setPadding(0, 0, 0, 0)
            setOnClickListener { toggleCoreFromMiniBar() }
        }
        miniBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(MaterialCardView(context).apply {
                radius = dp(28).toFloat()
                cardElevation = 0f
                maxCardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = color(R.color.border_default)
                setCardBackgroundColor(color(R.color.surface_card))
                addView(navigation, FrameLayout.LayoutParams(-1, dp(56)))
            }, LinearLayout.LayoutParams(0, dp(56), 1f))
            addView(coreButton, LinearLayout.LayoutParams(dp(56), dp(56)).apply { leftMargin = dp(8) })
        }
        miniBarHost = FrameLayout(this).apply {
            addView(miniBar, FrameLayout.LayoutParams(dp(224), dp(56), Gravity.CENTER))
            setPadding(dp(16), dp(4), dp(16), dp(8))
            clipToPadding = false
        }
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))
        root.addView(miniBarHost, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            root.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, 0)
            miniBarHost.setPadding(dp(16), dp(4), dp(16), dp(8) + insets.systemWindowInsetBottom)
            insets
        }

        managedNavigation = session.authenticated
        rebuildNavigation()
        showSelected()
        updateCoreToggle()
        registerReceiver(statusReceiver, IntentFilter(OpenP2PService.ACTION_STATUS_CHANGED))
        receiverRegistered = true
        lifecycleScope.launch {
            session.status.collect { status ->
                val signedIn = status == ManagementSession.Status.SIGNED_IN
                if (signedIn != managedNavigation) {
                    if (signedIn) {
                        tokenDraft = session.profile.token
                        authSheets.dismiss()
                    } else {
                        accountDetails?.dismiss()
                        deviceScreen = null
                        networkScreen = null
                        retainedNetwork = null
                        pageHosts.remove(DEVICES)
                        pageHosts.remove(NETWORK)
                    }
                    rebuildNavigation(signedIn)
                    showSelected()
                }
                if (status == ManagementSession.Status.EXPIRED) content.toast(MANAGEMENT_SESSION_EXPIRED)
            }
        }
        lifecycleScope.launch {
            try {
                session.initialize()
            } catch (_: ApiException) {
                if (!session.authenticated) content.toast(getString(R.string.management_restore_failed))
            }
        }
        if (savedInstanceState?.getBoolean("appearance_open") == true) root.post { showAppearanceSettings() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED, selected)
        outState.putBoolean("appearance_open", appearanceOpen)
        outState.putString("token_draft", tokenDraft)
        super.onSaveInstanceState(outState)
    }

    override fun onRetainCustomNonConfigurationInstance(): Any? = networkScreen?.snapshot() ?: retainedNetwork

    override fun onResume() {
        super.onResume()
        checkCoreOnForeground()
    }

    private fun checkCoreOnForeground() {
        foregroundCheckJob?.cancel()
        foregroundCheckJob = lifecycleScope.launch {
            val alive = try {
                withContext(Dispatchers.IO) { Openp2p.isModuleRunning() }
            } catch (e: Throwable) {
                Logger.e("MainActivity", "前台核心状态检查失败", e)
                return@launch
            }

            val prefs = getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
            val desired = prefs.getBoolean(OpenP2PService.KEY_DESIRED_RUNNING, false)
            val currentState = prefs.getString(OpenP2PService.KEY_STATE, "").orEmpty()
            val transitionInProgress = currentState.contains("正在启动") ||
                currentState.contains("正在连接") || currentState.contains("正在恢复")
            if (!alive && desired && !transitionInProgress) {
                prefs.edit().putString(OpenP2PService.KEY_STATE, "正在恢复核心").apply()
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, OpenP2PService::class.java)
                        .setAction(OpenP2PService.ACTION_START)
                )
            }
            val state = when {
                alive -> currentState.ifBlank { "正在连接服务器" }
                desired && transitionInProgress -> currentState
                desired -> "正在恢复核心"
                else -> "已停止"
            }
            prefs.edit().putString(OpenP2PService.KEY_STATE, state).apply()
            Logger.i("MainActivity", "前台核心状态检查：$state")
            if (desired || !homeBusy) homeBusy = false
            if (selected == HOME) showHome()
        }
    }

    override fun onDestroy() {
        authSheets.dismiss()
        accountDetails?.dismiss()
        foregroundCheckJob?.cancel()
        miniBarWidthAnimator?.cancel()
        if (receiverRegistered) unregisterReceiver(statusReceiver)
        logHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun rebuildNavigation(managed: Boolean = session.authenticated) {
        rebuildingNavigation = true
        val old = if (managed != managedNavigation) HOME else selected
        managedNavigation = managed
        pager.adapter?.notifyDataSetChanged()
        val targetWidth = dp(minOf(resources.configuration.screenWidthDp - 32, if (managed) 352 else 224))
        if (navigationInitialized) {
            animateMiniBarWidth(targetWidth)
        } else {
            miniBar.layoutParams.width = targetWidth
            miniBar.requestLayout()
            navigationInitialized = true
        }
        val items = mutableListOf(FloatingTabItem(HOME, R.string.nav_home, R.drawable.ic_home))
        if (managed) {
            items += FloatingTabItem(DEVICES, R.string.nav_devices, R.drawable.ic_devices)
            items += FloatingTabItem(NETWORK, R.string.nav_network, R.drawable.ic_hotspot)
        }
        items += FloatingTabItem(LOGS, R.string.nav_logs, R.drawable.ic_logs)
        selected = if (items.any { it.id == old }) old else HOME
        navigation.setItems(items, selected)
        pager.setCurrentItem(tabIds().indexOf(selected).coerceAtLeast(0), false)
        rebuildingNavigation = false
    }

    private fun animateMiniBarWidth(target: Int) {
        val params = miniBar.layoutParams
        val current = params.width.takeIf { it > 0 } ?: target
        miniBarWidthAnimator?.cancel()
        if (current == target) {
            params.width = target
            miniBar.requestLayout()
            return
        }
        miniBarWidthAnimator = ValueAnimator.ofInt(current, target).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animator ->
                val width = animator.animatedValue as Int
                val layoutParams = miniBar.layoutParams
                if (layoutParams.width != width) {
                    layoutParams.width = width
                    miniBar.requestLayout()
                }
            }
            start()
        }
    }

    private fun ensurePagePopulated(tabId: Int, host: FrameLayout) {
        if (host.childCount > 0) return
        val previousContent = content
        content = host
        when (tabId) {
            HOME -> showHome()
            DEVICES -> {
                val screen = deviceScreen ?: DeviceScreen(this, session).also { deviceScreen = it }
                setPage(screen.view)
            }
            NETWORK -> {
                val screen = networkScreen ?: NetworkScreen(this, session, retainedNetwork).also { networkScreen = it }
                setPage(screen.view)
            }
            LOGS -> showLogs(startPolling = selected == LOGS)
        }
        content = previousContent
    }

    private fun showSelected() {
        lastShownTab = selected
        content = pageHosts.getOrPut(selected) { FrameLayout(this) }
        logHandler.removeCallbacksAndMessages(null)
        when (selected) {
            HOME -> showHome()
            DEVICES -> {
                val screen = deviceScreen ?: DeviceScreen(this, session).also { deviceScreen = it }
                if (content.childCount == 0 || content.getChildAt(0) !== screen.view) setPage(screen.view)
            }
            NETWORK -> {
                val screen = networkScreen ?: NetworkScreen(this, session, retainedNetwork).also { networkScreen = it }
                if (content.childCount == 0 || content.getChildAt(0) !== screen.view) setPage(screen.view)
            }
            LOGS -> showLogs(startPolling = true)
        }
    }

    private fun setPage(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        while (content.childCount > 0) {
            val child = content.getChildAt(0)
            child.animate().cancel()
            content.removeViewAt(0)
        }
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
    }

    private fun showHome() {
        (content.getChildAt(0)?.findViewWithTag<View>("home_scroll") as? ScrollView)?.let { homeScrollY = it.scrollY }
        val (page, body) = page(
            getString(R.string.app_name),
            R.drawable.ic_settings,
            getString(R.string.settings),
            getString(R.string.home_subtitle)
        ) { showSettings() }
        val prefs = getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
        val rawState = prefs.getString(OpenP2PService.KEY_STATE, "").orEmpty()
        val desired = prefs.getBoolean(OpenP2PService.KEY_DESIRED_RUNNING, false)
        val hasError = rawState.contains("error", true) || rawState.contains("fail", true) ||
            rawState.contains("异常") || rawState.contains("失败") || rawState.contains("未运行") || rawState.contains("恢复已达")
        val connected = desired && rawState == "核心运行中"
        val recovering = rawState.contains("正在恢复") || rawState.contains("等待恢复")
        val connecting = !recovering && (rawState.contains("正在启动") || rawState.contains("正在连接") ||
            (homeBusy && !desired))
        val stopping = rawState == "正在停止"
        val transitioning = connecting || recovering || stopping
        val heroStatus = when {
            hasError -> AppStatus.ERROR
            transitioning -> AppStatus.INFO
            connected -> AppStatus.SUCCESS
            else -> AppStatus.NEUTRAL
        }
        val heroTitle = getString(when {
            hasError -> R.string.status_error
            stopping -> R.string.status_stopping
            recovering -> R.string.status_recovering
            connecting -> R.string.status_connecting
            connected -> R.string.status_running
            desired -> R.string.status_connecting
            else -> R.string.status_stopped
        })
        val heroDescription = getString(when {
            hasError -> R.string.connection_failed_hint
            stopping -> R.string.connection_stopping_hint
            recovering -> R.string.connection_recovering_hint
            connecting -> R.string.connection_starting_hint
            connected -> R.string.connection_established
            desired -> R.string.connection_starting_hint
            else -> R.string.connection_stopped_hint
        })
        val statusCard = card {
            val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            header.addView(TextView(context).apply {
                text = if (connected) "✓" else if (hasError) "×" else "○"
                textSize = 30f
                gravity = Gravity.CENTER
                setTextColor(context.color(heroStatus.color))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(16) })
            val summary = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            summary.addView(TextView(context).apply {
                text = heroTitle
                textSize = 19f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(context.color(R.color.text_primary))
            })
            summary.label(heroDescription, true)
            header.addView(summary, LinearLayout.LayoutParams(0, -2, 1f))
            addView(header)
        }

        val configurationCard = card {
            label(getString(R.string.configuration_overview)).apply {
                textSize = 18f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val token = coreToken(prefs)
            val vpnPermissionRequired = prefs.getBoolean(OpenP2PService.KEY_VPN_PERMISSION_REQUIRED, false)
            keyValue(getString(R.string.token_source), getString(when {
                session.authenticated -> R.string.token_source_account
                token.isNotBlank() -> R.string.token_source_local
                else -> R.string.token_source_missing
            }))
            keyValue(
                getString(R.string.virtual_network_status),
                getString(when {
                    hasError -> R.string.virtual_network_error
                    !desired -> R.string.status_stopped
                    prefs.getString(OpenP2PService.KEY_TUN_STATE, "") == "虚拟网络运行中" -> R.string.virtual_network_ready
                    else -> R.string.virtual_network_waiting
                })
            )
            if (vpnPermissionRequired) {
                secondaryAction(getString(R.string.reauthorize_vpn)) { requestStartCore() }
            }
        }
        if (resources.configuration.screenWidthDp >= 840) {
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                addView(statusCard, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
                addView(configurationCard, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            })
        } else {
            body.addView(statusCard)
            body.addView(configurationCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        }

        if (!session.authenticated) {
            body.addView(card {
                label("Token").textSize = 16f
                label(getString(R.string.token_help), true)
                val saved = tokenDraft ?: coreToken(prefs)
                val token = field(getString(R.string.token_label), saved, numeric = true, password = true)
                (token.parent.parent as? com.google.android.material.textfield.TextInputLayout)?.isEnabled = !desired && !homeBusy
                token.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { tokenDraft = s?.toString() }
                    override fun afterTextChanged(s: android.text.Editable?) = Unit
                })
                secondaryAction(getString(R.string.save_token)) {
                    val value = token.text?.toString()?.trim().orEmpty()
                    val error = tokenValidationError(value)
                    if (error.isNotEmpty()) token.showError(error)
                    else {
                        token.showError(null)
                        saveManagedToken(value)
                        tokenDraft = value
                        page.snack(getString(R.string.token_saved))
                        showHome()
                    }
                }.isEnabled = !desired && !homeBusy
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            body.secondaryAction(getString(R.string.login_management_account)) { showManagementAccount() }
        }
        val scroll = page.getChildAt(0) as ScrollView
        scroll.tag = "home_scroll"
        scroll.post { scroll.scrollTo(0, homeScrollY) }
        setPage(page)
        updateCoreToggle()
    }

    private fun toggleCoreFromMiniBar() {
        val prefs = getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
        val desired = prefs.getBoolean(OpenP2PService.KEY_DESIRED_RUNNING, false)
        if (homeBusy && !desired) return
        homeBusy = true
        if (desired) stopCore() else requestStartCore()
        updateCoreToggle()
        if (selected == HOME) showHome()
    }

    private fun updateCoreToggle(desiredOverride: Boolean? = null) {
        if (!::coreButton.isInitialized) return
        val running = desiredOverride ?: getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
            .getBoolean(OpenP2PService.KEY_DESIRED_RUNNING, false)
        val stateChanged = lastCoreRunning != null && lastCoreRunning != running
        lastCoreRunning = running
        coreButton.icon = ContextCompat.getDrawable(this, if (running) R.drawable.ic_pause else R.drawable.ic_play)
        coreButton.iconTint = android.content.res.ColorStateList.valueOf(
            color(if (running) R.color.brand_on_primary else R.color.text_primary)
        )
        coreButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (running) AppearancePreferences.color(this) else color(R.color.surface_card)
        )
        coreButton.strokeWidth = 0
        coreButton.strokeColor = android.content.res.ColorStateList.valueOf(color(R.color.border_default))
        coreButton.contentDescription = getString(if (running) R.string.stop_openp2p else R.string.start_openp2p)
        coreButton.isEnabled = !homeBusy || running
        if (stateChanged) {
            coreButton.animate().cancel()
            coreButton.scaleX = 0.9f
            coreButton.scaleY = 0.9f
            coreButton.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(OvershootInterpolator(1.2f))
                .start()
        }
    }

    private fun requestStartCore() {
        val prefs = getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
        val token = if (session.authenticated) coreToken(prefs) else tokenDraft ?: coreToken(prefs)
        val error = tokenValidationError(token)
        if (error.isNotEmpty()) {
            homeBusy = false
            content.snack(error)
            if (selected == HOME) showHome()
            return
        }
        saveManagedToken(token)
        val bluetoothPermissionAsked = prefs.getBoolean(KEY_BLUETOOTH_PERMISSION_ASKED, false)
        if (!bluetoothPermissionAsked && DeviceNameResolver.shouldRequestBluetoothPermission(this)) {
            prefs.edit().putBoolean(KEY_BLUETOOTH_PERMISSION_ASKED, true).apply()
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                BLUETOOTH_NAME_REQUEST
            )
            return
        }
        requestVpnAndStartCore(prefs)
    }

    private fun requestVpnAndStartCore(prefs: android.content.SharedPreferences =
        getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)) {
        val prepare = VpnService.prepare(this)
        prefs.edit().putBoolean(OpenP2PService.KEY_VPN_PERMISSION_REQUIRED, prepare != null).apply()
        if (prepare != null) startActivityForResult(prepare, VPN_REQUEST) else startCore()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BLUETOOTH_NAME_REQUEST) requestVpnAndStartCore()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST) {
            val granted = resultCode == Activity.RESULT_OK
            getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE).edit()
                .putBoolean(OpenP2PService.KEY_VPN_PERMISSION_REQUIRED, !granted).apply()
            if (granted) startCore() else {
                homeBusy = false
                updateCoreToggle()
                if (selected == HOME) showHome()
            }
        }
    }

    private fun startCore() {
        getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE).edit()
            .putBoolean(OpenP2PService.KEY_DESIRED_RUNNING, true)
            .putString(OpenP2PService.KEY_STATE, "正在启动核心")
            .apply()
        updateCoreToggle(true)
        ContextCompat.startForegroundService(this, Intent(this, OpenP2PService::class.java).setAction(OpenP2PService.ACTION_START))
    }

    private fun stopCore() {
        getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE).edit()
            .putBoolean(OpenP2PService.KEY_DESIRED_RUNNING, false)
            .putString(OpenP2PService.KEY_STATE, "正在停止")
            .apply()
        updateCoreToggle(false)
        startService(Intent(this, OpenP2PService::class.java).setAction(OpenP2PService.ACTION_STOP))
    }

    private fun saveManagedToken(token: String) {
        val prefs = getSharedPreferences(OpenP2PService.PREFERENCES, MODE_PRIVATE)
        secureStore.putString(SecureCredentialStore.CORE_TOKEN, token)
        tokenDraft = token
        if (prefs.contains(OpenP2PService.KEY_TOKEN)) prefs.edit().remove(OpenP2PService.KEY_TOKEN).apply()
    }

    private fun coreToken(preferences: android.content.SharedPreferences): String =
        secureStore.migrateLegacy(preferences, OpenP2PService.KEY_TOKEN, SecureCredentialStore.CORE_TOKEN)

    private fun showLogs(startPolling: Boolean = true) {
        val export = MaterialButton(this).apply {
            text = getString(R.string.export_logs)
            textSize = 14f
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(38)
            minimumHeight = dp(38)
            cornerRadius = dp(19)
            setPadding(dp(16), 0, dp(16), 0)
            setTextColor(color(R.color.brand_primary))
            backgroundTintList = android.content.res.ColorStateList.valueOf(AppearancePreferences.softColor(this@MainActivity))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(38))
        }
        val (page, body) = page(
            getString(R.string.nav_logs),
            subtitle = getString(R.string.logs_subtitle),
            scrollHeader = false,
            trailingAction = export,
            fillBody = true
        )
        val logContainer = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(color(R.color.log_surface))
                cornerRadius = dp(16).toFloat()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val radius = dp(16).toFloat()
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, radius)
                    }
                }
                clipToOutline = true
            }
        }
        val logScroll = ScrollView(this).apply { isFillViewport = true }
        val text = TextView(this).apply {
            textSize = 12f
            setTextColor(color(R.color.log_text))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        logScroll.addView(text, FrameLayout.LayoutParams(-1, -2))
        logContainer.addView(logScroll, FrameLayout.LayoutParams(-1, -1))
        body.addView(logContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        export.setOnClickListener {
            runCatching {
                val file = Logger.createExportFile(this)
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.logs_export_subject))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, getString(R.string.export_logs)))
            }.onFailure {
                Logger.e("MainActivity", "Failed to export logs", it)
                page.snack(getString(R.string.logs_export_failed))
            }
        }
        var previous = ""
        val update = object : Runnable {
            override fun run() {
                val latest = Logger.currentSession().lineSequence().filter { it.isNotBlank() }.toList().takeLast(500).joinToString("\n")
                if (latest != previous) {
                    val styled = android.text.SpannableString(latest)
                    Regex("(?im)^.*error.*$").findAll(latest).forEach { match ->
                        styled.setSpan(android.text.style.ForegroundColorSpan(color(R.color.log_error)),
                            match.range.first, match.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    text.text = styled
                    previous = latest
                    logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
                }
                if (latest.isBlank()) {
                    text.text = "${getString(R.string.logs_empty)}\n\n${getString(R.string.logs_empty_description)}"
                    text.setTextColor(color(R.color.text_secondary))
                    (logContainer.background as? android.graphics.drawable.GradientDrawable)?.setColor(color(R.color.surface_card))
                    text.gravity = Gravity.CENTER
                } else {
                    text.setTextColor(color(R.color.log_text))
                    (logContainer.background as? android.graphics.drawable.GradientDrawable)?.setColor(color(R.color.log_surface))
                    text.gravity = Gravity.START
                }
                if (startPolling && selected == LOGS) {
                    logHandler.postDelayed(this, 1000)
                }
            }
        }
        update.run()
        setPage(page)
    }

    private fun showSettings() {
        bottomSheet(getString(R.string.settings), large = true, surfaceColor = R.color.surface_page) { _ ->
            fun settingsCard(title: String, subtitle: String? = null, icon: Int = R.drawable.ic_settings, action: () -> Unit): MaterialCardView = card {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(androidx.appcompat.widget.AppCompatImageView(context).apply {
                    setImageResource(icon)
                    setColorFilter(AppearancePreferences.color(context))
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(AppearancePreferences.softColor(context)); cornerRadius = dp(12).toFloat()
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(14) })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    label(title).textSize = 17f
                    if (!subtitle.isNullOrBlank()) label(subtitle, true)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply { text = "›"; textSize = 24f; setTextColor(color(R.color.text_secondary)) })
                setOnClickListener { action() }
            }
            addView(settingsCard(
                getString(R.string.management_account),
                if (session.username.isNotBlank()) "${session.username} · ${getString(if (session.authenticated) R.string.account_signed_in else R.string.account_signed_out)}" else getString(R.string.account_description),
                R.drawable.ic_account
            ) { showManagementAccount() })
            addView(settingsCard(
                getString(R.string.background_keep_alive),
                getString(R.string.android_background_keep_alive_description), R.drawable.ic_lock
            ) { showBackgroundHelp() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(settingsCard(getString(R.string.appearance_settings), icon = R.drawable.ic_palette) {
                showAppearanceSettings()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(settingsCard(getString(R.string.about), getString(R.string.about_information), R.drawable.ic_info) {
                showAbout()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun showManagementAccount() {
        if (!session.authenticated) {
            authSheets.showLogin()
            return
        }
        val sheet = bottomSheet(getString(R.string.management_account)) { dialog ->
            val profile = session.profile
            keyValue(getString(R.string.account_label), profile.user.ifBlank { session.username })
            val emailValue = profile.email.trim()
            keyValue(getString(R.string.email), maskedEmail(emailValue)).apply {
                if (emailValue.isNotBlank()) setOnClickListener {
                    (getChildAt(1) as? TextView)?.text = emailValue
                }
            }
            val phoneValue = profile.phone.trim()
            keyValue(getString(R.string.phone), maskedContact(phoneValue)).apply {
                if (phoneValue.isNotBlank()) setOnClickListener {
                    (getChildAt(1) as? TextView)?.text = phoneValue
                }
            }
            keyValue(getString(R.string.registration_time), profile.addTime.ifBlank { getString(R.string.unknown_value) })
            label(getString(R.string.token_locked_by_login), true)
            destructiveAction(getString(R.string.sign_out)) {
                context.confirm(getString(R.string.sign_out), getString(R.string.sign_out_confirm), getString(R.string.sign_out), true) {
                    lifecycleScope.launch {
                        session.logout()
                        dialog.dismiss()
                    }
                }
            }
        }
        accountDetails = sheet
        sheet.setOnDismissListener { if (accountDetails === sheet) accountDetails = null }
    }

    private fun openAgreement(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { content.snack(getString(R.string.no_browser_available)) }
    }

    private fun maskedEmail(value: String): String {
        if (value.isBlank()) return getString(R.string.not_provided)
        val at = value.indexOf('@')
        if (at < 0) return maskedContact(value)
        val local = value.substring(0, at)
        val domain = value.substring(at)
        return when (local.length) {
            0, 1 -> "***$domain"
            2 -> "${local.take(1)}***$domain"
            else -> "${local.take(1)}***${local.takeLast(1)}$domain"
        }
    }

    private fun maskedContact(value: String): String = when {
        value.isBlank() -> getString(R.string.not_provided)
        value.length <= 4 -> "****"
        value.length <= 7 -> "${value.take(2)}***${value.takeLast(2)}"
        else -> "${value.take(3)}****${value.takeLast(4)}"
    }

    private fun showBackgroundHelp() {
        bottomSheet(getString(R.string.background_keep_alive)) { dialog ->
            label(getString(R.string.phone_setting), true)
            action(getString(R.string.request_battery_exemption)) { openBatteryOptimizationSettings() }
            secondaryAction(getString(R.string.open_autostart_settings)) { openAutoStartSettings() }
            secondaryAction(getString(R.string.open_app_settings)) { openAppSettings() }
            action(getString(R.string.done)) { dialog.dismiss() }
        }
    }

    private fun showAppearanceSettings() {
        appearanceOpen = true
        bottomSheet(getString(R.string.appearance_settings), large = true) { _ ->
            sectionHeader(getString(R.string.dark_mode))
            val modeLabels = listOf(getString(R.string.follow_system), getString(R.string.always_dark), getString(R.string.always_light))
            val modeValues = listOf(AppearancePreferences.MODE_SYSTEM, AppearancePreferences.MODE_DARK, AppearancePreferences.MODE_LIGHT)
            modeValues.forEachIndexed { index, mode ->
                addView(android.widget.RadioButton(context).apply {
                    text = modeLabels[index]
                    isChecked = mode == AppearancePreferences.mode(context)
                    minHeight = dp(48)
                    AppearancePreferences.tint(this)
                    setOnClickListener {
                        appearanceOpen = true
                        AppearancePreferences.setMode(this@MainActivity, modeValues[index])
                    }
                })
            }
            sectionHeader(getString(R.string.theme_color))
            val colors = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            AppearancePreferences.colors.forEach { hex ->
                colors.addView(MaterialButton(context).apply {
                    minWidth = dp(48); minimumWidth = dp(48); minHeight = dp(48)
                    cornerRadius = dp(24); text = ""
                    setPadding(0, 0, 0, 0)
                    backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor(hex))
                    strokeWidth = if (AppearancePreferences.colorHex(context) == hex) dp(3) else 0
                    strokeColor = android.content.res.ColorStateList.valueOf(color(R.color.surface_card))
                    contentDescription = hex
                    setOnClickListener {
                        AppearancePreferences.setColor(this@MainActivity, hex)
                        appearanceOpen = true
                        recreate()
                    }
                }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(3); rightMargin = dp(3) })
            }
            addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                addView(colors)
            }, LinearLayout.LayoutParams(-1, dp(48)))
        }.setOnDismissListener { appearanceOpen = false }
    }

    private fun openBatteryOptimizationSettings() {
        val direct = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        } else null
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else null
        openFirstAvailable(listOfNotNull(direct, list), ::openAppSettings)
    }

    private fun openAutoStartSettings() {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
        openFirstAvailable(candidates, ::openAppSettings)
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openFirstAvailable(candidates: List<Intent>, fallback: () -> Unit) {
        val intent = candidates.firstOrNull { it.resolveActivity(packageManager) != null }
        if (intent == null) fallback() else runCatching { startActivity(intent) }.onFailure { fallback() }
    }

    private fun showAbout() {
        bottomSheet(getString(R.string.about), large = true) { _ ->
            addView(android.widget.ImageView(context).apply { setImageResource(R.mipmap.ic_launcher); contentDescription = null },
                LinearLayout.LayoutParams(dp(80), dp(80)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            label(getString(R.string.app_name)).apply { gravity = Gravity.CENTER; textSize = 24f }
            label(getString(R.string.android_native_client), true).gravity = Gravity.CENTER
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            keyValue(getString(R.string.app_version), packageInfo.versionName ?: getString(R.string.unknown_value))
            keyValue(getString(R.string.device_display_name), DeviceNameResolver.resolve(this@MainActivity))
            keyValue(getString(R.string.software_source), "OpenP2P").setOnClickListener { openAgreement("https://github.com/openp2p-cn/openp2p") }
            label(getString(R.string.open_source_description), true)
        }
    }

    fun showManagementConsole() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CONSOLE_URL))) }
            .onFailure { content.snack(getString(R.string.no_browser_available)) }
    }

    companion object {
        private const val HOME = 1
        private const val DEVICES = 2
        private const val NETWORK = 3
        private const val LOGS = 4
        private const val VPN_REQUEST = 100
        private const val BLUETOOTH_NAME_REQUEST = 101
        private const val KEY_BLUETOOTH_PERMISSION_ASKED = "bluetooth_name_permission_asked"
        private const val STATE_SELECTED = "selected_navigation"
        private const val CONSOLE_URL = "https://console.openpxp.com/"
    }
}

package com.ncell.mod

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import android.widget.EditText
import java.lang.ref.WeakReference
import com.ncell.mod.core.PhoneNumber
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.ncell.mod.api.AuthManager
import com.ncell.mod.core.Async
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.SessionStore
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconDrawables
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.OverlayHost
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import com.ncell.mod.ui.screens.GamesScreen
import com.ncell.mod.ui.screens.HomeScreen
import com.ncell.mod.ui.screens.LoginScreen
import com.ncell.mod.ui.screens.PacksScreen
import com.ncell.mod.ui.screens.RechargeScreen

class MainActivity : Activity(), AppNavigator {

    override val ctx: Context get() = this
    override lateinit var store: SessionStore
    override lateinit var auth: AuthManager

    private lateinit var rootFrame: FrameLayout
    private lateinit var shellBox: LinearLayout
    private lateinit var contentHost: FrameLayout
    private lateinit var bottomBarDivider: View
    private lateinit var bottomBar: LinearLayout
    private class BottomTabViews(
        val container: LinearLayout,
        val pill: FrameLayout,
        val icon: android.widget.ImageView,
        val label: android.widget.TextView,
    )
    private val bottomBarViews = LinkedHashMap<MainTab, BottomTabViews>()
    private var overlays: OverlayHost? = null
    private val overlayHost: OverlayHost
        get() = overlays ?: OverlayHost(this).also {
            it.visibility = View.GONE
            // Keep the blocking loader above sheets even if it was created first.
            rootFrame.addView(it, 1, FrameLayout.LayoutParams(-1, -1))
            overlays = it
        }
    private var loaderOverlay: FrameLayout? = null
    private var loaderDepth = 0
    private val activeGlobalLoaders = mutableListOf<Pair<Async.CancelHandle, () -> Unit>>()
    private var sessionVerifyHandle: Async.CancelHandle? = null

    private val tabScreens = HashMap<MainTab, Screen>()
    private var currentTab = MainTab.HOME
    private val backStack = ArrayDeque<Screen>()
    private var inAuthFlow = false
    private var skipNextResumeAppear = true

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_App)
        super.onCreate(savedInstanceState)

        store = SessionStore(applicationContext)
        auth = AuthManager(store)

        @Suppress("DEPRECATION")
        window.statusBarColor = Theme.WHITE
        @Suppress("DEPRECATION")
        window.navigationBarColor = Theme.WHITE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Theme.WHITE)
        }

        shellBox = Ui.vBox(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        bottomBarDivider = Ui.hDivider(this, Theme.DIVIDER)
        bottomBar = Ui.hBox(this, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            elevation = Theme.dpF(this@MainActivity, 6f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Theme.dp(this@MainActivity, 62f),
            )
        }
        shellBox.addView(contentHost)
        shellBox.addView(bottomBarDivider)
        shellBox.addView(bottomBar)

        rootFrame.addView(shellBox)

        // Apply system bar insets cleanly on API 35/36 edge-to-edge
        rootFrame.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            insets
        }

        setContentView(rootFrame)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                ::navigateBack,
            )
        }

        if (store.hasActiveSessionHint()) {
            resetToHome()
        } else {
            resetToLogin()
        }
    }

    override fun onResume() {
        super.onResume()
        enableMaxRefreshRate()
        if (skipNextResumeAppear) {
            skipNextResumeAppear = false
        } else {
            (backStack.lastOrNull() ?: tabScreens[currentTab])?.onAppear()
            verifySessionInBackground()
        }
    }

    override fun onPause() {
        sessionVerifyHandle?.cancel()
        sessionVerifyHandle = null
        val previous = backStack.lastOrNull() ?: tabScreens[currentTab]
        previous?.onDisappear()
        super.onPause()
    }

    /** Zero-waste proactive session check: catches expired tokens in background without blocking UI. */
    private fun verifySessionInBackground(maxStaleMs: Long = 60_000L) {
        if (inAuthFlow || !store.hasActiveSessionHint()) return
        // HomeScreen.onAppear() already runs AccountApi.balance via auth.authenticated; avoid duplicate call.
        if (backStack.isEmpty() && currentTab == MainTab.HOME) return
        sessionVerifyHandle?.cancel()
        sessionVerifyHandle = Async.run(
            work = { auth.verifySessionIfStale(maxStaleMs) },
            onSuccess = {},
            onError = { err ->
                if (err is NcellException.SessionExpired || err is NcellException.NotLoggedIn) {
                    onSessionExpired(err.message ?: "Session expired. Please log in again.")
                }
            },
        )
    }

    /** Requests the display's maximum supported refresh rate (90Hz / 120Hz / 144Hz / 165Hz). */
    private fun enableMaxRefreshRate() {
        val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return

        val current = activeDisplay.mode
        val best = activeDisplay.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
            ?: current

        val lp = window.attributes
        if (lp.preferredDisplayModeId != best.modeId || lp.preferredRefreshRate != best.refreshRate) {
            lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best.refreshRate
            window.attributes = lp
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.setFrameRateBoostOnTouchEnabled(true)
            rootFrame.setRequestedFrameRate(best.refreshRate)
        }
    }

    override fun resetToLogin() {
        clearAllScreens()
        inAuthFlow = true
        setBottomBarVisible(false)
        push(LoginScreen(this))
    }

    override fun onSessionExpired(message: String) {
        if (inAuthFlow) return
        inAuthFlow = true
        sessionVerifyHandle?.cancel()
        sessionVerifyHandle = null
        cancelAllActiveLoaders()
        overlays?.dismiss()
        val prefill = store.primaryMsisdn() ?: store.activeMsisdnHint()
        if (!prefill.isNullOrEmpty()) store.saveLastNumber(prefill)
        store.activeMsisdnHint()?.let { msisdn ->
            store.removeSessionGroup(msisdn)
        }
        Ui.toast(this, message)
        resetToLogin()
    }

    override fun resetToHome() {
        clearAllScreens()
        inAuthFlow = false
        currentTab = MainTab.HOME
        openMainTab(MainTab.HOME)
    }

    override fun openMainTab(tab: MainTab) {
        val prevScreen = backStack.lastOrNull() ?: tabScreens[currentTab]
        // Clear any pushed sub-screens when switching tabs
        while (backStack.isNotEmpty()) {
            backStack.removeLast().onDestroy()
        }
        inAuthFlow = false
        val previousTab = currentTab
        currentTab = tab
        if (previousTab != tab) {
            tabScreens[previousTab]?.onDisappear()
        }
        val screen = tabScreens.getOrPut(tab) {
            when (tab) {
                MainTab.HOME -> HomeScreen(this)
                MainTab.PACKS -> PacksScreen(this)
                MainTab.RECHARGE -> RechargeScreen(this)
                MainTab.GAMES -> GamesScreen(this)
            }
        }
        if (prevScreen !== screen) {
            val transition = if (prevScreen == null) Transition.NONE else Transition.TAB
            showScreenView(screen, transition)
        }
        setBottomBarVisible(true)
        renderBottomBar(animateActive = prevScreen != null)
        screen.onAppear()
    }

    override fun push(screen: Screen) {
        val previous = backStack.lastOrNull() ?: tabScreens[currentTab]
        previous?.onDisappear()
        backStack.addLast(screen)
        setBottomBarVisible(false)
        showScreenView(screen, transition = Transition.PUSH)
        screen.onAppear()
    }

    override fun pop(): Boolean {
        if (backStack.isEmpty()) return false
        val popped = backStack.removeLast()
        popped.onDestroy()
        if (backStack.isNotEmpty()) {
            val top = backStack.last()
            setBottomBarVisible(false)
            showScreenView(top, transition = Transition.POP)
            top.onAppear()
        } else if (!inAuthFlow && store.activeAccount() != null) {
            val tabScreen = tabScreens[currentTab] ?: HomeScreen(this).also { tabScreens[currentTab] = it }
            setBottomBarVisible(true)
            renderBottomBar(animateActive = false)
            showScreenView(tabScreen, transition = Transition.POP)
            tabScreen.onAppear()
        } else {
            return false
        }
        return true
    }

    override fun showDialog(
        title: String,
        message: String,
        negativeLabel: String,
        positiveLabel: String,
        onPositive: (() -> Unit)?,
    ) {
        overlayHost.showAlert(title, message, negativeLabel, positiveLabel, onPositive)
    }

    override fun showBottomSheet(
        title: String,
        lightBackdrop: Boolean,
        onDismiss: (() -> Unit)?,
        historyHeader: Boolean,
        contentBuilder: (dismiss: () -> Unit) -> View,
    ) {
        overlayHost.showSheet(title, lightBackdrop, onDismiss, contentBuilder, historyHeader = historyHeader)
    }

    override fun dismissOverlay() {
        overlays?.dismiss()
    }

    /** Exact replica of EditAccountNameDrawer (/v1.0/subscriber/account-name/update). */
    override fun openEditAccountNameSheet(currentName: String, onSaved: (String) -> Unit) {
        showBottomSheet("Edit Account Name", lightBackdrop = true) { dismiss ->
            Ui.vBox(this).apply {
                val hp = Theme.dp(this@MainActivity, 20f)
                setPadding(hp, Theme.dp(this@MainActivity, 18f), hp, Theme.dp(this@MainActivity, 22f))
                addView(Ui.tv(this@MainActivity, "Account Name", 13.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM))
                addView(Ui.spacer(this@MainActivity, 8f))
                val input = Ui.outlinedInput(this@MainActivity, "Enter account name", maxLength = 32).apply {
                    setText(currentName)
                    setSelection(text.length)
                }
                addView(input)
                addView(Ui.spacer(this@MainActivity, 18f))
                val btnRow = Ui.hBox(this@MainActivity, Gravity.CENTER_VERTICAL).apply {
                    val cancelBtn = Ui.tv(this@MainActivity, "Cancel", 15f, 0xFF222226.toInt(), weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(this@MainActivity, Theme.WHITE, 10f, 0xFFDCDCE2.toInt(), 1f))
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(this@MainActivity, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { dismiss() }
                    }
                    val saveBtn = Ui.tv(this@MainActivity, "Save", 15f, Theme.WHITE, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(this@MainActivity, Theme.PURPLE, 10f), 0x33FFFFFF)
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(this@MainActivity, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener {
                            val next = input.text.toString().trim()
                            if (next.isEmpty()) {
                                Ui.toast(this@MainActivity, "Account name cannot be empty")
                                return@setOnClickListener
                            }
                            dismiss()
                            runGlobalWithLoader(
                                work = {
                                    auth.authenticated { com.ncell.mod.api.AccountApi.editAccountName(it, next) }
                                },
                                onSuccess = {
                                    store.activeMsisdnHint()?.let { m ->
                                        store.updateMeta(m, next, "")
                                    }
                                    onSaved(next)
                                    Ui.toast(this@MainActivity, "Account name updated")
                                },
                                onError = { err ->
                                    Ui.toast(this@MainActivity, err.message ?: "Failed to update account name")
                                },
                            )
                        }
                    }
                    addView(cancelBtn)
                    addView(Ui.spacer(this@MainActivity, wDp = 12f))
                    addView(saveBtn)
                }
                addView(btnRow)
            }
        }
    }

    private enum class Transition { NONE, TAB, PUSH, POP }

    private fun setBottomBarVisible(visible: Boolean) {
        val vis = if (visible) View.VISIBLE else View.GONE
        bottomBar.visibility = vis
        bottomBarDivider.visibility = vis
    }

    private fun showScreenView(
        screen: Screen,
        transition: Transition = Transition.NONE,
    ) {
        val incoming = screen.rootView ?: screen.buildView().also { root ->
            screen.rootView = root
        }
        val outgoing = if (contentHost.childCount > 0) contentHost.getChildAt(contentHost.childCount - 1) else null
        if (outgoing === incoming) return

        (incoming.parent as? ViewGroup)?.removeView(incoming)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // A rapid back press may interrupt the previous pair of animators.
        // Only the foreground page and its destination belong in the host.
        for (i in contentHost.childCount - 1 downTo 0) {
            val page = contentHost.getChildAt(i)
            page.animate().cancel()
            if (page !== outgoing) contentHost.removeViewAt(i)
        }
        incoming.animate().cancel()
        val widthPx = contentHost.width.takeIf { it > 0 }?.toFloat()
            ?: resources.displayMetrics.widthPixels.toFloat()

        if (transition == Transition.NONE || outgoing == null) {
            if (outgoing != null) contentHost.removeView(outgoing)
            contentHost.addView(incoming, lp)
            incoming.alpha = 1f
            incoming.translationX = 0f
            incoming.translationY = 0f
            screen.onEntered()
            return
        }

        when (transition) {
            Transition.TAB -> {
                contentHost.addView(incoming, lp)
                incoming.translationX = 0f
                incoming.translationY = 0f
                incoming.scaleX = 0.988f
                incoming.scaleY = 0.988f
                incoming.alpha = 0f
                incoming.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(0L)
                    .setDuration(210L)
                    .setInterpolator(Anim.appleEase)
                    .withLayer()
                    .withEndAction {
                        contentHost.removeView(outgoing)
                        outgoing.alpha = 1f
                        outgoing.translationX = 0f
                        outgoing.translationY = 0f
                        outgoing.scaleX = 1f
                        outgoing.scaleY = 1f
                        if (incoming.parent === contentHost) screen.onEntered()
                    }
                    .start()
            }
            Transition.PUSH -> {
                contentHost.addView(incoming, lp)
                incoming.translationY = 0f
                incoming.translationX = widthPx
                incoming.alpha = 1f
                incoming.scaleX = 1f
                incoming.scaleY = 1f
                incoming.elevation = Theme.dpF(this, 8f)
                outgoing.translationX = 0f
                outgoing.translationY = 0f
                outgoing.alpha = 1f
                outgoing.elevation = 0f
                incoming.animate()
                    .translationX(0f)
                    .setStartDelay(0L)
                    .setDuration(300L)
                    .setInterpolator(Anim.iosCurve)
                    .withLayer()
                    .withEndAction {
                        incoming.elevation = 0f
                        contentHost.removeView(outgoing)
                        outgoing.translationX = 0f
                        outgoing.alpha = 1f
                        if (incoming.parent === contentHost) screen.onEntered()
                    }
                    .start()
            }
            Transition.POP -> {
                contentHost.addView(incoming, 0, lp)
                incoming.translationY = 0f
                incoming.translationX = 0f
                incoming.alpha = 1f
                incoming.scaleX = 1f
                incoming.scaleY = 1f
                incoming.elevation = 0f
                outgoing.elevation = Theme.dpF(this, 8f)
                outgoing.animate()
                    .translationX(widthPx)
                    .setStartDelay(0L)
                    .setDuration(270L)
                    .setInterpolator(Anim.iosCurve)
                    .withLayer()
                    .withEndAction {
                        outgoing.elevation = 0f
                        contentHost.removeView(outgoing)
                        outgoing.translationX = 0f
                        outgoing.alpha = 1f
                        if (incoming.parent === contentHost) screen.onEntered()
                    }
                    .start()
            }
            Transition.NONE -> Unit
        }
    }

    private fun renderBottomBar(animateActive: Boolean) {
        if (bottomBarViews.isEmpty()) {
            bottomBar.removeAllViews()
            for (tab in MainTab.values()) {
                val pill = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(Theme.dp(this@MainActivity, 48f), Theme.dp(this@MainActivity, 28f))
                }
                val iconView = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                val iconSz = Theme.dp(this, 21f)
                pill.addView(iconView, FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                val labelView = Ui.tv(this, tab.label, 11f, Theme.TEXT_SECONDARY, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                }
                val item = Ui.vBox(this).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    background = Theme.ripple(Theme.roundRect(context, Theme.WHITE, 0f))
                    isClickable = true
                    setOnClickListener { if (currentTab != tab) openMainTab(tab) }
                    addView(pill)
                    addView(Ui.spacer(context, 2.5f))
                    addView(labelView)
                }
                bottomBar.addView(item)
                bottomBarViews[tab] = BottomTabViews(item, pill, iconView, labelView)
            }
        }
        val activePillBg = Theme.roundRect(this, 0xFFF2E9FB.toInt(), 14f)
        for ((tab, views) in bottomBarViews) {
            val active = tab == currentTab
            val color = if (active) Theme.PURPLE else Theme.TEXT_SECONDARY
            val iconType = when (tab) {
                MainTab.HOME -> if (active) IconType.HOME_FILLED else IconType.HOME_OUTLINE
                MainTab.PACKS -> IconType.PACKS
                MainTab.RECHARGE -> if (active) IconType.RECHARGE_FILLED else IconType.RECHARGE
                MainTab.GAMES -> IconType.GIFT
            }
            views.container.isSelected = active
            views.pill.background = if (active) activePillBg else null
            views.icon.setImageDrawable(IconDrawables.get(this, iconType, color))
            views.label.setTextColor(color)
            views.label.typeface = Theme.font(this, if (active) FontWeight.SEMIBOLD else FontWeight.REGULAR)
            if (active && animateActive) Anim.pop(views.pill, 0.84f)
        }
    }

    private fun <T> runGlobalWithLoader(
        work: () -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        showLoader()
        var released = false
        var entry: Pair<Async.CancelHandle, () -> Unit>? = null
        fun release() {
            if (released) return
            released = true
            entry?.let { activeGlobalLoaders.remove(it) }
            hideLoader()
        }
        val handle = Async.run(
            work = work,
            onSuccess = { res ->
                release()
                onSuccess(res)
            },
            onError = { err ->
                release()
                if (err is NcellException.SessionExpired || err is NcellException.NotLoggedIn) {
                    onSessionExpired(err.message ?: "Session expired. Please log in again.")
                } else {
                    onError(err)
                }
            },
        )
        val pair = handle to ::release
        entry = pair
        if (!released) activeGlobalLoaders.add(pair)
    }

    private fun cancelAllActiveLoaders() {
        val globals = activeGlobalLoaders.toList()
        activeGlobalLoaders.clear()
        for ((handle, release) in globals) {
            handle.cancel()
            release()
        }
        backStack.lastOrNull()?.cancelActiveLoader()
        tabScreens[currentTab]?.cancelActiveLoader()
        loaderDepth = 0
        loaderOverlay?.visibility = View.GONE
    }

    override fun showLoader() {
        if (++loaderDepth != 1) return
        val overlay = loaderOverlay ?: FrameLayout(this).apply {
            isClickable = true
            setBackgroundColor(0x66FFFFFF)
            val size = Theme.dp(context, 40f)
            addView(android.widget.ProgressBar(context).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.PURPLE)
                contentDescription = "Loading"
            }, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            rootFrame.addView(this, FrameLayout.LayoutParams(-1, -1))
            loaderOverlay = this
        }
        overlay.animate().cancel()
        if (overlay.visibility != View.VISIBLE) {
            overlay.alpha = 0f
            overlay.visibility = View.VISIBLE
        }
        overlay.animate().alpha(1f).setDuration(160L).setInterpolator(Anim.appleEase).start()
    }

    override fun hideLoader() {
        loaderDepth = (loaderDepth - 1).coerceAtLeast(0)
        if (loaderDepth == 0) {
            loaderOverlay?.let { ov ->
                ov.animate().cancel()
                ov.animate()
                    .alpha(0f)
                    .setDuration(150L)
                    .setInterpolator(Anim.appleEase)
                    .withEndAction { if (loaderDepth == 0) ov.visibility = View.GONE }
                    .start()
            }
        }
    }

    private fun clearAllScreens() {
        sessionVerifyHandle?.cancel()
        sessionVerifyHandle = null
        cancelAllActiveLoaders()
        overlays?.dismiss()
        while (backStack.isNotEmpty()) backStack.removeLast().onDestroy()
        for (s in tabScreens.values) s.onDestroy()
        tabScreens.clear()
        contentHost.removeAllViews()
    }

    // Pre-33 devices still deliver Back through Activity.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("Use the platform back dispatcher on API 33+")
    override fun onBackPressed() = navigateBack()

    private fun navigateBack() {
        if (loaderDepth > 0) {
            cancelAllActiveLoaders()
            return
        }
        if (overlays?.hasOverlay() == true) {
            overlays?.dismiss()
            return
        }
        val activeScreen = backStack.lastOrNull() ?: tabScreens[currentTab]
        if (activeScreen?.onBackPressed() == true) return
        if (pop()) return
        if (!inAuthFlow && currentTab != MainTab.HOME) {
            openMainTab(MainTab.HOME)
            return
        }
        finish()
    }

    private val scanRequest = 409
    private var scanTarget: WeakReference<EditText>? = null

    override fun scanRechargeCard(field: EditText) {
        scanTarget = WeakReference(field)
        startActivityForResult(Intent(this, com.ncell.mod.ui.screens.RechargeScanner::class.java), scanRequest)
    }

    private var numberTarget: WeakReference<EditText>? = null
    private val phoneRequest = 408

    // ACTION_PICK grants access only to the number the user chooses.
    override fun choosePhoneNumber(field: EditText) {
        numberTarget = WeakReference(field)
        try {
            startActivityForResult(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), phoneRequest)
        } catch (_: android.content.ActivityNotFoundException) {
            numberTarget = null
            Ui.toast(this, "No contact picker available")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == scanRequest) {
            val field = scanTarget?.get()
            scanTarget = null
            if (resultCode != RESULT_OK || field == null || !field.isAttachedToWindow) return
            val digits = data?.getStringExtra("digits") ?: return
            if (digits.length != 16 || !digits.all { it in '0'..'9' }) return
            field.setText(digits)
            field.setSelection(field.length())
            Ui.toast(this, "Check the scanned PIN before continuing")
            return
        }
        if (requestCode != phoneRequest) return
        val field = numberTarget?.get()
        numberTarget = null
        if (resultCode != RESULT_OK || field == null || !field.isAttachedToWindow) return
        val uri = data?.data ?: return
        if (uri.scheme != "content" || uri.authority != ContactsContract.AUTHORITY) {
            Ui.toast(this, "Please enter the mobile number manually")
            return
        }
        val previous = field.text.toString()
        Async.run(
            work = {
                val column = ContactsContract.CommonDataKinds.Phone.NUMBER
                val value = contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
                PhoneNumber.normalize(value.orEmpty())
            },
            onSuccess = { number ->
                if (field.isAttachedToWindow && field.text.toString() == previous) {
                    field.setText(number)
                    field.setSelection(field.length())
                }
            },
            onError = { if (field.isAttachedToWindow) Ui.toast(this, "Choose a valid mobile number") }
        )
    }

    override fun onDestroy() {
        clearAllScreens()
        super.onDestroy()
    }
}

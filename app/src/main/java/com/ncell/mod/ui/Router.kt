package com.ncell.mod.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.ncell.mod.api.AuthManager
import com.ncell.mod.core.Async
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.SessionStore

abstract class Screen(val app: AppNavigator) {
    private class ActiveLoader(
        val handle: Async.CancelHandle,
        val onCancel: (() -> Unit)?,
        val release: () -> Unit,
    )

    protected val ctx: Context get() = app.ctx
    private val pending = mutableListOf<Async.CancelHandle>()
    private val activeLoaderEntries = mutableListOf<ActiveLoader>()
    private var activeLoaders = 0
    var rootView: View? = null

    abstract fun buildView(): View

    open fun onAppear() {}

    /** Heavy views can wait until the entrance animation has finished. */
    open fun onEntered() {}

    open fun onDisappear() {}

    open fun onBackPressed(): Boolean = false

    /** Cancels any in-flight loader request on this screen when user presses Back. */
    open fun cancelActiveLoader(): Boolean {
        if (activeLoaderEntries.isEmpty() && activeLoaders == 0) return false
        val snapshot = activeLoaderEntries.toList()
        activeLoaderEntries.clear()
        for (entry in snapshot) {
            pending.remove(entry.handle)
            entry.handle.cancel()
            entry.release()
            entry.onCancel?.invoke()
        }
        while (activeLoaders > 0) {
            activeLoaders--
            app.hideLoader()
        }
        return true
    }

    open fun onDestroy() {
        activeLoaderEntries.clear()
        for (h in pending) h.cancel()
        pending.clear()
        while (activeLoaders > 0) {
            activeLoaders--
            app.hideLoader()
        }
    }

    internal fun <T> launch(
        work: () -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        launchInternal(work, onSuccess, onError, null)
    }

    private fun <T> launchInternal(
        work: () -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
        onFinally: (() -> Unit)?,
    ): Async.CancelHandle {
        lateinit var handle: Async.CancelHandle
        handle = Async.run(
            work = work,
            onSuccess = { res ->
                pending.remove(handle)
                onFinally?.invoke()
                onSuccess(res)
            },
            onError = { err ->
                pending.remove(handle)
                onFinally?.invoke()
                if (err is NcellException.SessionExpired || err is NcellException.NotLoggedIn) {
                    app.onSessionExpired(err.message ?: "Session expired. Please log in again.")
                } else {
                    onError(err)
                }
            },
        )
        pending.add(handle)
        return handle
    }

    /** Runs work while showing the cancellable global Ncell right-to-left SIM-card loader overlay. */
    internal fun <T> launchWithLoader(
        work: () -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
        onCancel: (() -> Unit)? = null,
    ) {
        activeLoaders++
        app.showLoader()
        var released = false
        var entryRef: ActiveLoader? = null
        fun release() {
            if (released) return
            released = true
            entryRef?.let { activeLoaderEntries.remove(it) }
            if (activeLoaders > 0) {
                activeLoaders--
                app.hideLoader()
            }
        }
        val handle = launchInternal(
            work = work,
            onSuccess = onSuccess,
            onError = onError,
            onFinally = { release() },
        )
        val entry = ActiveLoader(handle, onCancel, ::release)
        entryRef = entry
        if (!released) {
            activeLoaderEntries.add(entry)
        }
    }
}

enum class MainTab(val label: String) {
    HOME("Home"),
    PACKS("Packs"),
    RECHARGE("Recharge"),
    GAMES("Play&Win"),
}

interface AppNavigator {
    val ctx: Context
    val store: SessionStore
    val auth: AuthManager
    fun scanRechargeCard(field: android.widget.EditText)
    fun choosePhoneNumber(field: android.widget.EditText)
    fun openMainTab(tab: MainTab)
    fun push(screen: Screen)
    fun pop(): Boolean
    fun resetToLogin()
    fun resetToHome()
    fun onSessionExpired(message: String)
    fun showDialog(
        title: String,
        message: String,
        negativeLabel: String = "NO",
        positiveLabel: String = "YES",
        onPositive: (() -> Unit)? = null,
    )
    fun showBottomSheet(
        title: String,
        lightBackdrop: Boolean = false,
        onDismiss: (() -> Unit)? = null,
        historyHeader: Boolean = false,
        contentBuilder: (dismiss: () -> Unit) -> View,
    )
    fun dismissOverlay()
    fun openEditAccountNameSheet(currentName: String, onSaved: (String) -> Unit)
    fun showLoader()
    fun hideLoader()
}

/** Exact Ncell Alert Dialog & Bottom Sheet overlay host with smooth GPU animations. */
class OverlayHost(private val ctx: Context) : FrameLayout(ctx) {
    private var currentOverlay: View? = null
    private var currentPanel: View? = null
    private var onDismissCallback: (() -> Unit)? = null
    private var isSheet = false
    private val decel = DecelerateInterpolator(2.2f)

    fun hasOverlay(): Boolean = currentOverlay != null

    fun dismiss() {
        val overlay = currentOverlay ?: return
        val panel = currentPanel
        val sheet = isSheet
        val cb = onDismissCallback
        currentOverlay = null
        currentPanel = null
        onDismissCallback = null
        cb?.invoke()
        overlay.animate().alpha(0f).setDuration(if (sheet) 220L else 180L)
            .setInterpolator(Anim.appleEase)
            .withEndAction {
                removeView(overlay)
                if (currentOverlay == null) visibility = View.GONE
            }.start()
        if (panel != null && sheet) {
            val h = panel.height.takeIf { it > 0 }?.toFloat() ?: Theme.dpF(ctx, 320f)
            panel.animate().translationY(h).setDuration(250L)
                .setInterpolator(Anim.iosCurve).withLayer().start()
        } else if (panel != null) {
            panel.animate().scaleX(0.95f).scaleY(0.95f).alpha(0f).setDuration(175L)
                .setInterpolator(Anim.appleEase).withLayer().start()
        }
    }

    private fun clearImmediate() {
        currentOverlay?.let { removeView(it) }
        currentOverlay = null
        currentPanel = null
        onDismissCallback?.invoke()
        onDismissCallback = null
    }

    fun showAlert(
        title: String,
        message: String,
        negativeLabel: String,
        positiveLabel: String,
        onPositive: (() -> Unit)?,
    ) {
        clearImmediate()
        isSheet = false
        visibility = View.VISIBLE
        val scrim = FrameLayout(ctx).apply {
            setBackgroundColor(0x73000000)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
        }
        val card = Ui.vBox(ctx).apply {
            background = Theme.roundRect(ctx, Theme.WHITE, 16f)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            elevation = Theme.dpF(ctx, 10f)
            scaleX = 1.06f
            scaleY = 1.06f
            alpha = 0f
            isClickable = true
            addView(
                Ui.tv(ctx, title, 18f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                    gravity = Gravity.CENTER
                    setPadding(Theme.dp(ctx, 20f), Theme.dp(ctx, 22f), Theme.dp(ctx, 20f), Theme.dp(ctx, 10f))
                },
            )
            addView(
                Ui.tv(ctx, message, 14f, Theme.TEXT_PRIMARY).apply {
                    gravity = Gravity.CENTER
                    setLineSpacing(Theme.dpF(ctx, 3f), 1f)
                    setPadding(Theme.dp(ctx, 22f), 0, Theme.dp(ctx, 22f), Theme.dp(ctx, 20f))
                },
            )
            addView(Ui.hDivider(ctx, Theme.DIVIDER))
            val btnRow = Ui.hBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Theme.dp(ctx, 50f),
                )
                if (onPositive != null && negativeLabel.isNotEmpty()) {
                    addView(
                        Ui.tv(ctx, negativeLabel, 15f, Theme.PINK, weight = FontWeight.MEDIUM).apply {
                            gravity = Gravity.CENTER
                            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 0f))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                            setOnClickListener { dismiss() }
                        },
                    )
                    addView(Ui.vDivider(ctx, 50f, Theme.DIVIDER))
                    addView(
                        Ui.tv(ctx, positiveLabel, 15f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                            gravity = Gravity.CENTER
                            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 0f))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                            setOnClickListener {
                                dismiss()
                                onPositive()
                            }
                        },
                    )
                } else {
                    addView(
                        Ui.tv(ctx, positiveLabel, 15f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                            gravity = Gravity.CENTER
                            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 0f))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setOnClickListener {
                                dismiss()
                                onPositive?.invoke()
                            }
                        },
                    )
                }
            }
            addView(btnRow)
        }
        scrim.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply {
                leftMargin = Theme.dp(ctx, 32f)
                rightMargin = Theme.dp(ctx, 32f)
            },
        )
        currentOverlay = scrim
        currentPanel = card
        addView(scrim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        scrim.animate().alpha(1f).setDuration(210L).setInterpolator(Anim.appleEase).start()
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(250L).setInterpolator(Anim.appleEase).withLayer().start()
    }

    fun showSheet(
        title: String,
        lightBackdrop: Boolean = false,
        onDismiss: (() -> Unit)? = null,
        contentBuilder: (dismiss: () -> Unit) -> View,
        icon: IconType? = null,
        compactHeader: Boolean = false,
        historyHeader: Boolean = false,
    ) {
        clearImmediate()
        isSheet = true
        onDismissCallback = onDismiss
        visibility = View.VISIBLE
        // Original Ncell Choose Account & Logout sheets use a bright frosted white scrim over the screen.
        val scrimColor = when {
            historyHeader -> 0xCC000000.toInt()
            compactHeader && lightBackdrop -> 0xC8FFFFFF.toInt()
            lightBackdrop -> 0xDCFFFFFF.toInt()
            else -> 0x66000000
        }
        val scrim = FrameLayout(ctx).apply {
            setBackgroundColor(scrimColor)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
        }
        val sheet = Ui.vBox(ctx).apply {
            background = Theme.topRoundRect(ctx, Theme.WHITE, if (compactHeader) 24f else 20f).apply {
                if (lightBackdrop) setStroke(Theme.dp(ctx, 1f).coerceAtLeast(1), if (compactHeader) 0xFFE6E7EB.toInt() else Theme.CARD_BORDER)
            }
            elevation = Theme.dpF(ctx, 18f)
            Ui.applySoftShadow(this)
            isClickable = true
            val header = Ui.hBox(ctx).apply {
                val hp = Theme.dp(ctx, if (historyHeader) 14f else if (compactHeader) 20.8f else 20f)
                val vp = Theme.dp(ctx, if (historyHeader) 12f else if (compactHeader) 10.6f else 16f)
                setPadding(hp, vp, Theme.dp(ctx, if (compactHeader) 17.5f else 14f), vp)
                if (historyHeader) {
                    addView(Ui.iconView(ctx, IconType.HISTORY, Theme.PINK, 23f))
                    addView(Ui.spacer(ctx, wDp = 7f))
                } else if (icon != null) {
                    addView(Ui.iconView(ctx, icon, Theme.TEXT_SECONDARY, 23f))
                    addView(Ui.spacer(ctx, wDp = 12f))
                }
                addView(
                    Ui.tv(ctx, title, if (historyHeader) 14.5f else if (compactHeader) 15.4f else 17.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                addView(
                    FrameLayout(ctx).apply {
                        val sz = Theme.dp(ctx, 34f)
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        background = Theme.ripple(Theme.circle(ctx, 0x00000000))
                        setOnClickListener { dismiss() }
                        val iconSize = if (historyHeader || compactHeader) 24.5f else 18f
                        val tint = if (historyHeader) Theme.PINK else if (compactHeader) Theme.TEXT_SECONDARY else Theme.TEXT_PRIMARY
                        addView(
                            Ui.iconView(ctx, if (historyHeader) IconType.CHEVRON_DOWN else IconType.CLOSE, tint, iconSize, 1.7f),
                            FrameLayout.LayoutParams(Theme.dp(ctx, iconSize), Theme.dp(ctx, iconSize), Gravity.CENTER),
                        )
                    },
                )
            }
            if (historyHeader) addView(Ui.spacer(ctx, 17.5f))
            addView(header)
            val rule = Ui.hDivider(ctx)
            if (compactHeader) {
                val inset = Theme.dp(ctx, 20f)
                (rule.layoutParams as LinearLayout.LayoutParams).setMargins(inset, 0, inset, 0)
                rule.setBackgroundColor(0xFFECECEF.toInt())
            }
            if (!historyHeader) addView(rule)
            val body = contentBuilder { dismiss() }
            addView(
                body,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        scrim.addView(
            sheet,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        currentOverlay = scrim
        currentPanel = sheet
        addView(scrim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Tall filters must begin fully below the viewport, even on their first frame.
        sheet.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
            ) {
                v.removeOnLayoutChangeListener(this)
                if (currentPanel !== v) return
                v.translationY = v.height.toFloat()
                scrim.animate().alpha(1f).setDuration(230L).setInterpolator(Anim.appleEase).start()
                v.animate().translationY(0f).setDuration(320L).setInterpolator(Anim.iosCurve).withLayer().start()
            }
        })
    }
}

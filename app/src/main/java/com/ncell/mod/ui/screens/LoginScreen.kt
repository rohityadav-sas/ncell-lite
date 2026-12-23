package com.ncell.mod.ui.screens

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.provider.Telephony
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ncell.mod.R
import com.ncell.mod.core.Async
import com.ncell.mod.core.PhoneNumber
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui

class LoginScreen(app: AppNavigator) : Screen(app) {

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val center = Ui.vBox(ctx).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            val hp = Theme.dp(ctx, 50f)
            setPadding(hp, 0, hp, 0)
        }

        center.addView(
            ImageView(ctx).apply {
                setImageResource(R.drawable.ic_ncell_logo)
                scaleType = ImageView.ScaleType.FIT_XY
                layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 135f), Theme.dp(ctx, 43f))
            },
        )
        center.addView(Ui.spacer(ctx, 48f))

        val input = Ui.outlinedInput(
            ctx,
            hint = "Enter 10-digit Ncell number",
            inputType = InputType.TYPE_CLASS_PHONE,
            maxLength = 14,
            center = true,
        ).apply {
            textSize = 17.5f
            typeface = Theme.font(ctx, FontWeight.MEDIUM)
            setText(app.store.lastNumber())
            background = Theme.roundRect(ctx, Theme.WHITE, 5f, 0xFFCCCDCD.toInt(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Theme.dp(ctx, 50f),
            )
        }
        center.addView(input)

        val errText = Ui.tv(ctx, "", 13f, Theme.RED).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Theme.dp(ctx, 8f) }
        }
        center.addView(errText)
        center.addView(Ui.spacer(ctx, 20f))

        var busy = false
        lateinit var loginBtn: TextView
        loginBtn = Ui.primaryButton(ctx, "Login", 0xFF6A2C91.toInt(), radiusDp = 18f, heightDp = 48f) {
            if (busy) return@primaryButton
            val raw = input.text.toString().trim()
            val normalized = try {
                PhoneNumber.normalize(raw)
            } catch (e: Throwable) {
                errText.text = e.message ?: "Invalid number"
                errText.visibility = View.VISIBLE
                Anim.shake(input)
                return@primaryButton
            }
            errText.visibility = View.GONE
            busy = true
            launchWithLoader(
                work = { app.auth.requestOtp(normalized) },
                onSuccess = { msisdn ->
                    busy = false
                    app.push(OtpScreen(app, msisdn))
                },
                onError = { err ->
                    busy = false
                    errText.text = err.message ?: "Failed to send OTP"
                    errText.visibility = View.VISIBLE
                },
                onCancel = { busy = false },
            )
        }.apply {
            textSize = 13.5f
            typeface = Theme.font(ctx, FontWeight.SEMIBOLD)
            layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 140f), Theme.dp(ctx, 48f))
        }
        center.addView(loginBtn)

        root.addView(center)
        return root
    }
}

/** Exact replica of com.mventus.ncell.activity 6-box OTP screen with pink countdown ring. */
class OtpScreen(
    app: AppNavigator,
    private val msisdn: String,
) : Screen(app) {

    private var secondsLeft = 120
    private var tickRunnable: Runnable? = null
    private var busy = false
    private var smsReceiver: BroadcastReceiver? = null

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val center = Ui.vBox(ctx).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            val hp = Theme.dp(ctx, 28f)
            setPadding(hp, Theme.dp(ctx, 38f), hp, 0)
        }

        center.addView(
            ImageView(ctx).apply {
                setImageResource(R.drawable.ic_ncell_logo)
                scaleType = ImageView.ScaleType.FIT_XY
                layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 135f), Theme.dp(ctx, 43f))
            },
        )
        center.addView(Ui.spacer(ctx, 74f))

        val boxes = ArrayList<EditText>(6)
        val boxRow = Ui.hBox(ctx, Gravity.CENTER)
        val errText = Ui.tv(ctx, "", 13f, Theme.RED).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = Theme.dp(ctx, 14f) }
        }

        val statusText = Ui.tv(ctx, "Enter the 6 digits code to verify login", 14f, Theme.TEXT_MUTED)
        val timerBadge = Ui.tv(ctx, "120", 14f, Theme.PINK, bold = true).apply {
            gravity = Gravity.CENTER
            background = Theme.circle(ctx, Theme.WHITE, Theme.PINK, 2f)
            val sz = Theme.dp(ctx, 40f)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
        }

        fun submitOtp(code: String) {
            if (busy || code.length != 6) return
            busy = true
            errText.visibility = View.GONE
            launchWithLoader(
                work = { app.auth.validateOtp(msisdn, code, activate = true) },
                onSuccess = {
                    busy = false
                    ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(root.windowToken, 0)
                    app.resetToHome()
                },
                onError = { err ->
                    busy = false
                    errText.text = err.message ?: "Invalid OTP"
                    errText.visibility = View.VISIBLE
                    Anim.shake(boxRow)
                    for (b in boxes) b.setText("")
                    boxes.firstOrNull()?.requestFocus()
                },
                onCancel = { busy = false },
            )
        }

        for (i in 0 until 6) {
            val box = EditText(ctx).apply {
                gravity = Gravity.CENTER
                textSize = 16f
                typeface = Theme.font(ctx, FontWeight.REGULAR)
                setTextColor(Theme.TEXT_PRIMARY)
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(6))
                if (i == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setAutofillHints("smsOTPCode")
                }
                background = Theme.roundRect(ctx, Theme.WHITE, 0f, Theme.INPUT_BORDER, 1f)
                val sz = Theme.dp(ctx, 40f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    if (i > 0) marginStart = Theme.dp(ctx, 8f)
                }
                setOnFocusChangeListener { _, hasFocus ->
                    background = Theme.roundRect(
                        ctx,
                        Theme.WHITE,
                        0f,
                        if (hasFocus) Theme.PURPLE else Theme.INPUT_BORDER,
                        if (hasFocus) 1.5f else 1f,
                    )
                }
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && text.isEmpty() && i > 0) {
                        boxes[i - 1].requestFocus()
                        boxes[i - 1].setText("")
                        true
                    } else false
                }
            }
            box.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val str = s?.toString().orEmpty()
                    if (str.length > 1) {
                        // Support paste of full 6-digit OTP
                        val digits = str.filter { it in '0'..'9' }.take(6)
                        for (k in 0 until 6) {
                            boxes[k].setText(if (k < digits.length) digits[k].toString() else "")
                        }
                        if (digits.length == 6) submitOtp(digits)
                        return
                    }
                    if (str.length == 1) {
                        Anim.pop(box, 0.90f)
                        if (i < 5) boxes[i + 1].requestFocus()
                    }
                    val full = boxes.joinToString("") { it.text.toString() }
                    if (full.length == 6) submitOtp(full)
                }
            })
            boxes.add(box)
            boxRow.addView(box)
        }
        center.addView(boxRow)
        center.addView(Ui.spacer(ctx, 24f))

        val infoRow = Ui.hBox(ctx, Gravity.CENTER).apply {
            addView(timerBadge)
            addView(statusText)
        }
        center.addView(infoRow)
        center.addView(errText)

        timerBadge.setOnClickListener {
            if (secondsLeft > 0 || busy) return@setOnClickListener
            busy = true
            statusText.text = "Resending OTP..."
            launchWithLoader(
                work = { app.auth.requestOtp(msisdn) },
                onSuccess = {
                    busy = false
                    secondsLeft = 120
                    statusText.text = "Enter the 6 digits code to verify login"
                    startTimer(timerBadge, statusText)
                },
                onError = { err ->
                    busy = false
                    errText.text = err.message ?: "Failed to resend OTP"
                    errText.visibility = View.VISIBLE
                },
                onCancel = {
                    busy = false
                    statusText.text = "Enter the 6 digits code to verify login"
                },
            )
        }

        root.addView(center)
        boxes.firstOrNull()?.requestFocus()
        startTimer(timerBadge, statusText)
        registerSmsAutoFillIfGranted(boxes) { code -> submitOtp(code) }
        return root
    }

    /** Silently listens for Ncell OTP SMS only if RECEIVE_SMS is already granted (zero permission popups). */
    private fun registerSmsAutoFillIfGranted(boxes: List<EditText>, onOtp: (String) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) return
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (busy || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
                val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
                val sender = msgs.firstOrNull()?.originatingAddress.orEmpty()
                val body = msgs.joinToString("") { it.messageBody.orEmpty() }
                val fromNcell = sender.contains("ncell", ignoreCase = true) ||
                    body.contains("ncell", ignoreCase = true) ||
                    body.contains("otp", ignoreCase = true) ||
                    body.contains("verification", ignoreCase = true)
                if (!fromNcell) return
                val code = OTP_REGEX.find(body)?.groupValues?.getOrNull(1) ?: return
                for (k in 0 until 6) {
                    boxes[k].setText(code[k].toString())
                }
                onOtp(code)
            }
        }
        val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(rx, filter)
            }
            smsReceiver = rx
        } catch (_: Throwable) {
        }
    }

    private fun startTimer(timerBadge: TextView, statusText: TextView) {
        tickRunnable?.let { Async.removeCallbacks(it) }
        fun tick() {
            if (secondsLeft > 0) {
                timerBadge.text = secondsLeft.toString()
                secondsLeft--
                tickRunnable = Async.postMain(1000L) { tick() }
            } else {
                timerBadge.text = "↻"
                statusText.text = "Tap circle to resend OTP to $msisdn"
            }
        }
        tick()
    }

    override fun onDestroy() {
        tickRunnable?.let { Async.removeCallbacks(it) }
        smsReceiver?.let {
            try {
                ctx.unregisterReceiver(it)
            } catch (_: Throwable) {
            }
            smsReceiver = null
        }
        super.onDestroy()
    }

    companion object {
        private val OTP_REGEX = Regex("(?<!\\d)(\\d{6})(?!\\d)")
    }
}

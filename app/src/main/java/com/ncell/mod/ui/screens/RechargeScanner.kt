@file:Suppress("DEPRECATION")

package com.ncell.mod.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.Camera
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.ncell.mod.core.Async
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import kotlin.math.max
import kotlin.math.roundToInt

/** A single preview frame is read only after the user taps Scan. No image file is created. */
class RechargeScanner : Activity(), SurfaceHolder.Callback {
    private lateinit var preview: SurfaceView
    private lateinit var viewport: FrameLayout
    private lateinit var guide: View
    private lateinit var action: TextView
    private lateinit var status: TextView
    private var camera: Camera? = null
    private var rotation = 0
    private var previewSize: Camera.Size? = null
    private var reading: Async.CancelHandle? = null
    private var resumed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val ctx = this
        val body = Ui.vBox(ctx).apply {
            fitsSystemWindows = true
            setBackgroundColor(Theme.WHITE)
            addView(Ui.topBar(ctx, "Scan recharge card", { finish() }))
        }
        preview = SurfaceView(ctx)
        guide = View(ctx).apply {
            background = Theme.roundRect(ctx, Color.TRANSPARENT, 8f, Theme.WHITE, 2f)
        }
        viewport = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(guide, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
        }
        body.addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        val pad = Theme.dp(ctx, 16f)
        status = Ui.tv(ctx, "Center the 16 printed digits inside the frame.", 14f, Theme.TEXT_SECONDARY).apply {
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        body.addView(status, LinearLayout.LayoutParams(-1, -2))
        action = Ui.primaryButton(ctx, "Scan PIN") { capture() }
        action.isEnabled = false
        body.addView(action, LinearLayout.LayoutParams(-1, Theme.dp(ctx, 48f)).apply {
            setMargins(pad, 0, pad, pad)
        })
        setContentView(body)
        preview.holder.addCallback(this)
        viewport.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        if (!allowed() && state == null) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    private fun allowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == 1) {
            if (allowed()) openCamera() else unavailable()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        openCamera()
    }

    override fun onPause() {
        resumed = false
        release()
        super.onPause()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = openCamera()
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = release()

    private fun unavailable() {
        release()
        Ui.toast(this, "Camera unavailable. Enter the PIN manually.")
        finish()
    }

    private fun release() {
        reading?.cancel()
        reading = null
        action.isEnabled = false
        previewSize = null
        camera?.release()
        camera = null
    }

    private fun openCamera() {
        if (!resumed || isFinishing || !allowed() || camera != null || !preview.holder.surface.isValid) return
        try {
            val info = Camera.CameraInfo()
            val id = (0 until Camera.getNumberOfCameras()).firstOrNull {
                Camera.getCameraInfo(it, info)
                info.facing == Camera.CameraInfo.CAMERA_FACING_BACK
            } ?: return unavailable()
            val device = Camera.open(id)
            camera = device
            rotation = (info.orientation - windowManager.defaultDisplay.rotation * 90 + 360) % 360
            device.setDisplayOrientation(rotation)
            val params = device.parameters
            val sizes = params.supportedPreviewSizes
            val best = sizes.filter { it.width <= 1920 && it.height <= 1080 }.maxByOrNull { it.width * it.height }
                ?: sizes.minBy { it.width * it.height }
            params.setPreviewSize(best.width, best.height)
            params.previewFormat = ImageFormat.NV21
            if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in params.supportedFocusModes) {
                params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            }
            device.parameters = params
            device.setPreviewDisplay(preview.holder)
            device.setErrorCallback { _, source -> if (source === camera) unavailable() }
            device.startPreview()
            previewSize = device.parameters.previewSize
            fitPreview()
            action.isEnabled = true
        } catch (_: Exception) {
            unavailable()
        }
    }

    private fun fitPreview() {
        if (viewport.width == 0 || viewport.height == 0) return
        val size = previewSize ?: return
        val w = if (rotation % 180 == 0) size.width else size.height
        val h = if (rotation % 180 == 0) size.height else size.width
        val scale = max(viewport.width.toFloat() / w, viewport.height.toFloat() / h)
        val pw = (w * scale).roundToInt()
        val ph = (h * scale).roundToInt()
        if (preview.layoutParams.width != pw || preview.layoutParams.height != ph) {
            preview.layoutParams = FrameLayout.LayoutParams(pw, ph, Gravity.CENTER)
        }
        val side = minOf(viewport.width * 9 / 10, viewport.height * 5)
        if (guide.layoutParams.width != side) {
            guide.layoutParams = FrameLayout.LayoutParams(side, side / 7, Gravity.CENTER)
        }
    }

    private fun capture() {
        val device = camera ?: return
        if (preview.width == 0 || guide.width < 2) return
        action.isEnabled = false
        try {
            val size = previewSize ?: return
            val span = if (rotation % 180 == 0) size.width else size.height
            val width = (guide.width.toFloat() * span / preview.width).roundToInt().coerceAtMost(span)
            device.setOneShotPreviewCallback { data, source ->
                if (source !== camera) return@setOneShotPreviewCallback
                if (data == null) {
                    action.isEnabled = true
                    return@setOneShotPreviewCallback
                }
                reading = Async.run(
                    work = { PrintedPin.read(data, size.width, size.height, rotation, width) },
                    onSuccess = { digits ->
                        if (digits == null) {
                            status.setText(com.ncell.mod.R.string.pin_scan_retry)
                            action.isEnabled = true
                        } else {
                            setResult(RESULT_OK, Intent().putExtra("digits", digits))
                            finish()
                        }
                    },
                    onError = { unavailable() },
                )
            }
        } catch (_: RuntimeException) {
            unavailable()
        }
    }
}

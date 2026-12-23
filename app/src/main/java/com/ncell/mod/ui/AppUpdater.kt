package com.ncell.mod.ui

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.core.Async
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Ultra-fast, zero-dependency GitHub Releases update checker for ncell-lite.
 * - Uses conditional ETag (`If-None-Match`) so 304 responses cost 0 bytes & 0 rate-limit quota.
 * - Background checks are throttled (6h) and strictly run after first-frame draw.
 * - Manual checks bypass throttle and report up-to-date or available updates cleanly.
 */
object AppUpdater {
    private const val REPO = "rohityadav-sas/ncell-lite"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val RELEASES_URL = "https://github.com/$REPO/releases/latest"
    private const val PREFS_NAME = "ncell_mod_prefs"
    private const val KEY_ETAG = "upd_etag"
    private const val KEY_CHECKED_AT = "upd_checked_at"
    private const val KEY_CACHED_JSON = "upd_cached_json"
    private const val KEY_DISMISSED_TAG = "upd_dismissed_tag"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 6_000

    data class ReleaseInfo(
        val tag: String,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkBytes: Long,
        val htmlUrl: String,
    ) {
        val displayVersion: String
            get() = if (tag.startsWith("v", ignoreCase = true)) tag else "v$tag"

        val formattedSize: String
            get() = when {
                apkBytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", apkBytes / (1024.0 * 1024.0))
                apkBytes >= 1024L -> "${(apkBytes + 512L) / 1024L} KB"
                else -> ""
            }
    }

    sealed class CheckResult {
        data class UpdateAvailable(val release: ReleaseInfo, val currentVersion: String) : CheckResult()
        data class UpToDate(val currentVersion: String, val latestTag: String) : CheckResult()
        data class Failed(val message: String) : CheckResult()
    }

    fun currentVersion(ctx: Context): String = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty().ifEmpty { "1.0.0" }
    } catch (_: Throwable) {
        "1.0.0"
    }

    fun currentDisplayVersion(ctx: Context): String {
        val v = currentVersion(ctx)
        return if (v.startsWith("v", ignoreCase = true)) v else "v$v"
    }

    /** Returns cached update info synchronously (0ms, no network) if newer than installed version. */
    fun cachedAvailableUpdate(ctx: Context): ReleaseInfo? {
        val cached = readCachedRelease(ctx) ?: return null
        return if (isNewer(cached.tag, currentVersion(ctx))) cached else null
    }

    fun isDismissed(ctx: Context, tag: String): Boolean =
        prefs(ctx).getString(KEY_DISMISSED_TAG, null)?.equals(tag, ignoreCase = true) == true

    fun dismissTag(ctx: Context, tag: String) {
        prefs(ctx).edit().putString(KEY_DISMISSED_TAG, tag).apply()
    }

    fun isNewer(remoteTag: String, currentVersion: String): Boolean =
        compareSemver(remoteTag, currentVersion) > 0

    internal fun compareSemver(a: String, b: String): Int {
        fun parts(raw: String): List<Int> {
            val clean = raw.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-').substringBefore('+')
            return clean.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        }
        val pa = parts(a)
        val pb = parts(b)
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /**
     * Checks GitHub Releases on a background thread.
     * When [force] is false, returns cached data immediately if checked within 6 hours.
     */
    fun check(ctx: Context, force: Boolean = false, onResult: (CheckResult) -> Unit) {
        val appCtx = ctx.applicationContext
        val cur = currentVersion(appCtx)
        val p = prefs(appCtx)
        val now = System.currentTimeMillis()
        val lastChecked = p.getLong(KEY_CHECKED_AT, 0L)
        val cached = readCachedRelease(appCtx)

        if (!force && cached != null && (now - lastChecked) in 0L until CHECK_INTERVAL_MS) {
            val res = if (isNewer(cached.tag, cur)) {
                CheckResult.UpdateAvailable(cached, cur)
            } else {
                CheckResult.UpToDate(cur, cached.tag)
            }
            onResult(res)
            return
        }

        Async.run(
            work = { fetchLatest(appCtx, cur, cached) },
            onSuccess = { onResult(it) },
            onError = { t -> onResult(CheckResult.Failed(t.message ?: "Could not check for updates")) },
        )
    }

    private fun fetchLatest(ctx: Context, currentVer: String, cached: ReleaseInfo?): CheckResult {
        val p = prefs(ctx)
        val etag = p.getString(KEY_ETAG, null).orEmpty()
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ncell-lite/$currentVer")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (etag.isNotEmpty() && cached != null) {
                setRequestProperty("If-None-Match", etag)
            }
        }
        try {
            val status = conn.responseCode
            val now = System.currentTimeMillis()
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) {
                p.edit().putLong(KEY_CHECKED_AT, now).apply()
                return if (isNewer(cached.tag, currentVer)) {
                    CheckResult.UpdateAvailable(cached, currentVer)
                } else {
                    CheckResult.UpToDate(currentVer, cached.tag)
                }
            }
            if (status !in 200..299) {
                return CheckResult.Failed(
                    if (status == 403 || status == 429) "GitHub rate limit reached. Try again later."
                    else "Update check failed (HTTP $status)",
                )
            }
            val raw = conn.inputStream.use { stream ->
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).readText()
            }
            val json = JSONObject(raw)
            val info = parseRelease(json)
                ?: return CheckResult.Failed("Invalid release data from GitHub")
            val newEtag = conn.getHeaderField("ETag")?.trim().orEmpty()
            p.edit().apply {
                putLong(KEY_CHECKED_AT, now)
                putString(KEY_CACHED_JSON, serializeRelease(info).toString())
                if (newEtag.isNotEmpty()) putString(KEY_ETAG, newEtag)
            }.apply()

            return if (isNewer(info.tag, currentVer)) {
                CheckResult.UpdateAvailable(info, currentVer)
            } else {
                CheckResult.UpToDate(currentVer, info.tag)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseRelease(json: JSONObject): ReleaseInfo? {
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val title = json.optString("name").trim().ifEmpty { tag }
        val body = json.optString("body").trim()
        val htmlUrl = json.optString("html_url").trim().ifEmpty { RELEASES_URL }
        var apkUrl = ""
        var apkName = ""
        var apkBytes = 0L
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name").trim()
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkName = name
                    apkUrl = a.optString("browser_download_url").trim()
                    apkBytes = a.optLong("size", 0L)
                    break
                }
            }
        }
        return ReleaseInfo(
            tag = tag,
            title = title,
            notes = body,
            apkUrl = apkUrl.ifEmpty { htmlUrl },
            apkName = apkName,
            apkBytes = apkBytes,
            htmlUrl = htmlUrl,
        )
    }

    private fun serializeRelease(info: ReleaseInfo): JSONObject = JSONObject().apply {
        put("tag", info.tag)
        put("title", info.title)
        put("notes", info.notes)
        put("apkUrl", info.apkUrl)
        put("apkName", info.apkName)
        put("apkBytes", info.apkBytes)
        put("htmlUrl", info.htmlUrl)
    }

    private fun readCachedRelease(ctx: Context): ReleaseInfo? {
        val raw = prefs(ctx).getString(KEY_CACHED_JSON, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val tag = obj.optString("tag").trim()
            if (tag.isEmpty()) return null
            ReleaseInfo(
                tag = tag,
                title = obj.optString("title", tag),
                notes = obj.optString("notes", ""),
                apkUrl = obj.optString("apkUrl", RELEASES_URL),
                apkName = obj.optString("apkName", ""),
                apkBytes = obj.optLong("apkBytes", 0L),
                htmlUrl = obj.optString("htmlUrl", RELEASES_URL),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Extracts clean, human-readable bullet lines from GitHub Markdown release notes. */
    private fun parseHighlightBullets(markdown: String): List<String> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<String>(6)
        var inCodeBlock = false
        for (rawLine in markdown.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                continue
            }
            if (inCodeBlock || line.isEmpty() || line.startsWith("#") || line.startsWith(">")) continue
            val stripped = when {
                line.startsWith("- ") -> line.substring(2)
                line.startsWith("* ") -> line.substring(2)
                line.startsWith("• ") -> line.substring(2)
                else -> continue
            }
                .replace("**", "")
                .replace("`", "")
                .trim()
            if (stripped.isNotEmpty()) {
                out.add(stripped)
                if (out.size >= 6) break
            }
        }
        return out
    }

    /** Clean, Ncell-themed Update Available bottom sheet. */
    fun showUpdateSheet(app: AppNavigator, info: ReleaseInfo, onLater: (() -> Unit)? = null) {
        val ctx = app.ctx
        val curVer = currentDisplayVersion(ctx)
        val bullets = parseHighlightBullets(info.notes)

        app.showBottomSheet("App Update") { dismiss ->
            val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
            val wrap = Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 10f), hp, Theme.dp(ctx, 20f))

                // Layered Ncell purple download emblem
                val outerSz = Theme.dp(ctx, 64f)
                val innerSz = Theme.dp(ctx, 44f)
                val emblem = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(outerSz, outerSz)
                    background = Theme.circle(ctx, Theme.LAVENDER_BG)
                    addView(
                        FrameLayout(ctx).apply {
                            background = Theme.circle(ctx, Theme.PURPLE)
                            val isz = Theme.dp(ctx, 22f)
                            addView(
                                DownloadArrowGraphic(ctx, Theme.WHITE),
                                FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                            )
                        },
                        FrameLayout.LayoutParams(innerSz, innerSz, Gravity.CENTER),
                    )
                }
                addView(emblem)
                Anim.pop(emblem, 0.72f)
                addView(Ui.spacer(ctx, 14f))

                addView(
                    Ui.tv(ctx, "Update Available", 19f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
                addView(Ui.spacer(ctx, 10f))

                // Version transition chips: v1.0.0 -> [v1.1.0] [292 KB]
                val verRow = Ui.hBox(ctx, Gravity.CENTER).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    addView(
                        Ui.tv(ctx, curVer, 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                            background = Theme.roundRect(ctx, 0xFFF2F2F6.toInt(), 8f)
                            setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f))
                        },
                    )
                    addView(Ui.tv(ctx, "  →  ", 13f, Theme.TEXT_MUTED, weight = FontWeight.MEDIUM))
                    addView(
                        Ui.tv(ctx, info.displayVersion, 12.5f, Theme.PURPLE, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                            background = Theme.roundRect(ctx, Theme.LAVENDER_BG, 8f, 0xFFD9C2F2.toInt(), 1f)
                            setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f))
                        },
                    )
                    if (info.formattedSize.isNotEmpty()) {
                        addView(Ui.spacer(ctx, wDp = 7f))
                        addView(
                            Ui.tv(ctx, info.formattedSize, 12f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                                background = Theme.roundRect(ctx, Theme.WHITE, 8f, Theme.DIVIDER, 1f)
                                setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3.5f))
                            },
                        )
                    }
                }
                addView(verRow)
                addView(Ui.spacer(ctx, 16f))

                if (bullets.isNotEmpty()) {
                    val notesCard = Ui.vBox(ctx).apply {
                        background = Theme.roundRect(ctx, 0xFFFAF7FD.toInt(), 14f, 0xFFE9DCF7.toInt(), 1f)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 14f), Theme.dp(ctx, 16f), Theme.dp(ctx, 14f))
                        addView(Ui.tv(ctx, "What's New", 13.5f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                        addView(Ui.spacer(ctx, 8f))
                        for ((i, line) in bullets.withIndex()) {
                            if (i > 0) addView(Ui.spacer(ctx, 6f))
                            addView(
                                Ui.hBox(ctx, Gravity.TOP).apply {
                                    addView(
                                        View(ctx).apply {
                                            val dot = Theme.dp(ctx, 5f)
                                            layoutParams = LinearLayout.LayoutParams(dot, dot).apply {
                                                topMargin = Theme.dp(ctx, 6.5f)
                                                marginEnd = Theme.dp(ctx, 9f)
                                            }
                                            background = Theme.circle(ctx, Theme.PURPLE_LIGHT)
                                        },
                                    )
                                    addView(
                                        Ui.tv(ctx, line, 13f, Theme.TEXT_PRIMARY).apply {
                                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                            setLineSpacing(Theme.dpF(ctx, 1.5f), 1f)
                                        },
                                    )
                                },
                            )
                        }
                    }
                    addView(notesCard)
                    addView(Ui.spacer(ctx, 18f))
                }

                // Balanced action buttons: Later | Download APK
                val btnRow = Ui.hBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    val laterBtn = Ui.tv(ctx, "Later", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 12f, Theme.DIVIDER, 1f))
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 0.78f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener {
                            dismissTag(ctx, info.tag)
                            dismiss()
                            onLater?.invoke()
                        }
                    }
                    val dlBtn = Ui.primaryButton(ctx, "Download APK", Theme.PURPLE, 12f, 46f) {
                        dismiss()
                        openUrl(ctx, info.apkUrl)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1.22f)
                    }
                    addView(laterBtn)
                    addView(Ui.spacer(ctx, wDp = 10f))
                    addView(dlBtn)
                }
                addView(btnRow)

                if (info.htmlUrl != info.apkUrl) {
                    addView(Ui.spacer(ctx, 12f))
                    addView(
                        Ui.tv(ctx, "View release on GitHub", 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                            gravity = Gravity.CENTER
                            setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 4f), Theme.dp(ctx, 12f), Theme.dp(ctx, 4f))
                            isClickable = true
                            setOnClickListener {
                                dismiss()
                                openUrl(ctx, info.htmlUrl)
                            }
                        },
                    )
                }
            }
            scroll.addView(wrap)
            scroll
        }
    }

    private fun openUrl(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            Ui.toast(ctx, "Could not open browser")
        }
    }

    /** Crisp pure-Kotlin download icon for the update banner & sheet. */
    fun createIconView(ctx: Context, tint: Int): View = DownloadArrowGraphic(ctx, tint)

    private class DownloadArrowGraphic(ctx: Context, tint: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height) / 24f
            if (s <= 0f) return
            canvas.save()
            canvas.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
            canvas.scale(s, s)
            paint.strokeWidth = 2.1f
            // Down arrow shaft + head
            canvas.drawLine(12f, 4f, 12f, 15.5f, paint)
            path.reset()
            path.moveTo(7.5f, 11.5f)
            path.lineTo(12f, 16f)
            path.lineTo(16.5f, 11.5f)
            canvas.drawPath(path, paint)
            // Tray base
            path.reset()
            path.moveTo(5f, 19.5f)
            path.lineTo(19f, 19.5f)
            canvas.drawPath(path, paint)
            canvas.restore()
        }
    }
}

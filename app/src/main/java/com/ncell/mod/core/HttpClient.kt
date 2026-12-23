package com.ncell.mod.core

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

data class HttpResult(
    val status: Int,
    val json: JSONObject,
)

object HttpClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 25_000

    fun requestJson(
        method: String,
        url: String,
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
        jsonBody: JSONObject? = null,
        formBody: String? = null,
    ): HttpResult {
        if (Thread.currentThread().isInterrupted) {
            throw NcellException.Network("Request cancelled")
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json")
            if (!token.isNullOrEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            for ((k, v) in headers) {
                setRequestProperty(k, v)
            }
        }

        val clearAbort = Async.registerAbortHook {
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
        }

        try {
            if (formBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                val bytes = formBody.toByteArray(StandardCharsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            } else if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = jsonBody.toString().toByteArray(StandardCharsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val status = conn.responseCode
            val stream: InputStream? = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { readAll(it) } ?: ""
            if (text.isBlank()) {
                if (status in 200..299) return HttpResult(status, JSONObject())
                throw NcellException.Api(status, "HTTP$status", null)
            }
            val trimmed = text.trim()
            val parsed = try {
                if (trimmed.startsWith("[")) {
                    JSONObject().put("items", org.json.JSONArray(trimmed))
                } else {
                    JSONObject(trimmed)
                }
            } catch (_: Throwable) {
                if (status in 200..299) throw NcellException.InvalidResponse()
                throw NcellException.Api(status, "HTTP$status", null)
            }
            return HttpResult(status, parsed)
        } catch (e: NcellException) {
            throw e
        } catch (t: Throwable) {
            throw NcellException.Network(friendlyNetworkError(t), t)
        } finally {
            clearAbort()
            conn.disconnect()
        }
    }

    private fun friendlyNetworkError(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "Request timed out. Please try again."
        is java.net.UnknownHostException -> "No internet connection. Please check your network."
        is java.net.ConnectException -> "Unable to reach Ncell servers. Please try again."
        is javax.net.ssl.SSLException -> "Secure connection interrupted. Please try again."
        else -> {
            val raw = t.message?.trim().orEmpty()
            when {
                raw.contains("timeout", ignoreCase = true) -> "Request timed out. Please try again."
                raw.contains("unable to resolve host", ignoreCase = true) -> "No internet connection. Please check your network."
                raw.contains("failed to connect", ignoreCase = true) -> "Unable to reach Ncell servers. Please try again."
                raw.contains("cancelled", ignoreCase = true) || raw.contains("closed", ignoreCase = true) -> "Connection interrupted. Please try again."
                raw.isNotEmpty() && raw.length <= 80 -> raw
                else -> "Network error. Please check your connection."
            }
        }
    }

    private fun readAll(stream: InputStream): String {
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            val buf = CharArray(4096)
            while (true) {
                val n = reader.read(buf)
                if (n <= 0) break
                sb.append(buf, 0, n)
            }
        }
        return sb.toString()
    }
}

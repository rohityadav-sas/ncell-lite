package com.ncell.mod.api

import android.os.Build
import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.HttpClient
import com.ncell.mod.core.HttpResult
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.NepalTime
import org.json.JSONObject
import java.util.UUID

object NcellClient {
    const val BASE_URL = "https://sca.ncell.com.np/adl/et/telco/selfcare/ncell/api"
    const val LOYALTY_BASE_URL = "https://loyalty.ncell.com.np"
    const val APP_VERSION = "8.4.0.0"
    const val LOYALTY_CLIENT_ID = "3f557520-f864-04a5-819e-13bc236cd68d"
    const val GAME_CLIENT_ID = "47c0b8f2-1766-c12a-5c88-519e40af83b4"
    const val GAME_BASE_URL = "https://sajeeb.com.np/ncellapp/checkin"

    private val deviceModel: String = Build.MODEL?.trim().orEmpty().ifEmpty { "Android" }

    fun requestHeader(msisdn: String, action: String, deviceId: String = ""): JSONObject = JSONObject().apply {
        put("requestId", UUID.randomUUID().toString())
        put("timestamp", NepalTime.nowUtcIsoMillis())
        put("channel", "sca")
        put("deviceType", "android")
        put("deviceModel", deviceModel)
        put("networkType", "WIFI")
        put("clientip", "N/A")
        put("action", action)
        put("msisdn", msisdn)
        put("location", "N/A")
        put("primaryMsisdn", msisdn)
        put("languageCode", "1")
        put("appVersion", APP_VERSION)
        if (deviceId.isNotEmpty()) put("deviceId", deviceId)
    }

    fun requestHeader(acc: AccountSession, action: String): JSONObject =
        requestHeader(acc.msisdn, action, acc.deviceId)

    /** Request body with the standard header; [configure] adds endpoint fields. */
    fun body(
        acc: AccountSession,
        action: String,
        configure: JSONObject.() -> Unit = {},
    ): JSONObject = JSONObject().apply {
        configure()
        put("requestHeader", requestHeader(acc, action))
    }

    fun postRaw(path: String, body: JSONObject, token: String? = null): HttpResult {
        return HttpClient.requestJson(
            method = "POST",
            url = "$BASE_URL$path",
            token = token,
            jsonBody = body,
        )
    }

    fun getRaw(path: String, token: String? = null): HttpResult {
        return HttpClient.requestJson(
            method = "GET",
            url = "$BASE_URL$path",
            token = token,
        )
    }

    fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val res = postRaw(path, body, token)
        val header = res.json.optJSONObject("responseHeader")
        val codeStr = header?.opt("responseCode")?.toString()
        if (res.status !in 200..299 || codeStr != "200") {
            throw buildApiError(res.status, res.json)
        }
        return res.json
    }

    fun postAccepting(
        path: String,
        body: JSONObject,
        token: String? = null,
        allowNullCode: Boolean = false,
    ): JSONObject {
        val res = postRaw(path, body, token)
        val header = res.json.optJSONObject("responseHeader")
        val rawCode = header?.opt("responseCode")
        val codeStr = if (rawCode == null || rawCode === JSONObject.NULL) null else rawCode.toString()
        val ok = codeStr == "200" || codeStr == "00" || codeStr == "0" || (allowNullCode && codeStr == null)
        if (res.status !in 200..299 || !ok) {
            throw buildApiError(res.status, res.json)
        }
        return res.json
    }

    fun buildApiError(status: Int, value: JSONObject): NcellException.Api {
        val header = value.optJSONObject("responseHeader")
        val detail = header?.optString("responseDescDisplay")?.trim().orEmpty()
        val isDetailCode = detail.length in 6..12 &&
            detail.substring(0, detail.length - 4).all { it in 'A'..'Z' } &&
            detail.substring(detail.length - 4).all { it in '0'..'9' }
        val rawCode = header?.opt("responseCode")?.let {
            if (it === JSONObject.NULL) "" else it.toString().trim()
        }.orEmpty()
        val code = when {
            isDetailCode -> detail
            rawCode.isNotEmpty() && rawCode.length <= 32 && rawCode.all { it.isLetterOrDigit() } -> rawCode
            else -> "HTTP$status"
        }
        return NcellException.Api(status, code, value)
    }
}

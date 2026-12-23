package com.ncell.mod.api

import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.Crypto
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.NepalTime
import org.json.JSONArray
import org.json.JSONObject

object HistoryApi {

    fun rechargeItems(resp: JSONObject): JSONArray =
        resp.optJSONArray("queryRechargeLogResponse")
            ?: resp.optJSONArray("historyList")
            ?: resp.optJSONObject("queryRechargeLogResponse")?.optJSONArray("rechargeLogList")
            ?: resp.optJSONArray("rechargeLogList")
            ?: resp.optJSONArray("rechargeHistoryList")
            ?: resp.optJSONArray("rechargeHistory")
            ?: resp.optJSONArray("data")
            ?: JSONArray()

    fun subscriberIdentity(profile: JSONObject): Pair<String, String> {
        val detail = profile.optJSONObject("subscriberDetail") ?: throw NcellException.InvalidResponse()
        val subId = detail.optString("subscriberId").trim()
        val sigId = detail.optString("signatureId").trim()
        if (subId.isEmpty() || sigId.isEmpty()) throw NcellException.InvalidResponse()
        return subId to sigId
    }

    fun usageSummary(acc: AccountSession, subId: String, signatureId: String, days: Int = 7): JSONObject {
        val bounds = NepalTime.dateBounds(days)
        val header = NcellClient.requestHeader(acc.msisdn, "CONSENT").apply {
            put("deviceId", acc.deviceId)
        }
        val body = JSONObject().apply {
            put("transactionSummaryRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("subId", subId)
                put("action", "TRAN")
                put("dateRange", JSONObject().apply {
                    put("from", bounds.fromIso)
                    put("to", bounds.toIso)
                })
                put("transactionType", "USAGE")
                put("timeZone", NepalTime.ZONE_ID)
                put("signatureId", signatureId)
            })
            put("requestHeader", header)
        }
        val resp = NcellClient.post("/v4.0/accountmgt/transaction/history/summary", body, acc.accessToken)
        return resp.optJSONObject("transactionSummaryResponse") ?: throw NcellException.InvalidResponse()
    }

    fun cdrRequestOtp(acc: AccountSession, subId: String) {
        val header = NcellClient.requestHeader(acc.msisdn, "TRANSACTION").apply {
            put("deviceId", acc.deviceId)
        }
        val body = JSONObject().apply {
            put("generateOTPRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("subId", subId)
                put("action", "TRAN")
            })
            put("requestHeader", header)
        }
        val res = NcellClient.postRaw("/v1.0/accountmgt/otp/generate", body, acc.accessToken)
        if (res.status !in 200..299) throw NcellClient.buildApiError(res.status, res.json)
    }

    fun cdrValidateOtp(acc: AccountSession, subId: String, otp: String): JSONObject {
        val header = NcellClient.requestHeader(acc.msisdn, "TRANSACTION").apply {
            put("deviceId", acc.deviceId)
        }
        val body = JSONObject().apply {
            put("validateOTPRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("subId", subId)
                put("action", "TRAN")
                put("otp", Crypto.encryptOtp(otp.trim()))
            })
            put("requestHeader", header)
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/otp/validate", body, acc.accessToken, true)
    }

    fun cdrDetails(
        acc: AccountSession,
        subId: String,
        days: Int = 7,
        pageOffset: Int = 1,
        range: Int = 50,
    ): JSONObject {
        val bounds = NepalTime.dateBounds(days)
        val start = ((pageOffset - 1).coerceAtLeast(0) * range) + 1
        val header = NcellClient.requestHeader(acc.msisdn, "CONSENT").apply {
            put("deviceId", acc.deviceId)
        }
        val v2Body = JSONObject().apply {
            put("transactionDetailRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("subId", subId)
                put("action", "TRAN")
                put("dateRange", JSONObject().apply {
                    put("from", bounds.fromIso)
                    put("to", bounds.toIso)
                })
                put("transactionType", "USAGE")
                put("pagination", JSONObject().apply {
                    put("range", range)
                    put("start", start)
                    put("pageOffSet", pageOffset)
                    put("totalRecords", 0)
                    put("originalTotalRecords", 0)
                })
                put("timeZone", NepalTime.ZONE_ID)
            })
            put("requestHeader", header)
        }
        return try {
            NcellClient.postAccepting("/v2.0/accountmgt/transaction/history/detail", v2Body, acc.accessToken, false)
        } catch (e: NcellException.Api) {
            if (e.code == "LGN2001" || e.code == "ACM2010") throw e
            activityDetails(acc, subId, days)
        }
    }

    fun activityDetails(acc: AccountSession, subId: String, days: Int): JSONObject {
        val bounds = NepalTime.dateBounds(days)
        val v3Header = NcellClient.requestHeader(acc.msisdn, "CONSENT").apply {
            put("deviceId", acc.deviceId)
        }
        val v3Body = JSONObject().apply {
            put("transactionDetailRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("subId", subId)
                put("action", "TRAN")
                put("dateRange", JSONObject().apply {
                    put("from", bounds.fromIso)
                    put("to", bounds.toIso)
                })
                put("transactionType", "ACTIVITY")
                put("activityCategory", "ALL")
                put("timeZone", NepalTime.ZONE_ID)
            })
            put("requestHeader", v3Header)
        }
        return NcellClient.postAccepting("/v3.0/accountmgt/transaction/history/detail", v3Body, acc.accessToken, true)
    }

    fun missedCalls(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "MISSED_CALL"))
        }
        val resp = NcellClient.post("/v1.0/subscribermgt/missed-calls/details/query", body, acc.accessToken)
        return resp.optJSONObject("missedCallsDetailResponse") ?: throw NcellException.InvalidResponse()
    }

    fun packHistory(acc: AccountSession, days: Int = 30, page: Int = 1, pageSize: Int = 30): JSONObject {
        val bounds = NepalTime.dateBounds(days)
        val body = JSONObject().apply {
            put("productSubscriptionHistoryRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("pageNumber", page)
                put("startDate", bounds.startDate)
                put("endDate", bounds.endDate)
                put("category", JSONObject.NULL)
                put("pageSize", pageSize)
            })
            put("msisdn", acc.msisdn)
            put("requestHeader", NcellClient.requestHeader(acc, "HISTORY"))
        }
        return NcellClient.postAccepting("/v1.0/billingmgt/subscription/history", body, acc.accessToken, false)
    }

    fun rechargeHistory(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("queryRechargeLogRequest", JSONObject().apply { put("msisdn", acc.msisdn) })
            put("requestHeader", NcellClient.requestHeader(acc, "RECHARGE_LOG_ACTION"))
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/history/recharge", body, acc.accessToken, false)
    }

    fun transferHistory(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("balanceTransferHistoryRequest", JSONObject().apply { put("msisdn", acc.msisdn) })
            put("requestHeader", NcellClient.requestHeader(acc, "BALANCE_TRANSFER"))
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/history/balance-transfer", body, acc.accessToken, false)
    }
}

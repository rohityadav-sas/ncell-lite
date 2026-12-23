package com.ncell.mod.api

import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.Crypto
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.PhoneNumber
import org.json.JSONObject

object CommerceApi {

    fun manualRecharge(acc: AccountSession, targetMsisdn: String, pin: String): JSONObject {
        val target = PhoneNumber.normalize(targetMsisdn)
        val cleanPin = pin.filter { it in '0'..'9' }
        if (cleanPin.length < 12) {
            throw NcellException.InvalidInput("Enter a valid recharge card PIN")
        }
        val header = NcellClient.requestHeader(acc.msisdn, "MANUAL_RECHARGE").apply {
            put("deviceId", acc.deviceId)
        }
        val body = JSONObject().apply {
            put("manualRechargeInfo", JSONObject().apply {
                put("msisdn", target)
                put("deviceId", acc.deviceId)
                put("cardPinNumber", cleanPin)
                put("rechargeMode", "PIN")
            })
            put("requestHeader", header)
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/manual-recharge", body, acc.accessToken, false)
    }

    fun rechargeRates(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "RECHARGE_RATES_ACTION"))
        }
        return NcellClient.postAccepting("/v1.0/paymentmgt/admin/recharge/query-rates", body, acc.accessToken, false)
    }

    fun rechargeQuickAmounts(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "RECHARGE_RATES_ACTION"))
        }
        return NcellClient.post("/v1.0/offermgt/recharge-quick-amount", body, acc.accessToken)
    }

    fun paymentGateways(acc: AccountSession): JSONObject {
        val body = JSONObject().put("requestHeader", NcellClient.requestHeader(acc, "LINK_ACCOUNT_ACTION"))
        return NcellClient.postAccepting("/v1.0/paymentmgt/payment-gateway-details", body, acc.accessToken, true)
    }

    private val paymentSequence = java.util.concurrent.atomic.AtomicLong()

    fun newPaymentReference() = "1${System.currentTimeMillis()}${paymentSequence.getAndIncrement()}"

    fun initiateOnlineRecharge(acc: AccountSession, target: String, gateway: String, amount: Int, reference: String): JSONObject {
        require(amount > 0 && gateway.isNotBlank())
        val number = PhoneNumber.normalize(target)
        val body = JSONObject().apply {
            put("transactionId", reference)
            put("paymentGatewayIdentifier", gateway)
            put("rechargeTo", number)
            put("description", "Recharge Action for $number")
            put("amount", amount.toString())
            put("requestHeader", NcellClient.requestHeader(acc, "ONLINE_PAYMENT_INITIATE"))
        }
        return NcellClient.postAccepting("/v1.0/paymentmgt/online-payment/initiate", body, acc.accessToken, true)
    }

    fun loanOptions(acc: AccountSession, loanType: String): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "CREDIT_LOAN"))
            put("loanType", loanType.uppercase())
        }
        return NcellClient.postAccepting("/v1.0/utilitymgt/apps-util/apply-loan/values", body, acc.accessToken, false)
    }

    fun applyLoan(acc: AccountSession, loanAmount: String, loanCategory: String): JSONObject {
        val isBalance = loanCategory.equals("BALANCE", ignoreCase = true)
        val path = if (isBalance) "/v1.0/accountmgt/apply-loan" else "/v1.0/accountmgt/apply-loan/resource"
        val body = JSONObject().apply {
            if (isBalance) {
                put("creditLoanInfo", JSONObject().apply {
                    put("msisdn", acc.msisdn)
                    put("loanAmount", loanAmount)
                    put("loanCategory", "BALANCE")
                })
            } else {
                put("resourceLoanInfo", JSONObject().apply {
                    put("msisdn", acc.msisdn)
                    put("loanAmount", loanAmount)
                    put("loanCategory", loanCategory.uppercase())
                })
            }
            put("requestHeader", NcellClient.requestHeader(acc, "CREDIT_LOAN"))
        }
        val res = NcellClient.postRaw(path, body, acc.accessToken)
        val header = res.json.optJSONObject("responseHeader")
        val code = header?.opt("responseCode")?.toString()
        val desc = header?.optString("responseDescDisplay")
        val ok = res.status in 200..299 && (code == "200" || code == "00" || desc == "CL1003")
        if (!ok) throw NcellClient.buildApiError(res.status, res.json)
        return res.json
    }

    fun balanceTransfer(
        acc: AccountSession,
        receiver: String,
        amount: String,
        otp: String? = null,
    ): JSONObject {
        val target = PhoneNumber.normalize(receiver)
        val header = NcellClient.requestHeader(acc.msisdn, "BALANCE_TRANSFER").apply {
            put("deviceId", acc.deviceId)
        }
        val encryptedOtp = otp?.takeIf { it.isNotEmpty() }?.let { Crypto.encryptOtp(it) } ?: ""
        val body = JSONObject().apply {
            put("balanceTransferInfo", JSONObject().apply {
                put("sender", acc.msisdn)
                put("receiver", target)
                put("amount", amount.trim())
                put("deviceId", acc.deviceId)
                put("otpDetails", JSONObject().apply {
                    put("otpState", if (otp != null) "OTP_VALIDATE" else "OTP_GENERATE")
                    put("otp", encryptedOtp)
                })
            })
            put("requestHeader", header)
        }
        val resp = NcellClient.postAccepting("/v1.0/accountmgt/balance-transfer", body, acc.accessToken, false)
        val desc = resp.optJSONObject("responseHeader")?.optString("responseDescDisplay")
        if (desc == "BTF2006" || desc == "OTP2002") {
            throw NcellClient.buildApiError(200, resp)
        }
        return resp
    }

    fun requestBalance(acc: AccountSession, requestTo: String, amount: String): JSONObject {
        val target = PhoneNumber.normalize(requestTo)
        val body = JSONObject().apply {
            put("balanceRequest", JSONObject().apply {
                put("requestTo", target)
                put("amount", amount.trim())
            })
            put("requestHeader", NcellClient.requestHeader(acc, "BALANCE_TRANSFER_REQUEST"))
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/request-for-balance", body, acc.accessToken, false)
    }

    fun balanceRequests(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "BALANCE_TRANSFER_REQUEST"))
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/request-for-balance/query", body, acc.accessToken, false)
    }

    fun respondBalanceRequest(acc: AccountSession, requestId: String, accept: Boolean): JSONObject {
        val body = JSONObject().apply {
            put("requestForBalanceCallbackInfo", JSONObject().apply {
                put("requestForBalanceId", requestId)
                put("accept", accept)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "BALANCE_TRANSFER"))
        }
        return NcellClient.postAccepting("/v1.0/accountmgt/request-for-balance/callback", body, acc.accessToken, false)
    }

    fun giftProducts(
        acc: AccountSession,
        giftType: String = "ALL",
        sortType: String? = "ASC",
        sortBy: String = "price",
    ): JSONObject {
        val body = JSONObject().apply {
            put("queryProductsRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("type", giftType)
                put("sortType", sortType ?: JSONObject.NULL)
                put("sortBy", sortBy)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "GIFTING"))
        }
        val resp = NcellClient.post("/v1.0/giftingmgt/query/products", body, acc.accessToken)
        return resp.optJSONObject("queryProductsResponse") ?: throw NcellException.InvalidResponse()
    }

    fun giftPurchase(
        acc: AccountSession,
        productId: String,
        gifteeMsisdn: String,
        gifterName: String,
        message: String? = null,
    ): JSONObject {
        val target = PhoneNumber.normalize(gifteeMsisdn)
        val req = JSONObject().apply {
            put("productId", productId)
            put("gifterMsisdn", acc.msisdn)
            put("gifteeMsisdn", target)
            put("gifterName", gifterName.trim().ifEmpty { acc.msisdn })
            val trimmed = message?.trim().orEmpty()
            if (trimmed.isNotEmpty()) put("message", trimmed)
        }
        val body = JSONObject().apply {
            put("giftPurchaseRequest", req)
            put("requestHeader", NcellClient.requestHeader(acc, "GIFTING"))
        }
        return NcellClient.postAccepting("/v1.0/giftingmgt/gift/purchase", body, acc.accessToken, false)
    }

    fun giftHistory(acc: AccountSession, historyType: String = "purchased", sortType: String = "desc"): JSONObject {
        val body = JSONObject().apply {
            put("queryGiftHistoryRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("type", historyType)
                put("sortType", sortType)
                put("sortBy", "validity")
                put("filterBy", JSONObject.NULL)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "GIFTING"))
        }
        val resp = NcellClient.post("/v1.0/giftingmgt/query/gift/history", body, acc.accessToken)
        return resp.optJSONObject("queryGiftHistoryResponse") ?: throw NcellException.InvalidResponse()
    }

    fun giftVouchers(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("queryReceivedVouchersRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "GIFTING"))
        }
        val resp = NcellClient.postAccepting("/v1.0/giftingmgt/query/received/vouchers", body, acc.accessToken, false)
        return resp.optJSONObject("queryReceivedVouchersResponse") ?: resp
    }

    fun activateVoucher(acc: AccountSession, voucherCode: String): JSONObject {
        val body = JSONObject().apply {
            put("voucherActivateRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("deviceId", acc.deviceId)
                put("voucherCode", voucherCode.trim())
            })
            put("requestHeader", NcellClient.requestHeader(acc, "GIFTING"))
        }
        return NcellClient.postAccepting("/v1.0/giftingmgt/voucher/activate", body, acc.accessToken, false)
    }
}

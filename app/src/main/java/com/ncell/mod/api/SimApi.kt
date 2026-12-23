package com.ncell.mod.api

import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.PhoneNumber
import org.json.JSONArray
import org.json.JSONObject

object SimApi {
    const val PAYG_BLOCK_CODE = "PAYGBLOCK"

    fun subscribedServices(acc: AccountSession): JSONObject {
        val header = NcellClient.requestHeader(acc.msisdn, "MY_SERVICES").apply {
            put("deviceId", acc.deviceId)
        }
        val body = JSONObject().apply {
            put("queryAllProductsRequest", JSONObject().apply {
                put("deviceId", acc.deviceId)
                put("msisdn", acc.msisdn)
                put("languageCode", "1")
            })
            put("requestHeader", header)
        }
        val resp = NcellClient.post("/v1.0/billingmgt/vas/subscribedproducts/query", body, acc.accessToken)
        return resp.optJSONObject("queryAllProductsResponse") ?: throw NcellException.InvalidResponse()
    }

    fun productByCode(acc: AccountSession, code: String): JSONObject {
        val body = JSONObject().apply {
            put("productMgtQueryRequestObject", JSONObject().apply {
                put("productCode", JSONArray().put(code))
            })
            put("requestHeader", NcellClient.requestHeader(acc, "SINGLE_PRODUCT"))
        }
        val resp = NcellClient.post("/v1.0/query/product/display", body, acc.accessToken)
        val list = resp.optJSONArray("productMgtQueryResponseObject") ?: throw NcellException.InvalidResponse()
        if (list.length() == 0) throw NcellException.InvalidResponse()
        val product = list.getJSONObject(0)
        if (product.optJSONObject("productOfferingPrice") == null) {
            product.optJSONArray("productOfferingPriceList")?.optJSONObject(0)?.let {
                product.put("productOfferingPrice", it)
            }
        }
        return product
    }

    fun unsubscribeProduct(
        acc: AccountSession,
        subscriptionCode: String,
        productName: String,
        ratePlan: String,
        paidMode: String,
    ): JSONObject {
        val header = NcellClient.requestHeader(acc.msisdn, "MY_SERVICES").apply {
            put("deviceId", acc.deviceId)
            put("appVersion", NcellClient.APP_VERSION)
        }
        val body = JSONObject().apply {
            put("productSubscriptionSummaryRequest", JSONObject().apply {
                put("deviceId", acc.deviceId)
                put("msisdn", acc.msisdn)
                put("subscriptionCode", subscriptionCode)
                put("productName", productName)
                put("languageCode", "en")
                put("medium", "APP")
                put("linkId", "0000000000000000")
                put("serviceType", paidMode.ifEmpty { "prepaid" })
                put("tariffType", ratePlan)
            })
            put("requestHeader", header)
        }
        val res = NcellClient.postRaw("/v1.0/billingmgt/product/unsubscribe", body, acc.accessToken)
        val headerResp = res.json.optJSONObject("responseHeader")
        val descDisplay = headerResp?.optString("responseDescDisplay")
        val respCode = headerResp?.opt("responseCode")?.toString()
        val statusText = res.json.optJSONObject("productSubscriptionSummaryResponse")?.optString("status")
        val ok = res.status in 200..299 && (
            descDisplay == "BIL1001" ||
                respCode == "200" ||
                respCode == "00" ||
                statusText.equals("success", ignoreCase = true)
            )
        if (!ok) throw NcellClient.buildApiError(res.status, res.json)
        return res.json
    }

    fun deactivateDigitalVas(
        acc: AccountSession,
        subscriptionCode: String,
        productName: String,
        vendorId: String,
        serviceId: String,
        ratePlan: String,
        paidMode: String,
    ): JSONObject {
        val header = NcellClient.requestHeader(acc.msisdn, "MY_SERVICES").apply {
            put("deviceId", acc.deviceId)
            put("appVersion", NcellClient.APP_VERSION)
        }
        val body = JSONObject().apply {
            put("deactivateDigitalProductRequest", JSONObject().apply {
                put("deviceId", acc.deviceId)
                put("msisdn", acc.msisdn)
                put("subscriptionCode", subscriptionCode)
                put("productName", productName)
                put("languageCode", "en")
                put("medium", "APP")
                put("linkId", "0000000000000000")
                put("serviceType", paidMode.ifEmpty { "prepaid" })
                put("tariffType", ratePlan)
                put("vendorId", vendorId)
                put("serviceId", serviceId)
            })
            put("requestHeader", header)
        }
        return NcellClient.postAccepting("/v1.0/billingmgt/vas/digitalvas/deactivate", body, acc.accessToken, false)
    }

    fun setPaygEnabled(acc: AccountSession, enablePayg: Boolean, profile: JSONObject? = null): JSONObject {
        val product = productByCode(acc, PAYG_BLOCK_CODE)
        return if (enablePayg) {
            val code = product.optJSONObject("techInfo")?.optString("subscriptionCode").orEmpty()
            val name = product.optString("ncellName")
            if (code.isEmpty() || name.isEmpty()) throw NcellException.InvalidResponse()
            val prof = profile ?: AccountApi.profile(acc)
            val ratePlan = prof.optJSONObject("subscriberDetail")?.optString("ratePlanName").orEmpty()
            val paidMode = prof.optJSONObject("paymentDetail")?.optString("paidMode").orEmpty()
            unsubscribeProduct(acc, code, name, ratePlan, paidMode)
        } else {
            AccountApi.subscribe(acc, product)
        }
    }

    fun querySrTypes(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("querySRTypesRequest", JSONObject())
            put("requestHeader", NcellClient.requestHeader(acc, "TROUBLE_TICKETS"))
        }
        return NcellClient.postAccepting("/v1.0/complaintmgt/trouble-ticket/query-sr-type", body, acc.accessToken, false)
    }

    fun submitSimBlock(
        acc: AccountSession,
        profile: JSONObject,
        reason: String,
        altNumber: String,
        docType: String,
        docId: String,
        address: String,
    ): JSONObject {
        val cleanAlt = PhoneNumber.normalize(altNumber)
        val srResp = querySrTypes(acc)
        var srId = ""
        var srTitle = "SIM Block/UnBlock"
        val srList = srResp.optJSONArray("srTypeInfo")
            ?: srResp.optJSONObject("querySRTypesResponse")?.optJSONArray("srTypeInfo")
            ?: srResp.optJSONArray("srTypes")
            ?: srResp.optJSONObject("querySRTypesResponse")?.optJSONArray("srTypeList")
            ?: srResp.optJSONArray("srTypeList")
        if (srList != null) {
            for (i in 0 until srList.length()) {
                val item = srList.optJSONObject(i) ?: continue
                val title = item.optString("srTypeName")
                    .ifEmpty { item.optString("title") }
                    .ifEmpty { item.optString("srName") }
                if (title.contains("block", ignoreCase = true) || title.contains("sim", ignoreCase = true)) {
                    srId = item.opt("srTypeId")?.toString()?.takeIf { it != "null" && it.isNotBlank() }
                        ?: item.optString("id").ifEmpty { item.optString("srId") }
                    if (title.isNotBlank()) srTitle = title
                    break
                }
            }
            if (srId.isEmpty() && srList.length() > 0) {
                val first = srList.optJSONObject(0)
                srId = first?.opt("srTypeId")?.toString()?.takeIf { it != "null" && it.isNotBlank() }
                    ?: first?.optString("id")?.ifEmpty { first.optString("srId") }.orEmpty()
            }
        }
        val sub = profile.optJSONObject("subscriberDetail")
        val fullName = "${sub?.optString("firstName").orEmpty().trim()} ${sub?.optString("lastName").orEmpty().trim()}".trim()
        val email = sub?.optString("email").orEmpty()
        val ratePlanName = sub?.optString("ratePlanName").orEmpty().trim()
        val ratePlanId = sub?.optString("ratePlanId").orEmpty().trim()
        val paidMode = profile.optJSONObject("paymentDetail")?.optString("paidMode").orEmpty()
        val paidLevel = if (paidMode.contains("post", ignoreCase = true)) "POSTPAID" else "PREPAID"
        val header = NcellClient.requestHeader(acc, "TROUBLE_TICKETS").apply {
            if (ratePlanName.isNotEmpty()) put("ratePlanName", ratePlanName)
            if (ratePlanId.isNotEmpty()) put("ratePlanId", ratePlanId)
        }
        val nowTs = NepalTime.nowTroubleTicketDateTime()
        val contactName = fullName.ifEmpty { acc.msisdn }
        val cleanAddr = address.trim()
        val cleanReason = reason.trim()
        val body = JSONObject().apply {
            put("createTroubleTicketUIRequest", JSONObject().apply {
                put("subsNumber", acc.msisdn)
                put("subsName", contactName)
                put("subsLevel", paidLevel)
                put("contactPerson", contactName)
                put("contactPhone1", cleanAlt)
                put("address", cleanAddr)
                put("email", email)
                put("problemSinceDate", nowTs)
                put("serviceTitle", srTitle)
                put("acceptTime", nowTs)
                put("serviceContent", cleanReason)
                put("remark", cleanReason)
                put("expectFeedbackTime", nowTs)
                put("contactNo", cleanAlt)
                put("location", JSONObject().apply {
                    put("latitude", "")
                    put("longitude", "")
                })
                put("srid", srId)
                put("document_type", docType.trim())
                put("document_id", docId.trim())
            })
            put("requestHeader", header)
        }
        return NcellClient.postAccepting("/v1.0/complaintmgt/trouble-ticket", body, acc.accessToken, false)
    }

    fun submitTroubleTicket(
        acc: AccountSession,
        profile: JSONObject?,
        srId: String,
        srTitle: String,
        description: String,
    ): JSONObject {
        val sub = profile?.optJSONObject("subscriberDetail")
        val fullName = "${sub?.optString("firstName").orEmpty().trim()} ${sub?.optString("lastName").orEmpty().trim()}".trim()
        val email = sub?.optString("email").orEmpty()
        val ratePlanName = sub?.optString("ratePlanName").orEmpty().trim()
        val ratePlanId = sub?.optString("ratePlanId").orEmpty().trim()
        val paidMode = profile?.optJSONObject("paymentDetail")?.optString("paidMode").orEmpty()
        val paidLevel = if (paidMode.contains("post", ignoreCase = true)) "POSTPAID" else "PREPAID"
        val header = NcellClient.requestHeader(acc, "TROUBLE_TICKETS").apply {
            if (ratePlanName.isNotEmpty()) put("ratePlanName", ratePlanName)
            if (ratePlanId.isNotEmpty()) put("ratePlanId", ratePlanId)
        }
        val nowTs = NepalTime.nowTroubleTicketDateTime()
        val contactName = fullName.ifEmpty { acc.msisdn }
        val cleanDesc = description.trim()
        val body = JSONObject().apply {
            put("createTroubleTicketUIRequest", JSONObject().apply {
                put("subsNumber", acc.msisdn)
                put("subsName", contactName)
                put("subsLevel", paidLevel)
                put("contactPerson", contactName)
                put("contactPhone1", acc.msisdn)
                put("address", "")
                put("email", email)
                put("problemSinceDate", nowTs)
                put("serviceTitle", srTitle)
                put("acceptTime", nowTs)
                put("serviceContent", cleanDesc)
                put("remark", cleanDesc)
                put("expectFeedbackTime", nowTs)
                put("contactNo", acc.msisdn)
                put("location", JSONObject().apply {
                    put("latitude", "")
                    put("longitude", "")
                })
                put("srid", srId)
            })
            put("requestHeader", header)
        }
        return NcellClient.postAccepting("/v1.0/complaintmgt/trouble-ticket", body, acc.accessToken, false)
    }

    fun centers(acc: AccountSession): JSONArray {
        val body = JSONObject().apply {
            put("isShareLocation", false)
            put("userLocation", JSONObject().apply {
                put("latitude", "")
                put("longitude", "")
            })
            put("requestHeader", NcellClient.requestHeader(acc, "ONBOARDING"))
        }
        val resp = NcellClient.postAccepting("/v1.0/locationmgt/find-location", body, acc.accessToken, true)
        return resp.optJSONArray("locationList") ?: JSONArray()
    }

    fun dndStatus(acc: AccountSession): Boolean {
        val body = JSONObject().apply {
            put("msisdn", acc.msisdn)
            put("requestHeader", NcellClient.requestHeader(acc, "DVAS"))
        }
        val resp = NcellClient.postAccepting("/v1.0/dvasmgt/query/global-dnd/status", body, acc.accessToken, true)
        val raw = resp.opt("dndMode") ?: resp.opt("dndStatus") ?: return false
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            else -> {
                val s = raw.toString().trim()
                s == "1" || s.equals("true", ignoreCase = true) || s.equals("on", ignoreCase = true)
            }
        }
    }

    fun setDndEnabled(acc: AccountSession, enable: Boolean): JSONObject {
        val (path, body) = if (enable) {
            "/v1.0/dvasmgt/add/global-dnd" to JSONObject().apply {
                put("addDNDRequest", JSONObject().apply {
                    put("msisdn", acc.msisdn)
                    put("operatorId", 2)
                    put("status", "1")
                    put("reason", "MSISDN Add to global DND")
                })
                put("requestHeader", NcellClient.requestHeader(acc, "DVAS"))
            }
        } else {
            "/v1.0/dvasmgt/delete/global-dnd" to JSONObject().apply {
                put("deleteDNDRequest", JSONObject().apply {
                    put("msisdn", acc.msisdn)
                })
                put("requestHeader", NcellClient.requestHeader(acc, "DVAS"))
            }
        }
        return NcellClient.postAccepting(path, body, acc.accessToken, true)
    }

    fun pinPukInstructions(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "PINPUK_INSTRUCTIONS"))
        }
        val resp = NcellClient.postAccepting("/v1.0/subscribermgt/pin-puk/instructions-view", body, acc.accessToken, true)
        return resp.optJSONObject("PinPukDetailResponse") ?: resp
    }

    fun volteEligibility(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("volteEligibilityRequest", JSONObject().apply { put("msisdn", acc.msisdn) })
            put("requestHeader", NcellClient.requestHeader(acc, "VOLTE"))
        }
        return NcellClient.postAccepting("/v1.0/simtypemgt/volte/eligibility", body, acc.accessToken, true)
    }

    fun troubleTickets(acc: AccountSession): JSONArray {
        val body = JSONObject().apply {
            put("queryListTroubleTicketRequest", JSONObject().apply { put("subsNumber", acc.msisdn) })
            put("requestHeader", NcellClient.requestHeader(acc, "TROUBLE_TICKETS"))
        }
        val resp = NcellClient.postAccepting("/v1.0/complaintmgt/trouble-ticket/query-list", body, acc.accessToken, true)
        return resp.optJSONArray("troubleTicketList")
            ?: resp.optJSONObject("queryListTroubleTicketResponse")?.optJSONArray("troubleTicketList")
            ?: resp.optJSONArray("ticketList")
            ?: JSONArray()
    }

    fun zeroBalanceEligibility(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "ZERO_BALANCE_CLAIM_ELIGIBILITY"))
        }
        return NcellClient.postAccepting("/v1.0/paymentmgt/zero-balance/claim/eligibility", body, acc.accessToken, true)
    }

    fun claimZeroBalance(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("action", "CLAIM")
            put("requestHeader", NcellClient.requestHeader(acc, "CLAIM_ZERO_BALANCE_RESOURCE"))
        }
        return NcellClient.postAccepting("/v1.0/paymentmgt/zero-balance/claim", body, acc.accessToken, true)
    }

    fun roamingCountries(acc: AccountSession, ratePlan: String, paidMode: String): JSONArray {
        val body = JSONObject().apply {
            put("countryListRequest", JSONObject().apply {
                put("ratePlan", ratePlan)
                put("paidMode", paidMode.ifEmpty { "PREPAID" })
            })
            put("requestHeader", NcellClient.requestHeader(acc, "SHOP"))
        }
        val resp = NcellClient.postAccepting("/v1.0/query/countries", body, acc.accessToken, true)
        return resp.optJSONArray("countryDtoList") ?: resp.optJSONArray("countryList") ?: resp.optJSONArray("countries") ?: JSONArray()
    }

    fun roamingRates(acc: AccountSession, countryId: String, isPrepaid: Boolean): JSONObject {
        val body = JSONObject().apply {
            put("countryId", countryId)
            put("isPrepaid", isPrepaid)
            put("requestHeader", NcellClient.requestHeader(acc, "ROAMING"))
        }
        return NcellClient.postAccepting("/v1.0/query/product/tariff-roaming-country", body, acc.accessToken, true)
    }
}

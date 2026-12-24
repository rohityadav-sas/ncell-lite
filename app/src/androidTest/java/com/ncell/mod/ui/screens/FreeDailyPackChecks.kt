package com.ncell.mod.ui.screens

import org.json.JSONArray
import org.json.JSONObject

/** Run in an offline Android test process. No account or network needed. */
internal fun checkFreeDailyDataPack() {
    fun pack(
        code: String,
        price: Any? = "0",
        validity: String = "1",
        validityUom: String = "DAY",
        dataMb: String? = "100",
        name: String = "Daily Free 100MB",
        category: String = "DATA & VOICE",
        description: String = "",
    ): JSONObject = JSONObject().apply {
        put("ncellName", name)
        put("categoryName", category)
        put("displayInfo", JSONObject().put("displayName", name).put("description", description))
        if (price != null) {
            put("productOfferingPrice", JSONObject().put("price", price))
        }
        put(
            "techInfo",
            JSONObject().put("subscriptionCode", code)
                .put("validity", validity)
                .put("validityUom", validityUom),
        )
        if (dataMb != null) {
            put(
                "accounts",
                JSONArray().put(
                    JSONObject().put("accountType", "DATA")
                        .put("amount", dataMb)
                        .put("amountUom", "MB"),
                ),
            )
        }
    }

    fun plans(vararg packs: JSONObject): JSONObject =
        JSONObject().put("availablePackages", JSONArray(packs.toList()))

    // Exact match: explicit Rs. 0, 1 day, structured 100MB.
    check(PacksScreen.findFreeDailyDataPack(plans(pack("FREE100"))) != null)
    check(PacksScreen.isFreeDailyDataPack(pack("FREE100", price = 0)))

    // Missing or blank price must never qualify (packPriceNum reads it as 0).
    check(PacksScreen.findFreeDailyDataPack(plans(pack("NOPRICE", price = null))) == null)
    check(PacksScreen.findFreeDailyDataPack(plans(pack("BLANK", price = ""))) == null)

    // Wrong price, validity or data size.
    check(PacksScreen.findFreeDailyDataPack(plans(pack("PAID", price = "10"))) == null)
    check(PacksScreen.findFreeDailyDataPack(plans(pack("WEEK", validity = "7"))) == null)
    check(PacksScreen.findFreeDailyDataPack(plans(pack("BIG", dataMb = "200"))) == null)
    check(PacksScreen.findFreeDailyDataPack(plans(pack("NOCODE").apply {
        getJSONObject("techInfo").put("subscriptionCode", "")
    })) == null)

    // Normalized Best Offer shape: validity text, data only in description.
    val bestOffer = pack(
        "BEST100",
        validity = "1 DAY",
        validityUom = "",
        dataMb = null,
        name = "Daily Free Data",
        category = "Best Offer",
        description = "Get 100MB free data for today",
    )
    check(PacksScreen.findFreeDailyDataPack(
        JSONObject().put("bestOffers", JSONArray().put(bestOffer)),
    ) != null)

    // 1000MB in text is not 100MB.
    check(PacksScreen.findFreeDailyDataPack(plans(pack(
        "TEXT1000",
        dataMb = null,
        name = "Daily Data",
        description = "1000MB for a day",
    ))) == null)

    // Same pack in both lists dedupes; two different tied packs pin nothing.
    check(PacksScreen.findFreeDailyDataPack(
        JSONObject()
            .put("availablePackages", JSONArray().put(pack("FREE100")))
            .put("bestOffers", JSONArray().put(pack("FREE100"))),
    ) != null)
    check(PacksScreen.findFreeDailyDataPack(plans(pack("A100"), pack("B100"))) == null)
}

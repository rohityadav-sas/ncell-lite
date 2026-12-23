package com.ncell.mod.core

import org.json.JSONObject

object ResponseCodes {
    private val messages = mapOf(
        "ACM1001" to "Transactions not found in given date range",
        "ACM2001" to "From and To date cannot be a future date",
        "ACM2010" to "Your OTP expired. Please enter a new OTP",
        "BAL1000" to "Operation Successful",
        "BAL2000" to "An unexpected error occurred. Please try again later",
        "BAL2001" to "Invalid mobile number",
        "BIL1000" to "Product Subscription successful",
        "BIL1001" to "Product Unsubscribe successful",
        "BIL2001" to "Invalid mobile number",
        "BIL2002" to "Subscriber not active",
        "BIL2006" to "Product Subscription unsuccessful",
        "BIL2007" to "Your balance is insufficient to activate this package",
        "BIL2009" to "Product Unsubscribe unsuccessful",
        "BSAM5001" to "Couldn't process your request now, try again",
        "BTF1001" to "Balance Transfer Failed",
        "BTF2001" to "Please enter a valid Ncell prepaid number",
        "BTF2002" to "Transfer amount must be between NPR 10 and NPR 200",
        "BTF2003" to "Unknown OTP type",
        "BTF2004" to "Your account has been blocked",
        "BTF2005" to "OTP generation failed",
        "BTF2006" to "OTP does not match",
        "BTF2007" to "Balance Transfer Failed",
        "BTF2008" to "Maximum daily balance transfers exceeded",
        "BTF2009" to "Transfers are allowed between active prepaid customers only",
        "BTF3003" to "Please enter a valid prepaid Ncell number",
        "BTF4001" to "Please enter a valid Ncell prepaid number",
        "CAU2008" to "Logged in from another device",
        "CL1003" to "Loan granted",
        "CL3001" to "Loan request failed",
        "CL3006" to "Invalid loan amount",
        "CL3007" to "Loan amount empty",
        "CL4001" to "Loan request failed",
        "CLM1000" to "Success",
        "CLM2006" to "Sorry! No available offers found",
        "CLM2008" to "Sorry! No available offers found",
        "CLM2009" to "Sorry! No available offers found",
        "CPM1000" to "Ticket registered successfully",
        "CPM2002" to "Failed to create the trouble ticket. Please try again later",
        "HIS1000" to "Success retrieving transfer history",
        "LGN2000" to "Mobile number is missing",
        "LGN2001" to "Access token has expired",
        "LGN2002" to "Authentication token was not supplied",
        "LGN2004" to "Session expired. Please log in again",
        "LGN2005" to "Number change is not allowed",
        "LGN2007" to "Invalid mobile number",
        "LGN2009" to "Request validation failed",
        "LGN3000" to "Unable to process the request; try again later",
        "MRG2000" to "Your account has been blacklisted",
        "MRG2001" to "Invalid PIN. Please try again",
        "MRG2002" to "Recharge failed. Please try again",
        "OPS2000" to "Invalid amount",
        "OPS2003" to "Invalid mobile number",
        "OPS2004" to "Service not available to current user",
        "OPS2006" to "Invalid amount",
        "OTP2001" to "OTP not found",
        "OTP2002" to "Exceeded OTP attempts count",
        "OTP2003" to "OTP does not match",
        "OTP2004" to "OTP already used",
        "OTP2005" to "OTP count exceeded",
        "OTP2006" to "OTP expired",
        "OTP2105" to "Invalid number format",
        "OTP3003" to "Error generating OTP. Please try again",
        "OTP4404" to "User not found",
        "PSU2001" to "Subscriber cannot subscribe/unsubscribe in current state",
        "PSU2002" to "Subscriber has pending services",
        "PSU2003" to "The product is already subscribed",
        "PSU2004" to "Subscriber doesn't have this product",
        "PSU2005" to "Insufficient balance",
        "PSU2006" to "Your tariff plan does not allow this package",
        "PSU2007" to "This product is suspended",
        "PSU2010" to "Subscription limit reached for this product",
        "PSU2011" to "Access to product forbidden",
        "PSU2013" to "Invalid MSISDN",
        "QAP1000" to "Success",
        "QAP3001" to "Subscriber is not active",
        "QDP3001" to "Sorry! You are not eligible to use this service",
        "SC0007" to "Insufficient Rewardz points for this offer",
        "SC0008" to "This Rewardz offer cannot be redeemed right now",
        "SMS1000" to "SMS sent successfully",
        "SMS2000" to "SMS sending failed",
        "SMS4000" to "Recipient not found",
        "SUB2000" to "Number already added",
        "SUB2002" to "Number already added",
    )

    fun describe(code: String, payload: JSONObject? = null): String {
        messages[code]?.let { return it }
        val header = payload?.optJSONObject("responseHeader")
        val desc = header?.optString("responseDesc")?.trim().orEmpty()
        if (desc.isNotEmpty() && !desc.equals("null", ignoreCase = true) && desc.length < 160) {
            return desc
        }
        val msg = payload?.optString("message")?.trim().orEmpty()
        if (msg.isNotEmpty() && !msg.equals("null", ignoreCase = true) && msg.length < 160) {
            return msg
        }
        return if (code.startsWith("HTTP")) "Server returned $code" else "Request failed ($code)"
    }
}

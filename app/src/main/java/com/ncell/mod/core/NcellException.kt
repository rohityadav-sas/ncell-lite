package com.ncell.mod.core

import org.json.JSONObject

sealed class NcellException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Network(message: String, cause: Throwable? = null) : NcellException(message, cause)
    class InvalidResponse(message: String = "Unexpected response from Ncell") : NcellException(message)
    class InvalidInput(message: String) : NcellException(message)
    class NotLoggedIn : NcellException("Please log in to continue")
    class SessionExpired(message: String = "Session expired. Please log in again.") : NcellException(message)
    class Api(
        val status: Int,
        val code: String,
        val payload: JSONObject?,
    ) : NcellException(ResponseCodes.describe(code, payload))
}

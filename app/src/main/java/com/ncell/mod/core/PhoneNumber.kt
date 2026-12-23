package com.ncell.mod.core

object PhoneNumber {
    fun normalize(input: String): String {
        val clean = input.filter { !it.isWhitespace() && it != '-' }
        val num = if (clean.startsWith("+977")) clean.substring(4)
        else if (clean.startsWith("977") && clean.length == 13) clean.substring(3)
        else clean
        if (num.length != 10 || !num.startsWith('9') || !num.all { it in '0'..'9' }) {
            throw NcellException.InvalidInput("Enter a valid 10-digit Ncell mobile number")
        }
        return num
    }

    fun isValidQuick(input: String): Boolean {
        val clean = input.filter { !it.isWhitespace() && it != '-' }
        val num = if (clean.startsWith("+977")) clean.substring(4) else clean
        return num.length == 10 && num.startsWith('9') && num.all { it in '0'..'9' }
    }
}

package com.soofashion.mpts.common.util

object ContactUtil {
    fun isValidEmail(email: String): Boolean {
        if (email.isBlank()) return false
        val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$")
        return emailRegex.matches(email)
    }

    fun isValidPhone(phone: String): Boolean {
        if (phone.isBlank()) return false
        if (phone.length != 11) return false
        val phoneRegex = Regex("^1[3-9]\\d{9}$")
        return phoneRegex.matches(phone)
    }
}
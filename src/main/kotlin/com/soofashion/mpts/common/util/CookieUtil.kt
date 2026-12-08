package com.soofashion.mpts.common.util

import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletResponse

object CookieUtil {
    fun addCookie(
        response: HttpServletResponse,
        name: String,
        value: String,
        maxAge: Int,
        secure: Boolean = false
    ) {
        val cookie = Cookie(name, value)
        cookie.path = "/"
        cookie.isHttpOnly = true
        cookie.secure = secure
        cookie.maxAge = maxAge
        cookie.setAttribute("SameSite", "Lax")
        response.addCookie(cookie)
    }

    fun deleteCookie(response: HttpServletResponse, name: String, secure: Boolean = false) {
        addCookie(response, name, "", 0, secure)
    }
}
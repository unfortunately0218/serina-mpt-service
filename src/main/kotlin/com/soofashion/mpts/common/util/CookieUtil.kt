package com.soofashion.mpts.common.util

import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletResponse

object CookieUtil {
    fun addCookie(
        response: HttpServletResponse,
        name: String,
        value: String,
        maxAge: Int
    ) {
        val cookie = Cookie(name, value)
        cookie.path = "/"
        cookie.isHttpOnly = true
        cookie.maxAge = maxAge
        response.addCookie(cookie)
    }

    fun deleteCookie(response: HttpServletResponse, name: String) {
        addCookie(response, name, "", 0)
    }
}
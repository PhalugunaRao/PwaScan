package com.ekincare.sec

import okhttp3.Cookie
import okhttp3.HttpUrl

internal object PassCookie {
    fun valid(header: String, url: HttpUrl, now: Long): Boolean {
        val cookie = Cookie.parse(url, header) ?: return false
        return cookie.name() in setOf("ek_attest", "ek_attest_staging") &&
            cookie.value().isNotBlank() && cookie.secure() && cookie.httpOnly() &&
            cookie.persistent() && cookie.expiresAt() > now && cookie.path() == "/" &&
            cookie.matches(url)
    }

    fun installed(header: String, stored: String?): Boolean =
        stored?.split(';')?.any { it.trim() == header.substringBefore(';').trim() } == true
}

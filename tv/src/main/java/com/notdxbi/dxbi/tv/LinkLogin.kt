package com.notdxbi.dxbi.tv

import okhttp3.Credentials
import okhttp3.Interceptor

/**
 * A link that carries its own sign-in (https://name:password@host/…, as Easynews links do after a redirect): browsers and
 * other players send it as they follow the link, OkHttp leaves it out and is refused. Added on the way out, for that one
 * request to that one host: the next redirect goes on without it.
 */
object LinkLogin {
    fun header(user: String, password: String, already: String?): String? =
        if (already != null || user.isEmpty()) null else Credentials.basic(user, password, Charsets.UTF_8)

    /** (a network interceptor: it sees every hop of a redirect, not only the first) */
    val interceptor = Interceptor { chain ->
        val r = chain.request()
        val login = header(r.url.username, r.url.password, r.header("Authorization"))
        chain.proceed(if (login == null) r else r.newBuilder().header("Authorization", login).build())
    }
}

package com.caochaoxing.core.network

import com.caochaoxing.core.service.ChaoxingEndpoints
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** 仅在签到请求内部切换线路。对外始终使用原站 URL 处理 Cookie 和重定向。 */
internal object ChaoxingSignRoute {
    private const val ORIGIN = "mobilelearn.chaoxing.com"
    private const val EDGE = "data-xxt.aichaoxing.com"
    private val paths = with(ChaoxingEndpoints.PRODUCTION) {
        listOf(activeListBase, signInfoBase, preSignBase, signDetailBase, checkSignCodeBase,
            profileFaceUrl, checkFaceBase, stuSignBase).mapTo(mutableSetOf()) { it.toHttpUrl().encodedPath }
    }

    fun matches(url: HttpUrl): Boolean =
        url.isHttps && url.host == ORIGIN && url.port == 443 && url.encodedPath in paths

    // 只切换解析地址，保留原站 TLS 主机名、Host 和 Cookie 作用域。
    fun client(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .dns(object : Dns {
            override fun lookup(hostname: String) =
                base.dns.lookup(if (hostname == ORIGIN) EDGE else hostname)
        })
        .build()

    fun failedBeforeSend(error: Throwable?): Boolean =
        error is UnknownHostException || error is ConnectException || error is NoRouteToHostException ||
            error is SSLHandshakeException || error is SSLPeerUnverifiedException
}

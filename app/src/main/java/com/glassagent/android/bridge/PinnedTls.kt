package com.glassagent.android.bridge

import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Kết nối mã hóa tới PC trong mạng nhà: PC dùng chứng chỉ tự ký, điện thoại chỉ tin đúng chứng chỉ
 * có dấu vân tay nằm trong mã QR (docs/giao-thuc-mobile-bridge.md 7.1). Tên miền, hạn dùng và CA không dùng tới.
 */
object PinnedTls {
    private val FP = Regex("^[A-Za-z0-9_-]{43}$")
    private val clients = ConcurrentHashMap<Pair<OkHttpClient, String>, OkHttpClient>()

    fun isFingerprint(s: String): Boolean = FP.matches(s)

    fun fingerprint(der: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(der))

    /** Bản sao của [base] chỉ chấp nhận máy chủ có chứng chỉ khớp [fp]. */
    fun client(base: OkHttpClient, fp: String): OkHttpClient = clients.getOrPut(base to fp) {
        val trust = trustManager(fp)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        base.newBuilder().sslSocketFactory(ctx.socketFactory, trust).hostnameVerifier { _, _ -> true }.build()
    }

    /** Chỉ dùng để đổi mã PIN lấy mã ghép nối: chấp nhận mọi chứng chỉ và báo lại dấu vân tay của nó qua [seen]. */
    fun anyCertificate(base: OkHttpClient, seen: (String) -> Unit): OkHttpClient {
        val trust = object : X509TrustManager {
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                seen(fingerprint((chain?.firstOrNull() ?: throw CertificateException("PC không gửi chứng chỉ")).encoded))
            }

            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                throw CertificateException("Không dùng")

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        return base.newBuilder().sslSocketFactory(ctx.socketFactory, trust).hostnameVerifier { _, _ -> true }.build()
    }

    private fun trustManager(fp: String) = object : X509TrustManager {
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("PC không gửi chứng chỉ")
            if (!MessageDigest.isEqual(fingerprint(leaf.encoded).toByteArray(), fp.toByteArray())) {
                throw CertificateException("Chứng chỉ không khớp mã QR")
            }
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("Không dùng")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}

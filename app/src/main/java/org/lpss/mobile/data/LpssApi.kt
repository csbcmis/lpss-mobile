package org.lpss.mobile.data

import android.util.Base64
import android.util.Log
import org.lpss.mobile.BuildConfig
import org.lpss.mobile.TAG
import java.io.InputStream
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** 伺服器有回應，但不是成功。 */
class ServerException(message: String) : IOException(message)

/** 逗號分隔的憑證 SHA-256 指紋，可以有冒號、不分大小寫。 */
fun parseFingerprints(value: String): Set<String> =
    value.split(',').map { it.trim().replace(":", "").uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()

/**
 * 呼叫 LPSS 後端。先用 App 專用的 IDP client 取 token（client credentials），再呼叫後端。
 * 位址與密鑰來自 local.properties，建置時寫進 [BuildConfig]。
 */
object LpssApi {

    /** 有沒有設定後端；沒設定就不能下載 */
    val isConfigured =
        listOf(BuildConfig.API_URL, BuildConfig.IDP_URL, BuildConfig.IDP_CLIENT_ID, BuildConfig.IDP_CLIENT_SECRET).all { it.isNotEmpty() }

    /** 下載後交給 [parse] 解析；要在背景執行緒呼叫。連不上、被拒絕或內容不對都丟 [IOException]。 */
    @Throws(IOException::class)
    fun <T> download(path: String, parse: (String) -> T): T = stream(path) { parse(it.reader().readText()) }

    /** 同 [download]，但邊收邊處理，不把整份放在記憶體。連線中斷時 [handle] 會讀到例外。 */
    @Throws(IOException::class)
    fun <T> stream(path: String, handle: (InputStream) -> T): T = try {
        get("${BuildConfig.API_URL.trimEnd('/')}/$path", fetchToken(), handle)
    } catch (e: JSONException) {
        throw ServerException("伺服器回應的格式不對").apply { initCause(e) }
    }

    private fun fetchToken(): String {
        val connection = open("${BuildConfig.IDP_URL.trimEnd('/')}/oauth2/v1.0/token")
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            // IDP 要求帳密放 Basic header，放 body 會回 invalid_client
            val credentials = "${BuildConfig.IDP_CLIENT_ID}:${BuildConfig.IDP_CLIENT_SECRET}"
            connection.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(credentials.toByteArray(), Base64.NO_WRAP))
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.outputStream.use { it.write("grant_type=client_credentials&scope=$SCOPE".toByteArray()) }
            checkOk(connection, "IDP")
            return JSONObject(connection.inputStream.use { it.reader().readText() }).getString("access_token")
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> get(url: String, token: String, handle: (InputStream) -> T): T {
        val connection = open(url)
        try {
            connection.setRequestProperty("Authorization", "Bearer $token")
            // 整批資料要等比較久
            connection.readTimeout = DOWNLOAD_TIMEOUT_MS
            checkOk(connection, "LPSS")
            return connection.inputStream.use(handle)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpsURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        // 沒有權限時後端可能轉到登入頁，不要跟著轉過去拿 HTML
        instanceFollowRedirects = false
        sslSocketFactory = trust.first
        val default = hostnameVerifier
        // 憑證的主機名稱可能對不上；指紋相符就接受
        setHostnameVerifier { host, session ->
            trust.second.isPinned(session.peerCertificates.firstOrNull() as? X509Certificate) || default.verify(host, session)
        }
    }

    /** 只記狀態碼，不記內容（可能含卡號、token）。 */
    private fun checkOk(connection: HttpsURLConnection, server: String) {
        val code = connection.responseCode
        if (code != HttpsURLConnection.HTTP_OK) {
            Log.w(TAG, "$server 回應 $code")
            throw ServerException("$server 回應 $code")
        }
    }

    private val trust by lazy {
        val manager = PinnedTrustManager(parseFingerprints(BuildConfig.CERT_SHA256))
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }.socketFactory to manager
    }

    /** 私有 CA 簽的憑證手機不信任：系統信任的照常放行，其他只接受指紋列在設定裡的。 */
    private class PinnedTrustManager(private val fingerprints: Set<String>) : X509TrustManager {
        private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()

        fun isPinned(certificate: X509Certificate?): Boolean = certificate != null && fingerprintOf(certificate) in fingerprints

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (isPinned(chain.firstOrNull())) return
            try {
                system.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                Log.w(TAG, "憑證不受信任，指紋 ${chain.firstOrNull()?.let(::fingerprintOf)}")
                throw e
            }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

        private fun fingerprintOf(certificate: X509Certificate) =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { String.format(Locale.ROOT, "%02X", it) }
    }

    /** 與後端設定的 scope 相同 */
    private const val SCOPE = "lpss_web.app.read"
    private const val TIMEOUT_MS = 10_000
    private const val DOWNLOAD_TIMEOUT_MS = 120_000
}

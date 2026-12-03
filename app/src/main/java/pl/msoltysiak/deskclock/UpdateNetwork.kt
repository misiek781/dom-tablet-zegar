package pl.msoltysiak.deskclock

import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Sieć używana wyłącznie przez OTA. Łączy systemowy magazyn CA z kilkoma
 * zaufanymi certyfikatami głównymi zapisanymi w aplikacji, co pomaga na
 * Androidzie 4.4 z nieaktualnym magazynem certyfikatów.
 */
object UpdateNetwork {
    private const val MAX_REDIRECTS = 5
    private const val MAX_JSON_BYTES = 128 * 1024
    private const val MAX_DOCUMENT_BYTES = 512 * 1024

    private val allowedHosts = setOf(
        "raw.githubusercontent.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    @Volatile private var cachedFactory: SSLSocketFactory? = null

    fun getText(context: Context, url: String): String {
        return readText(context, url, "application/json", MAX_JSON_BYTES, "Plik update.json jest zbyt duży")
    }

    fun getDocumentText(context: Context, url: String): String {
        return readText(context, url, "text/plain,text/markdown;q=0.9,*/*;q=0.5", MAX_DOCUMENT_BYTES,
            "Dokument jest zbyt duży", 8_000, 12_000)
    }

    private fun readText(
        context: Context,
        url: String,
        accept: String,
        limit: Int,
        tooLarge: String,
        connectTimeout: Int = 20_000,
        readTimeout: Int = 60_000
    ): String {
        val connection = open(context, url, accept, connectTimeout, readTimeout)
        try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > limit) throw IOException(tooLarge)
                    out.write(buffer, 0, read)
                }
            }
            return out.toString("UTF-8")
        } finally {
            connection.disconnect()
        }
    }

    fun downloadAndVerify(
        context: Context,
        url: String,
        destination: File,
        expectedSha256: String,
        onProgress: (Int) -> Unit
    ) {
        val connection = open(context, url, "application/vnd.android.package-archive")
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete()
        try {
            val expectedLength = connection.contentLength.toLong()
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        val percent = if (expectedLength > 0) {
                            ((copied * 100L) / expectedLength).toInt().coerceIn(0, 100)
                        } else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                    output.fd.sync()
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                throw IOException("SHA-256 pobranego APK nie zgadza się z update.json")
            }
            destination.delete()
            if (!part.renameTo(destination)) {
                part.copyTo(destination, overwrite = true)
                part.delete()
            }
            onProgress(100)
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun open(
        context: Context,
        initialUrl: String,
        accept: String,
        connectTimeout: Int = 20_000,
        readTimeout: Int = 60_000
    ): HttpsURLConnection {
        var current = initialUrl
        repeat(MAX_REDIRECTS + 1) { redirect ->
            val parsed = URL(current)
            if (parsed.protocol != "https" || parsed.host.lowercase() !in allowedHosts) {
                throw IOException("Niedozwolony adres OTA: $current")
            }
            val connection = parsed.openConnection() as? HttpsURLConnection
                ?: throw IOException("OTA wymaga HTTPS")
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeout
            connection.readTimeout = readTimeout
            connection.useCaches = false
            connection.sslSocketFactory = socketFactory(context.applicationContext)
            connection.setRequestProperty("User-Agent", "DeskClock/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})")
            connection.setRequestProperty("Accept", accept)
            val code = connection.responseCode
            if (code in 300..399) {
                val next = connection.getHeaderField("Location")
                connection.disconnect()
                if (redirect >= MAX_REDIRECTS || next.isNullOrBlank()) {
                    throw IOException("Zbyt wiele przekierowań OTA")
                }
                current = URL(parsed, next).toString()
            } else {
                if (code !in 200..299) {
                    val detail = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    connection.disconnect()
                    throw IOException("HTTP $code ${detail.take(160)}")
                }
                return connection
            }
        }
        throw IOException("Nie udało się otworzyć adresu OTA")
    }

    private fun socketFactory(context: Context): SSLSocketFactory {
        cachedFactory?.let { return it }
        synchronized(this) {
            cachedFactory?.let { return it }
            val system = trustManager(null)
            val customStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            val certificateFactory = CertificateFactory.getInstance("X.509")
            val roots = intArrayOf(
                R.raw.digicert_global_root_g2,
                R.raw.digicert_tls_rsa4096_root_g5,
                R.raw.isrg_root_x1,
                R.raw.usertrust_ecc_certification_authority,
                R.raw.usertrust_rsa_certification_authority
            )
            roots.forEachIndexed { index, id ->
                context.resources.openRawResource(id).use { input ->
                    customStore.setCertificateEntry("deskclock-root-$index", certificateFactory.generateCertificate(input))
                }
            }
            val custom = trustManager(customStore)
            val combined = CompositeTrustManager(listOf(system, custom))
            val ssl = SSLContext.getInstance(if (Build.VERSION.SDK_INT < 21) "TLSv1.2" else "TLS")
            ssl.init(null, arrayOf(combined), null)
            val factory = if (Build.VERSION.SDK_INT < 21) Tls12OnlySocketFactory(ssl.socketFactory) else ssl.socketFactory
            cachedFactory = factory
            return factory
        }
    }

    private fun trustManager(store: KeyStore?): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: throw IllegalStateException("Brak X509TrustManager")
    }

    private class CompositeTrustManager(private val delegates: List<X509TrustManager>) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            delegates.first().checkClientTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            var last: CertificateException? = null
            for (delegate in delegates) {
                try {
                    delegate.checkServerTrusted(chain, authType)
                    return
                } catch (e: CertificateException) {
                    last = e
                }
            }
            throw last ?: CertificateException("Niezaufany certyfikat serwera OTA")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            delegates.flatMap { it.acceptedIssuers.asList() }.toTypedArray()
    }

    private class Tls12OnlySocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(socket: java.net.Socket?, host: String?, port: Int, autoClose: Boolean): java.net.Socket =
            patch(delegate.createSocket(socket, host, port, autoClose))

        override fun createSocket(host: String?, port: Int): java.net.Socket = patch(delegate.createSocket(host, port))

        override fun createSocket(host: String?, port: Int, localHost: java.net.InetAddress?, localPort: Int): java.net.Socket =
            patch(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: java.net.InetAddress?, port: Int): java.net.Socket =
            patch(delegate.createSocket(host, port))

        override fun createSocket(address: java.net.InetAddress?, port: Int, localAddress: java.net.InetAddress?, localPort: Int): java.net.Socket =
            patch(delegate.createSocket(address, port, localAddress, localPort))

        private fun patch(socket: java.net.Socket): java.net.Socket {
            if (socket is SSLSocket && socket.supportedProtocols.contains("TLSv1.2")) {
                socket.enabledProtocols = arrayOf("TLSv1.2")
            }
            return socket
        }
    }
}

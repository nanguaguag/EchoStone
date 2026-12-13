package com.melonhu.echovault.core.sync

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

internal class Destination(val base: String, val user: String, val password: String, val region: String) {
    val uri = URI(base)
    init {
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null)
        require(uri.query == null && uri.fragment == null && !base.endsWith('/'))
        require(uri.normalize() == uri && uri.rawPath.matches(Regex("[/a-zA-Z0-9._~-]*")))
        require(user.isNotEmpty() && password.isNotEmpty() && ':' !in user)
        require(region.matches(Regex("[a-z0-9-]*")))
        if (region.isNotEmpty()) require(user.matches(Regex("[A-Za-z0-9._-]+")))
    }

    internal val canonicalHost: String
        get() {
            val host = requireNotNull(uri.host).lowercase(java.util.Locale.ROOT)
            return if (uri.port > 0 && uri.port != 443) "$host:${uri.port}" else host
        }

    fun headers(
        method: String, path: String, hash: String, range: String?, now: Instant = Instant.now()
    ): Map<String, String> {
        val headers = sortedMapOf("host" to canonicalHost)
        if (range != null) headers["range"] = range
        if (region.isEmpty()) {
            headers["Authorization"] = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
            return headers
        }
        val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", java.util.Locale.ROOT)
            .withZone(ZoneOffset.UTC).format(now)
        val date = timestamp.take(8)
        headers["x-amz-date"] = timestamp
        headers["x-amz-content-sha256"] = hash
        val names = headers.keys.joinToString(";")
        val lines = headers.entries.joinToString("") { "${it.key}:${it.value}\n" }
        val canonical = "$method\n$path\n\n$lines\n$names\n$hash"
        val scope = "$date/$region/s3/aws4_request"
        val algorithm = "AWS4-HMAC-SHA256"
        val signing = "$algorithm\n$timestamp\n$scope\n${sha256(canonical.toByteArray()).hex()}"
        var key = "AWS4$password".toByteArray()
        for (part in listOf(date, region, "s3", "aws4_request", signing)) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, mac.algorithm))
            key.fill(0)
            key = mac.doFinal(part.toByteArray())
        }
        headers["Authorization"] = "$algorithm Credential=$user/$scope, SignedHeaders=$names, Signature=${key.hex()}"
        key.fill(0)
        return headers
    }
}

internal class ColdRemote(
    private val destination: Destination,
    private val connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
    private val makeCollection: ((String) -> Unit)? = null,
    private val checkpoint: () -> Unit = {}
) {
    private val emptyHash = sha256(ByteArray(0)).hex()

    private fun <T> request(
        key: String, method: String, hash: String = emptyHash, range: String? = null,
        block: (HttpURLConnection) -> T
    ): T {
        checkpoint()
        require(key.matches(Regex("[0-9]{4}/[0-9a-f]{64}\\.agebin")))
        val uri = URI("${destination.base}/$key")
        val connection = connect(uri)
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.requestMethod = method
            connection.setRequestProperty("Accept-Encoding", "identity")
            destination.headers(method, uri.rawPath, hash, range).forEach { (name, value) ->
                if (name != "host") connection.setRequestProperty(name, value)
            }
            return block(connection)
        } finally {
            connection.disconnect()
        }
    }

    fun upload(key: String, length: Long, digest: ByteArray, input: InputStream) {
        require(length > 0 && digest.size == 32)
        if (destination.region.isEmpty()) (makeCollection ?: ::collection)(key.substringBefore('/'))
        val tag = request(key, "PUT", digest.hex()) { connection ->
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(length)
            val actual = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            connection.outputStream.use { out ->
                while (true) {
                    checkpoint()
                    val n = input.read(buffer)
                    if (n < 0) break
                    actual.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            check(actual.digest().contentEquals(digest))
            check(connection.responseCode in listOf(200, 201, 204))
            connection.getHeaderField("ETag")
        }
        request(key, "HEAD") {
            check(it.responseCode == 200 && it.contentLengthLong == length)
            val remote = it.getHeaderField("ETag")
            check(!tag.isNullOrBlank() && !tag.startsWith("W/") && tag == remote)
        }
        checkpoint()
    }

    fun range(key: String, offset: Long, count: Int, total: Long): ByteArray {
        require(count in 1..65552 && total >= count && offset in 0..total - count)
        val span = "$offset-${offset + count - 1}"
        return request(key, "GET", range = "bytes=$span") {
            check(it.responseCode == 206 && it.contentLengthLong == count.toLong())
            check(it.getHeaderField("Content-Range") == "bytes $span/$total")
            java.io.DataInputStream(it.inputStream).use { stream -> ByteArray(count).also(stream::readFully) }
        }
    }

    // HttpURLConnection rejects MKCOL. Use HTTP/1.1 with TLS hostname verification for this verb.
    private fun collection(year: String) {
        require(year.matches(Regex("[0-9]{4}")))
        checkpoint()
        val uri = destination.uri
        val path = "${uri.rawPath}/$year/"
        val auth = destination.headers("MKCOL", path, emptyHash, null).getValue("Authorization")
        val port = if (uri.port < 0) 443 else uri.port
        java.net.Socket().use { tcp ->
            tcp.connect(java.net.InetSocketAddress(uri.host, port), 10000)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket(tcp, uri.host, port, true) as SSLSocket).use { tls ->
                tls.soTimeout = 15000
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                val request = "MKCOL $path HTTP/1.1\r\nHost: ${destination.canonicalHost}\r\nAuthorization: $auth\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n"
                tls.outputStream.write(request.toByteArray())
                val status = ByteArray(12)
                java.io.DataInputStream(tls.inputStream).readFully(status)
                check(String(status).matches(Regex("HTTP/1\\.[01] (201|405)")))
            }
        }
    }
}

package com.melonhu.echovault

import com.melonhu.echovault.core.sync.*
import com.melonhu.echovault.playback.ChunkInputStream
import java.net.ServerSocket
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.time.Instant

class ColdBackupSyncTest {
    @Test
    fun sigV4CanonicalRange() {
        val destination = Destination(
            "https://examplebucket.s3.amazonaws.com", "example", ('A'..'Z').joinToString(""), "us-east-1"
        )
        val headers = destination.headers(
            "GET", "/test.txt", sha256(ByteArray(0)).hex(), "bytes=0-9", Instant.parse("2013-05-24T00:00:00Z")
        )
        // Independently computed with Python hashlib and hmac.
        assertEquals("6d213a8e5b4336531068e7e5c793b317caed4b560286f1879da4da39fd3d697f",
            headers.getValue("Authorization").substringAfter("Signature="))
        // Canonical host strips explicit :443 and lowercases host; access key allows '-' and '_'.
        val upperPort = Destination(
            "https://ExampleBucket.S3.AmazonAWS.com:443", "AKIA_test-01", ('A'..'Z').joinToString(""), "us-east-1"
        )
        assertEquals("examplebucket.s3.amazonaws.com", upperPort.canonicalHost)
        assertEquals("examplebucket.s3.amazonaws.com",
            upperPort.headers("GET", "/test.txt", sha256(ByteArray(0)).hex(), null)["host"])
    }

    @Test
    fun rangeStreamIsLazyAndBounded() {
        val requests = mutableListOf<Long>()
        val source = ByteArray(160000) { it.toByte() }
        ChunkInputStream(source.size.toLong()) { pos, count, output ->
            requests.add(pos)
            output.write(source, pos.toInt(), count)
        }.use {
            assertTrue(requests.isEmpty())
            assertArrayEquals(source, it.readBytes())
            assertEquals(listOf(0L, 65536L, 131072L), requests)
        }
    }

    @Test
    fun loopback() {
        val bytes = ByteArray(1000) { it.toByte() }
        val key = "2026/" + sha256(bytes).hex() + ".agebin"
        val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        val state = java.util.concurrent.atomic.AtomicInteger()
        val auth = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            repeat(14) {
                val socket = try { server.accept() } catch (_: java.net.SocketException) { return@thread }
                socket.use {
                    it.soTimeout = 5000
                    val input = java.io.DataInputStream(it.getInputStream())
                    fun line(): String = buildString {
                        while (true) {
                            val c = input.readUnsignedByte().toChar()
                            if (c == '\n') break
                            if (c != '\r') append(c)
                        }
                    }
                    val request = line()
                    val headers = generateSequence { line().ifEmpty { null } }
                        .associate { h -> h.substringBefore(':').lowercase() to h.substringAfter(':').trim() }
                    auth.add(headers.getValue("authorization"))
                    val out = it.getOutputStream()
                    fun reply(code: Int, length: Int, extra: String) {
                        val response = "HTTP/1.1 $code Test\r\nConnection: close\r\nContent-Length: $length\r\n$extra\r\n\r\n"
                        out.write(response.toByteArray())
                    }
                    when (request.substringBefore(' ')) {
                        "PUT" -> {
                            val body = ByteArray(bytes.size).also(input::readFully)
                            reply(if (body.contentEquals(bytes) && state.get() != 1) 201 else 500, 0, "ETag: one")
                        }
                        "HEAD" -> reply(200, bytes.size, if (state.get() == 2) "ETag: two" else "ETag: one")
                        "GET" -> {
                            check(headers["range"] == "bytes=100-109")
                            reply(if (state.get() == 3) 200 else 206, 10, "Content-Range: bytes 100-109/1000")
                            out.write(bytes, 100, 10)
                        }
                    }
                }
            }
        }
        try {
            for (region in listOf("", "us-east-1")) {
                state.set(0)
                val destination = Destination("https://example.invalid", "test", java.util.UUID.randomUUID().toString(), region)
                var created = false
                val remote = ColdRemote(destination, {
                    URL("http://127.0.0.1:${server.localPort}${it.path}").openConnection() as HttpURLConnection
                }, { year -> created = year == "2026" })
                fun put() = remote.upload(key, bytes.size.toLong(), sha256(bytes), bytes.inputStream())
                put()
                assertEquals(region.isEmpty(), created)
                assertArrayEquals(bytes.copyOfRange(100, 110), remote.range(key, 100, 10, 1000))
                for (failure in 1..2) {
                    state.set(failure)
                    assertThrows(IllegalStateException::class.java) { put() }
                }
                state.set(3)
                assertThrows(IllegalStateException::class.java) { remote.range(key, 100, 10, 1000) }
                assertTrue(auth.all { it.startsWith(if (region.isEmpty()) "Basic " else "AWS4-HMAC-SHA256 ") })
                auth.clear()
            }
        } finally {
            server.close()
            worker.join(1000)
        }
    }
}

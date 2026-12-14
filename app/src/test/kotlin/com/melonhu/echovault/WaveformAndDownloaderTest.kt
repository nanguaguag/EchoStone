package com.melonhu.echovault

import com.melonhu.echovault.core.ai.*
import com.melonhu.echovault.playback.*
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WaveformAndDownloaderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun rmsAndWipe() {
        val rms = RmsBins(64)
        rms.append(FloatArray(512), 512)
        rms.append(FloatArray(512) { .5f }, 512)
        val bins = rms.finish()
        assertEquals(64, bins.size)
        assertEquals(.08f, bins[31])
        assertEquals(1f, bins[32])
        val cache = WaveformEnvelopeExtractor()
        repeat(33) { cache.put(it.toString(), bins) }
        assertNull(cache.get("0"))
        assertSame(bins, cache.get("1"))
        cache.clear()
        assertNull(cache.get("1"))
        assertTrue(bins.all { it == 0f })
    }

    @Test fun urls() {
        for (asset in ModelManager.assets) {
            val src = ModelDownloadManager.source(asset)
            assertTrue(ModelDownloadManager.trusted(URL(src)))
            assertFalse("Model URL must be pinned, not /master/: $src", "/master/" in src)
        }
        for (cdn in listOf("us.gcp.cdn.hf.co", "eu.gcp.cdn.hf.co", "cas-server.xethub.hf.co")) {
            assertTrue(ModelDownloadManager.trusted(URL("https://$cdn/model.bin")))
        }
        assertFalse(ModelDownloadManager.trusted(URL("https://github.com.example.org/")))
        assertFalse(ModelDownloadManager.trusted(URL("https://us.gcp.cdn.hf.co.example.org/")))
        assertFalse(ModelDownloadManager.trusted(URL("http://github.com")))
        assertFalse(ModelDownloadManager.trusted(URL("https://example.org@github.com")))
    }

    private fun fixture(resume: Boolean, block: (HttpURLConnection) -> Unit) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val worker = thread {
                server.accept().use { client ->
                    client.soTimeout = 5000
                    client.getInputStream().bufferedReader().run { while (!readLine().isNullOrBlank()) Unit }
                    val reply = if (resume) "206 Partial Content\r\nContent-Range: bytes 1-2/3" else "200 OK"
                    val body = if (resume) "bc" else "abc"
                    client.getOutputStream().write(
                        "HTTP/1.1 $reply\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()
                    )
                }
            }
            val connection = URL("http://127.0.0.1:${server.localPort}/").openConnection() as HttpURLConnection
            connection.readTimeout = 5000
            try { block(connection) } finally { connection.disconnect(); worker.join(6000) }
        }
    }

    @Test fun progressResumeCancelAndMismatch() {
        val asset = ModelAsset("sample", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        val part = File(temp.root, "sample.part")
        part.writeText("a")
        var bytes = 0L
        fixture(true) { c -> ModelDownloadManager.transfer(c, part, 3, {}) { bytes = it } }
        assertEquals(3L, bytes)
        ModelManager.commitPart(temp.root, asset) {}
        fixture(false) { c ->
            assertThrows(CancellationException::class.java) {
                ModelDownloadManager.transfer(c, part, 3, {}) { throw CancellationException() }
            }
        }
        assertFalse(part.exists())
        part.writeText("xyz")
        assertThrows(java.io.IOException::class.java) { ModelManager.commitPart(temp.root, asset) {} }
        assertFalse(part.exists())
        assertEquals("abc", File(temp.root, "sample").readText())
    }

    @Test fun upstreamBundleWhenProvided() {
        val archive = File("build/fixtures/kws.tar.bz2")
        org.junit.Assume.assumeTrue(archive.isFile)
        ModelDownloadManager.installArchive(archive, temp.root) {}
        for (model in ModelManager.kws) assertEquals(model.size, File(temp.root, model.name).length())
    }
}

package com.melonhu.echovault.core.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

internal data class DownloadState(val bytes: Long, val total: Long, val label: String, val running: Boolean)

internal object ModelDownloadManager {
    private const val HF = "https://huggingface.co/"
    private const val RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/"
    private const val KWS = "sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01"
    private val archive = ModelAsset("kws.tar.bz2", 32654866,
        "b2f7c89690dc8ce4c6ed6afeab7cd800c36ad1421fb6b6302b4a4b194cf7f35f")
    private val hosts = setOf(
        "github.com", "raw.githubusercontent.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "huggingface.co", "cdn-lfs.huggingface.co", "cdn-lfs.hf.co",
        "cdn-lfs-us-1.hf.co", "cdn-lfs-eu-1.hf.co", "cas-bridge.xethub.hf.co",
        "cas-server.xethub.hf.co", "transfer.xethub.hf.co",
        "us.aws.cdn.hf.co", "eu.aws.cdn.hf.co", "us.gcp.cdn.hf.co", "eu.gcp.cdn.hf.co"
    )

    fun trusted(url: URL) = url.protocol == "https" && url.host in hosts && url.userInfo == null &&
        (url.port == -1 || url.port == 443)

    fun source(asset: ModelAsset): String = with(ModelManager) {
        when (asset) {
            sense, tokens -> HF + "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/" +
                "2365baeacb507f821a0c8120fcee3d484dba7a07/" + asset.name
            qwen -> HF + "Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/7dabda4d13d513e3e842b20f0d435c732f172cbe/" + asset.name
            bge, vocab -> HF + "Xenova/bge-small-zh-v1.5/resolve/75c43b069aac4d136ba6bc1122f995fedcfd2781/" +
                if (asset == bge) "onnx/model_quantized.onnx" else "vocab.txt"
            ced, labels -> HF + "k2-fsa/sherpa-onnx-ced-tiny-audio-tagging-2024-04-19/resolve/" +
                "efe3a5cfad74e56598d855d055006903adc00e38/" + if (asset == ced) "model.int8.onnx" else labels.name
            camp -> RELEASE + "speaker-recongition-models/" + camp.name
            silero -> "https://raw.githubusercontent.com/snakers4/silero-vad/57053ec6ef95ab4704d380e3ff5b98c2f093586c/src/silero_vad/data/silero_vad.onnx"
            in kws -> RELEASE + "kws-models/$KWS.tar.bz2"
            else -> error("Unknown model")
        }
    }

    fun payload(asset: ModelAsset) = if (asset in ModelManager.kws) archive else asset

    fun unmetered(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    fun fetch(
        dir: File,
        asset: ModelAsset,
        active: () -> Unit,
        onConnectionChanged: ((HttpURLConnection?) -> Unit)? = null,
        progress: (Long) -> Unit
    ) {
        var url = URL(source(asset))
        val target = payload(asset)
        Files.createDirectories(dir.toPath())
        val part = File(dir, target.name + ".part")
        if (part.length() > target.size) check(part.delete())
        check(dir.usableSpace > target.size - part.length() + 16000000)
        if (part.length() != target.size) {
            var completed = false
            for (hop in 0..5) {
                active()
                require(trusted(url))
                val connection = url.openConnection() as HttpURLConnection
                onConnectionChanged?.invoke(connection)
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15000
                    connection.readTimeout = 15000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
                    if (connection.responseCode in listOf(301, 302, 303, 307, 308)) {
                        url = URL(url, checkNotNull(connection.getHeaderField("Location")))
                        continue
                    }
                    transfer(connection, part, target.size, active, progress)
                    completed = true
                    break
                } finally {
                    onConnectionChanged?.invoke(null)
                    connection.disconnect()
                }
            }
            if (!completed) throw java.io.IOException("Too many redirects")
        }
        check(part.length() == target.size)
        if (target != archive) return ModelManager.commitPart(dir, asset, active)
        try {
            installArchive(part, dir, active)
        } finally {
            part.delete()
        }
    }

    internal fun installArchive(part: File, dir: File, active: () -> Unit) {
        part.inputStream().use { ModelManager.verify(it, archive, checkActive = active) }
        val wanted = ModelManager.kws.associateBy {
            "$KWS/" + if (it == ModelManager.kwsTokens) "tokens.txt" else it.name
        }.toMutableMap()
        part.inputStream().buffered().use { source ->
            TarArchiveInputStream(BZip2CompressorInputStream(source)).use { tar ->
                while (wanted.isNotEmpty()) {
                    active()
                    val entry = checkNotNull(tar.nextEntry)
                    val item = wanted.remove(entry.name) ?: continue
                    require(entry.isFile && entry.size == item.size)
                    ModelManager.importVerified(dir, item) {
                        object : FilterInputStream(tar) {
                            override fun close() = Unit
                            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                                active()
                                return super.read(bytes, off, len)
                            }
                        }
                    }
                }
            }
        }
    }

    internal fun transfer(
        connection: HttpURLConnection, part: File, size: Long, active: () -> Unit, progress: (Long) -> Unit
    ) {
        val resume = connection.responseCode == 206
        if (resume) {
            require(connection.getHeaderField("Content-Range") == "bytes ${part.length()}-${size - 1}/$size")
        } else require(connection.responseCode == 200)
        var done = if (resume) part.length() else 0L
        try {
            connection.inputStream.use { input ->
                FileOutputStream(part, resume).use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        active()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        require(done <= size)
                        out.write(buffer, 0, n)
                        progress(done)
                    }
                    out.fd.sync()
                }
            }
            check(done == size)
        } catch (cancel: CancellationException) {
            part.delete()
            throw cancel
        }
    }
}

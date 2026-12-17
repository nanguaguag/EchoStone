package com.melonhu.echovault.core.ai

import com.melonhu.echovault.storage.StorageTierManager
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

internal fun optimalOnnxThreads(): Int {
    val cores = Runtime.getRuntime().availableProcessors()
    return when {
        cores >= 8 -> 4
        cores >= 4 -> 3
        else -> 2
    }.coerceAtMost(cores.coerceAtLeast(1))
}

internal data class ModelAsset(val name: String, val size: Long, val sha256: String)

internal class ModelManager(private val storage: StorageTierManager) {
    fun install(asset: ModelAsset, source: () -> InputStream) {
        require(asset in assets)
        val dir = storage.ceModelsDir()
        Files.createDirectories(dir.toPath())
        if (dir.usableSpace < asset.size + 8 * 1024 * 1024) throw IOException("Insufficient model space")
        importVerified(dir, asset, source)
    }

    fun installed(asset: ModelAsset) = File(storage.ceModelsDir(), asset.name).isFile

    fun modelPath(asset: ModelAsset): String = File(storage.ceModelsDir(), asset.name).path

    fun verified(asset: ModelAsset, forceFull: Boolean = false): File {
        val dir = storage.ceModelsDir()
        val file = File(dir, asset.name)
        if (!file.isFile || file.length() != asset.size) throw IOException("Model unavailable")
        val fastKey = computeFastFingerprint(file, asset.sha256)
        val cacheKey = "${file.path}::${asset.name}"
        if (!forceFull) {
            if (fastVerifyCache[cacheKey] == fastKey) return file
            if (readPersistedFingerprint(dir, asset.name) == fastKey) {
                fastVerifyCache[cacheKey] = fastKey
                return file
            }
        }
        file.inputStream().use { verify(it, asset) }
        fastVerifyCache[cacheKey] = fastKey
        writePersistedFingerprint(dir, asset.name, fastKey)
        return file
    }

    companion object {
        val sense = ModelAsset("model.int8.onnx", 239233841,
            "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51")
        val tokens = ModelAsset("tokens.txt", 315894,
            "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc")
        val silero = ModelAsset("silero_vad.onnx", 2204103,
            "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")
        val camp = ModelAsset("3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx", 28281165,
            "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b")
        val ced = ModelAsset("ced.int8.onnx", 6133417,
            "73aa22e783115f6a4ae169b36089907e07d0fd44795595eddea9c1bfc74cc945")
        val labels = ModelAsset("class_labels_indices.csv", 14675,
            "cdd1049833c4b86127c2773ac0d14a2754b6a6d0d1798002ed5c66e699708429")
        val encoder = ModelAsset("encoder-epoch-99-avg-1-chunk-16-left-64.int8.onnx", 4777666,
            "dd784973fc9d2fabb3b800d6dcd20fc3b0ca84f8e2415afe54b032878e447f4d")
        val decoder = ModelAsset("decoder-epoch-99-avg-1-chunk-16-left-64.int8.onnx", 181069,
            "ed83454004d5bd16d831eaf00adcd181ed7734886aab6ef440f3ffa5aa3cfe3b")
        val joiner = ModelAsset("joiner-epoch-99-avg-1-chunk-16-left-64.int8.onnx", 65242,
            "f79760052b87239e325f0567c752ad3130b30d92effb847d4307743c20c59a24")
        val kwsTokens = ModelAsset("kws.tokens.txt", 1627,
            "72316508d9119696145abc6f1f8cdc46287535c34e5ce7e595f845cb1499cf2e")
        val keywords = ModelAsset("keywords.txt", 286,
            "46de8c6834da501b0a2e39a2691b17fd74ea707930dd30fbc7cc69b3d396b93f")
        val kws = listOf(encoder, decoder, joiner, kwsTokens, keywords)
        val bge = ModelAsset("bge.quantized.onnx", 24010842,
            "15b717c382bcb518ba457b93ea6850ede7f4f1cd8937454aa06972366cd19bcc")
        val vocab = ModelAsset("bge.vocab.txt", 109540,
            "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c")
        val qwen = ModelAsset("qwen2.5-3b-instruct-q4_k_m.gguf", 2104932768L,
            "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d")
        val assets = listOf(sense, tokens, silero, camp, ced, labels, bge, vocab, qwen) + kws

        private const val VERIFY_CACHE_FILE = ".verified.cache"
        private const val FAST_SAMPLE_BYTES = 65536
        private val fastVerifyCache = ConcurrentHashMap<String, String>()
        private val verifyCacheLock = Any()

        internal fun invalidateCache(dir: File, asset: ModelAsset) {
            val file = File(dir, asset.name)
            fastVerifyCache.remove("${file.path}::${asset.name}")
            synchronized(verifyCacheLock) {
                val cacheFile = File(dir, VERIFY_CACHE_FILE)
                if (!cacheFile.isFile) return
                val props = Properties()
                runCatching { cacheFile.inputStream().use { props.load(it) } }
                if (props.remove(asset.name) != null) {
                    runCatching {
                        cacheFile.outputStream().use { props.store(it, null) }
                    }
                }
            }
        }

        private fun computeFastFingerprint(file: File, expectedSha256: String): String {
            val inode = runCatching { android.system.Os.stat(file.path).st_ino }.getOrDefault(0L)
            val len = file.length()
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(FAST_SAMPLE_BYTES)
            RandomAccessFile(file, "r").use { raf ->
                val headCount = minOf(len, FAST_SAMPLE_BYTES.toLong()).toInt()
                if (headCount > 0) {
                    raf.readFully(buf, 0, headCount)
                    digest.update(buf, 0, headCount)
                }
                if (len > FAST_SAMPLE_BYTES.toLong()) {
                    val tailCount = minOf(len - headCount, FAST_SAMPLE_BYTES.toLong()).toInt()
                    if (tailCount > 0) {
                        raf.seek(len - tailCount)
                        raf.readFully(buf, 0, tailCount)
                        digest.update(buf, 0, tailCount)
                    }
                }
            }
            val sampleHex = digest.digest().joinToString("") { "%02x".format(it) }
            return "$inode:$len:${file.lastModified()}:$sampleHex:$expectedSha256"
        }

        private fun readPersistedFingerprint(dir: File, name: String): String? = synchronized(verifyCacheLock) {
            val cacheFile = File(dir, VERIFY_CACHE_FILE)
            if (!cacheFile.isFile) return null
            val props = Properties()
            return runCatching {
                cacheFile.inputStream().use { props.load(it) }
                props.getProperty(name)
            }.getOrNull()
        }

        private fun writePersistedFingerprint(dir: File, name: String, value: String) = synchronized(verifyCacheLock) {
            val cacheFile = File(dir, VERIFY_CACHE_FILE)
            val props = Properties()
            if (cacheFile.isFile) {
                runCatching { cacheFile.inputStream().use { props.load(it) } }
            }
            props.setProperty(name, value)
            runCatching {
                val tmp = File(dir, "$VERIFY_CACHE_FILE.tmp")
                tmp.outputStream().use { out ->
                    props.store(out, null)
                    out.fd.sync()
                }
                Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }

        @Synchronized
        fun importVerified(dir: File, asset: ModelAsset, source: () -> InputStream) {
            require(asset.name.matches(Regex("[a-z0-9_.-]+")) && !asset.name.startsWith("."))
            dir.mkdirs()
            invalidateCache(dir, asset)
            val part = File(dir, asset.name + ".import.part")
            try {
                part.outputStream().use { out ->
                    source().use { verify(it, asset, out) }
                    out.fd.sync()
                }
                val target = File(dir, asset.name)
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                runCatching {
                    val fp = computeFastFingerprint(target, asset.sha256)
                    fastVerifyCache["${target.path}::${asset.name}"] = fp
                    writePersistedFingerprint(dir, asset.name, fp)
                }
            } finally {
                part.delete()
            }
        }

        @Synchronized
        fun commitPart(dir: File, asset: ModelAsset, checkActive: () -> Unit) {
            require(asset.name.matches(Regex("[a-z0-9_.-]+")) && !asset.name.startsWith("."))
            dir.mkdirs()
            invalidateCache(dir, asset)
            val part = File(dir, asset.name + ".part")
            try {
                part.inputStream().use { verify(it, asset, checkActive = checkActive) }
                checkActive()
                val target = File(dir, asset.name)
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                runCatching {
                    val fp = computeFastFingerprint(target, asset.sha256)
                    fastVerifyCache["${target.path}::${asset.name}"] = fp
                    writePersistedFingerprint(dir, asset.name, fp)
                }
            } catch (invalid: IOException) {
                part.delete()
                throw invalid
            }
        }

        internal fun verify(
            input: InputStream, asset: ModelAsset, out: OutputStream? = null, checkActive: () -> Unit = {}
        ) {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            var total = 0L
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > asset.size) throw IOException("Oversized model")
                digest.update(buffer, 0, count)
                out?.write(buffer, 0, count)
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (total != asset.size || hash != asset.sha256) throw IOException("Invalid model")
        }
    }
}

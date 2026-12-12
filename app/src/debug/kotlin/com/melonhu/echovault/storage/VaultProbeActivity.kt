package com.melonhu.echovault.storage

import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.SystemClock
import android.os.UserManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.crypto.ChunkedAesGcmCipher
import com.melonhu.echovault.crypto.DeSealingEnvelope
import com.melonhu.echovault.crypto.HotVaultKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import javax.crypto.KeyGenerator

/** Shell-only synthetic benchmark. No caller-supplied data, vault paths or microphone. */
internal class VaultProbeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val user = requireNotNull(getSystemService(UserManager::class.java))
                if (!user.isUserUnlocked) return@withContext
                val report = getSharedPreferences("vault_probe", MODE_PRIVATE)
                val started = SystemClock.elapsedRealtime()
                report.edit().clear().putLong("started", started).commit()
                val result = runCatching {
                    val root = Files.createTempDirectory(cacheDir.toPath(), "probe-").toFile()
                    try {
                        exercise(root, user)
                    } finally {
                        check(root.deleteRecursively())
                    }
                }
                val edit = report.edit().putBoolean("passed", result.isSuccess)
                result.getOrNull()?.let { times ->
                    edit.putLong("median_us", times[14]).putLong("p95_us", times[28])
                }
                edit.commit()
            }
            finish()
        }
    }

    private fun exercise(root: File, user: UserManager): List<Long> {
        val storage = StorageTierManager(root, { root }, { user.isUserUnlocked })
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val keys = HotVaultKeyManager.Keys(ChunkedAesGcmCipher(key), DeSealingEnvelope.newPair().private)
        storage.keys = { keys }
        val now = System.currentTimeMillis()
        val dbDir = storage.ceDatabaseDir().apply { check(mkdirs()) }
        val legacy = File(dbDir, "echovault.db")
        val files = listOf("old", "edge").map { File(storage.ceAudioRoot(), "2026-12-12/$it.opus.enc") }
        val sample = ByteArray(131072) { it.toByte() }
        SQLiteDatabase.openOrCreateDatabase(legacy, null).use { db ->
            val schema = assets.open("segment_schema.sql").bufferedReader().use { it.readText() }
            db.execSQL(SqlcipherSegmentStore.schemaStatements(schema).first())
            files.forEachIndexed { index, file ->
                file.parentFile?.mkdirs()
                file.outputStream().use { keys.audio.seal(sample.inputStream(), sample.size.toLong(), it) }
                db.execSQL(
                    "INSERT INTO audio_segments(id,segment_uuid,relative_path,storage_tier,source_type," +
                        "start_epoch_ms,duration_ms,sample_rate_hz,channels,size_bytes) " +
                        "VALUES(?,?,?,'CE_HOT','amb',?,1000,16000,1,?)",
                    arrayOf(index + 7, "probe$index", file.relativeTo(storage.ceAudioRoot()).path,
                        now - 901001 + index, file.length())
                )
            }
        }
        RandomAccessFile(files.last(), "r").use { file ->
            keys.audio.open(file).use {
                it.seek(65535)
                check(it.readBytes().contentEquals(sample.copyOfRange(65535, sample.size)))
            }
        }
        SqlcipherSegmentStore(this, storage).use { store ->
            check(store.findById(7)?.segmentUuid == "probe0" && store.findById(8)?.segmentUuid == "probe1")
            check(!legacy.exists())
            store.transcripts.insertUtterances("probe1", List(10000) {
                Utterance("probe1", it, 0, 1000, if (it % 200 == 0) "检索样本$it" else "合成数据$it")
            })
        }
        val header = ByteArray(16)
        RandomAccessFile(File(dbDir, "vault.db"), "r").use { it.readFully(header) }
        check(!header.decodeToString().startsWith("SQLite format"))
        return SqlcipherSegmentStore(this, storage).use { store ->
            fun search() = store.timeline("检索样本", null, null, null)
            check(search().size == 50)
            val times = List(30) {
                val start = SystemClock.elapsedRealtimeNanos()
                check(search().size == 50)
                (SystemClock.elapsedRealtimeNanos() - start) / 1000
            }
            RecentAudioShredder.purgeVault(storage.ceAudioRoot(), store, now)
            check(files.first().exists() && !files.last().exists())
            check(store.findById(7) != null && store.findById(8) == null)
            check(store.transcripts.utterancesForSegment("probe1").isEmpty() && search().isEmpty())
            times.sorted()
        }
    }
}

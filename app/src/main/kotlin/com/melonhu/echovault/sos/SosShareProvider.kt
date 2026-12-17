package com.melonhu.echovault.sos

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Only an explicit share action creates a short-lived, unguessable read grant. */
internal class SosShareProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "audio/ogg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val grant = grants[uri] ?: throw FileNotFoundException()
        if (mode != "r" || android.os.SystemClock.elapsedRealtime() > grant.second) throw FileNotFoundException()
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val storage = StorageTierManager.create(requireNotNull(context))
                val file = File(storage.ceAudioRoot(), grant.first)
                RandomAccessFile(file, "r").use { fd ->
                    storage.keys().audio.open(fd).use { input ->
                        input.copyTo(ParcelFileDescriptor.AutoCloseOutputStream(write))
                    }
                }
                write.close()
            } catch (_: Exception) {
                runCatching { write.closeWithError("Audio unavailable") }
            }
        }
        return read
    }

    private fun decryptedSize(relativePath: String): Long {
        val appContext = context ?: return 0L
        return runCatching {
            val storage = StorageTierManager.create(appContext)
            val file = File(storage.ceAudioRoot(), relativePath)
            if (!file.isFile) return 0L
            RandomAccessFile(file, "r").use { fd ->
                storage.keys().audio.open(fd).use { reader -> reader.length }
            }
        }.getOrDefault(0L)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): MatrixCursor? {
        val grant = grants[uri] ?: return null
        if (android.os.SystemClock.elapsedRealtime() > grant.second) {
            grants.remove(uri, grant)
            return null
        }
        val columns = projection?.takeIf { it.isNotEmpty() }
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val values = Array<Any?>(columns.size) { index ->
            when (columns[index]) {
                OpenableColumns.DISPLAY_NAME -> uri.lastPathSegment
                OpenableColumns.SIZE -> decryptedSize(grant.first)
                else -> null
            }
        }
        return MatrixCursor(columns).apply { addRow(values) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val grants = ConcurrentHashMap<Uri, Pair<String, Long>>()
        fun revokeAll() {
            grants.clear()
        }

        fun issue(paths: List<String>): ArrayList<Uri> {
            val now = android.os.SystemClock.elapsedRealtime()
            grants.entries.removeIf { it.value.second < now }
            return paths.mapIndexedTo(ArrayList()) { i, path ->
                require(path.matches(Regex("""\d{4}-\d{2}-\d{2}/\d{6}_\d{3}_sos_\d+\.opus\.enc""")))
                val uri = Uri.parse("content://${BuildConfig.APPLICATION_ID}.sos/${UUID.randomUUID()}/sos-$i.opus")
                grants[uri] = path to (now + 300000)
                uri
            }
        }
    }
}

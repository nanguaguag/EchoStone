package com.melonhu.echovault.boot

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.melonhu.echovault.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports a flashable Magisk / KernelSU / APatch module ZIP containing the current APK
 * and synced module scripts/permissions into the public Downloads folder via MediaStore.
 */
internal object MagiskModuleExporter {
    private val templateEntries = listOf(
        "module.prop",
        "customize.sh",
        "service.sh",
        "uninstall.sh",
        "system/etc/permissions/privapp-permissions-echovault.xml",
        "system/etc/sysconfig/echovault-sysconfig.xml"
    )

    suspend fun exportToDownloads(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            val sourceApk = File(app.applicationInfo.sourceDir)
            if (!sourceApk.isFile || !sourceApk.canRead()) {
                throw IOException("无法读取当前安装包")
            }
            val displayName = "EchoStone-magisk-${BuildConfig.VERSION_NAME}.zip"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法在下载目录创建文件")
            try {
                val out = resolver.openOutputStream(uri) ?: throw IOException("无法打开下载目录输出流")
                ZipOutputStream(BufferedOutputStream(out, 65536)).use { zip ->
                    zip.setLevel(Deflater.DEFAULT_COMPRESSION)
                    for (entryPath in templateEntries) {
                        zip.putNextEntry(ZipEntry(entryPath))
                        app.assets.open("magisk_template/$entryPath").use { input ->
                            input.copyTo(zip)
                        }
                        zip.closeEntry()
                    }
                    zip.putNextEntry(ZipEntry("system/priv-app/EchoVault/EchoVault.apk"))
                    sourceApk.inputStream().buffered(65536).use { input ->
                        input.copyTo(zip)
                    }
                    zip.closeEntry()
                }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                displayName
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }
    }
}

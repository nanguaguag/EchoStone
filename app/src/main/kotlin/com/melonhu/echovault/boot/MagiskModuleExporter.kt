package com.melonhu.echovault.boot

import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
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
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Exports a flashable Magisk / KernelSU / APatch module ZIP containing the current APK,
 * pre-extracted native libraries when extractNativeLibs is active, and synced scripts/permissions
 * into the public Downloads folder via MediaStore.
 */
internal object MagiskModuleExporter {
    internal const val PRODUCTION_APPLICATION_ID = "com.melonhu.echovault"

    private val templateEntries = listOf(
        "module.prop",
        "customize.sh",
        "service.sh",
        "uninstall.sh",
        "system/etc/permissions/privapp-permissions-echovault.xml",
        "system/etc/sysconfig/echovault-sysconfig.xml"
    )

    internal fun libArchDirForAbi(abi: String): String = when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "arm"
        else -> abi
    }

    internal fun selectPrimaryAbi(availableAbis: Set<String>, supportedAbis: Array<String>): String? {
        for (candidate in supportedAbis) {
            if (candidate in availableAbis) return candidate
        }
        return availableAbis.sorted().firstOrNull()
    }

    suspend fun exportToDownloads(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            if (BuildConfig.APPLICATION_ID != PRODUCTION_APPLICATION_ID || app.packageName != PRODUCTION_APPLICATION_ID) {
                throw IllegalStateException("仅支持生产包 ($PRODUCTION_APPLICATION_ID) 导出 Magisk 模块，当前为 ${app.packageName}")
            }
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

                    ZipFile(sourceApk).use { apkZip ->
                        val libEntries = apkZip.entries().asSequence()
                            .filter { !it.isDirectory && it.name.startsWith("lib/") && it.name.endsWith(".so") }
                            .toList()
                        val abisInApk = libEntries.mapNotNull { entry ->
                            entry.name.split('/').getOrNull(1)
                        }.toSet()
                        val chosenAbi = selectPrimaryAbi(abisInApk, Build.SUPPORTED_ABIS)
                        val extractFlag = (app.applicationInfo.flags and ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS) != 0
                        if (chosenAbi != null) {
                            val prefix = "lib/$chosenAbi/"
                            val chosenEntries = libEntries.filter { it.name.startsWith(prefix) }
                            val needsPreExtract = extractFlag || chosenEntries.any { it.method == ZipEntry.DEFLATED }
                            if (needsPreExtract) {
                                val libArch = libArchDirForAbi(chosenAbi)
                                val seen = HashSet<String>()
                                for (entry in chosenEntries) {
                                    val soName = entry.name.removePrefix(prefix)
                                    if (soName.isEmpty() || '/' in soName || !seen.add(soName)) continue
                                    zip.putNextEntry(ZipEntry("system/priv-app/EchoVault/lib/$libArch/$soName"))
                                    apkZip.getInputStream(entry).use { input ->
                                        input.copyTo(zip)
                                    }
                                    zip.closeEntry()
                                }
                            }
                        }
                    }
                }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                val savedName = resolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: displayName
                savedName
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }
    }
}

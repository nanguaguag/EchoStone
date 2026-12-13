package com.melonhu.echovault.audio

import android.content.Context
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.PowerManager
import com.melonhu.echovault.core.sync.sha256
import com.melonhu.echovault.crypto.atomicWrite
import java.io.File
import java.security.SecureRandom
import java.time.LocalTime

internal data class Scene(
    val bitrate: Int = 24000, val sleep: Boolean = false, val muted: Boolean = false
)

internal data class SceneRules(
    val bluetooth: Boolean = false, val automatic: Boolean = false, val economy: Boolean = false,
    val privateWifi: ByteArray? = null, val classroomWifi: ByteArray? = null,
    val classroomDevice: ByteArray? = null
)

/** No network names or device names are persisted in the rule file. */
internal class SceneAutomationEngine(private val context: Context) {
    private val file get() = File(context.createDeviceProtectedStorageContext().filesDir, "de_files/config/scenes")
    private var cached: ByteArray? = null
    private val salt: ByteArray get() {
        val data = file
        return if (data.isFile) data.inputStream().use { input ->
            ByteArray(32).also { java.io.DataInputStream(input).readFully(it) }
        } else cached ?: ByteArray(32).also(SecureRandom()::nextBytes).also { cached = it }
    }

    fun hash(name: String) = sha256(salt + name.trim().toByteArray())

    fun save(rules: SceneRules) {
        atomicWrite(file) { output ->
            val out = java.io.DataOutputStream(output)
            out.write(salt)
            out.writeBoolean(rules.bluetooth)
            out.writeBoolean(rules.automatic)
            out.writeBoolean(rules.economy)
            for (hash in listOf(rules.privateWifi, rules.classroomWifi, rules.classroomDevice)) {
                out.writeBoolean(hash != null)
                if (hash != null) {
                    require(hash.size == 32)
                    out.write(hash)
                }
            }
        }
    }

    fun load(): SceneRules {
        val target = file
        if (!target.isFile) return SceneRules()
        return target.inputStream().buffered().use {
            val input = java.io.DataInputStream(it)
            val fileSalt = ByteArray(32).also(input::readFully)
            cached = fileSalt
            fun optional() = if (input.readBoolean()) ByteArray(32).also(input::readFully) else null
            SceneRules(input.readBoolean(), input.readBoolean(), input.readBoolean(), optional(), optional(), optional())
        }
    }

    @Suppress("DEPRECATION")
    fun sample(rules: SceneRules, device: String?, foreground: String?): Scene {
        val wifi = if (rules.privateWifi != null || rules.classroomWifi != null) runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
                ?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }?.let(::hash)
        }.getOrNull() else null
        return resolve(
            rules, wifi, device?.let(::hash), foreground in meetingPackages,
            context.getSystemService(BatteryManager::class.java)?.isCharging == true,
            context.getSystemService(PowerManager::class.java)?.isInteractive == false,
            LocalTime.now().hour
        )
    }

    companion object {
        fun resolve(
            rules: SceneRules, wifi: ByteArray?, device: ByteArray?, meeting: Boolean,
            charging: Boolean, screenOff: Boolean, hour: Int, privateZone: Boolean = false
        ): Scene {
            if (privateZone || rules.privateWifi != null && (wifi == null || rules.privateWifi.contentEquals(wifi))) {
                return Scene(muted = true)
            }
            if (rules.automatic) {
                if (meeting || wifi != null && wifi.contentEquals(rules.classroomWifi) ||
                    device != null && device.contentEquals(rules.classroomDevice)
                ) return Scene(32000)
                if (charging && screenOff && (hour >= 22 || hour < 7)) return Scene(sleep = true)
            }
            return Scene(if (rules.economy) 16000 else 24000)
        }
    }
}

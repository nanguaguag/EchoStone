package com.melonhu.echovault.audio

import android.content.Context
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.PowerManager
import com.melonhu.echovault.core.sync.sha256
import com.melonhu.echovault.crypto.atomicWrite
import java.io.File
import java.security.SecureRandom
import java.time.LocalDateTime
import com.melonhu.echovault.boot.RecordingStartPolicy

internal class WeeklyClass(val day: Int, val start: Int, val end: Int) {
    init { require(day in 1..7 && start in 0..1439 && end in (start + 1)..1440) }
    fun active(time: LocalDateTime) = day == time.dayOfWeek.value &&
        time.hour * 60 + time.minute in start until end

    override fun toString() = "%d %02d:%02d-%02d:%02d".format(
        java.util.Locale.ROOT, day, start / 60, start % 60, end / 60, end % 60
    )

    companion object {
        fun parse(line: String): WeeklyClass {
            val (d, a, b, c, e) = line.trim().split(" ", ":", "-").also { require(it.size == 5) }.map {
                require(it.length in 1..2 && it.all(Char::isDigit))
                it.toInt()
            }
            require(b < 60 && e < 60)
            return WeeklyClass(d, a * 60 + b, c * 60 + e)
        }
    }
}

internal data class Scene(
    val bitrate: Int = 24000, val sleep: Boolean = false, val muted: Boolean = false
)

internal data class SceneRules(
    val bluetooth: Boolean = false, val automatic: Boolean = false, val economy: Boolean = false,
    val privateWifi: ByteArray? = null, val classroomWifi: ByteArray? = null,
    val classroomDevice: ByteArray? = null,
    val mapEnabled: Boolean = false, val zones: Set<String> = emptySet(),
    val classes: List<WeeklyClass> = emptyList()
)

/** No network names or device names are persisted in the rule file. */
internal class SceneAutomationEngine(private val context: Context) {
    private val sampler = PlaceSampler(context)
    fun currentCell() = sampler.read(salt).cell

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
            require(rules.zones.size <= 32 && rules.classes.size <= 32)
            out.writeBoolean(rules.mapEnabled)
            out.writeByte(rules.zones.size)
            rules.zones.forEach(out::writeUTF)
            out.writeByte(rules.classes.size)
            rules.classes.forEach { out.writeUTF(it.toString()) }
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
            val base = SceneRules(
                input.readBoolean(), input.readBoolean(), input.readBoolean(), optional(), optional(), optional()
            )
            when (val flag = input.read()) {
                -1 -> base
                0, 1 -> base.copy(
                    mapEnabled = flag == 1,
                    zones = List(input.readUnsignedByte()) { input.readUTF() }.toSet(),
                    classes = List(input.readUnsignedByte()) { WeeklyClass.parse(input.readUTF()) }
                )
                else -> error("Invalid scene version")
            }
        }
    }

    @Suppress("DEPRECATION")
    fun sample(rules: SceneRules, device: String?, foreground: String?): Scene {
        val now = LocalDateTime.now()
        val visible = rules.mapEnabled && !RecordingStartPolicy.isStealthModeInDePrefs(context)
        val place = if (visible || rules.zones.isNotEmpty()) sampler.read(salt) else Place()
        ContextAnchorProvider.update(if (visible) place else Place())
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val wifiConnected = cm?.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifi = if (wifiConnected && sampler.allowed() && (rules.privateWifi != null || rules.classroomWifi != null)) {
            runCatching {
                context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
                    ?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }?.let(::hash)
            }.getOrNull()
        } else null
        return resolve(
            rules, wifi, device?.let(::hash), foreground in meetingPackages,
            context.getSystemService(BatteryManager::class.java)?.isCharging == true,
            context.getSystemService(PowerManager::class.java)?.isInteractive == false,
            now.hour, rules.zones.isNotEmpty() && (place.cell == null || place.cell in rules.zones),
            rules.classes.any { it.active(now) }, wifiConnected
        )
    }

    companion object {
        fun resolve(
            rules: SceneRules, wifi: ByteArray?, device: ByteArray?, meeting: Boolean,
            charging: Boolean, screenOff: Boolean, hour: Int, privateZone: Boolean = false,
            scheduled: Boolean = false, wifiConnected: Boolean = true
        ): Scene {
            if (privateZone || (rules.privateWifi != null && wifiConnected &&
                    (wifi == null || rules.privateWifi.contentEquals(wifi)))
            ) {
                return Scene(muted = true)
            }
            if (scheduled) return Scene(32000)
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

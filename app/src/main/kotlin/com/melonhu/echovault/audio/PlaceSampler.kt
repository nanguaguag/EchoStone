package com.melonhu.echovault.audio

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.telephony.*
import com.melonhu.echovault.core.sync.sha256
import kotlin.math.roundToInt

internal class Place(
    val wifi: String? = null,
    val cell: String? = null,
    val latE5: Int? = null,
    val lonE5: Int? = null
)

internal fun placeKey(salt: ByteArray, kind: String, raw: String?): String? {
    val name = raw?.trim()?.removeSurrounding("\"")?.trim()
    if (name.isNullOrEmpty() || name.equals("<unknown ssid>", true)) return null
    return kind + sha256(salt + "$kind:$name".toByteArray()).take(16).joinToString("") { "%02x".format(it) }
}

internal fun cellArea(mcc: String?, mnc: String?, area: Int, id: Long): String? {
    if (mcc == null || mnc == null || mcc.length != 3 || mnc.length !in 2..3 ||
        !(mcc + mnc).all { it in '0'..'9' } || area !in 0..0xfffffe ||
        id !in 0 until (1L shl 36) || id == Int.MAX_VALUE.toLong()
    ) return null
    return "$mcc-$mnc-$area-${id shr 8}"
}

internal fun maySample(unlocked: Boolean, coarse: Boolean, fine: Boolean, background: Boolean) =
    unlocked && coarse && fine && background

/**
 * Passively reads hashed Wi-Fi/cell place fingerprints and last-known location coordinates
 * without active GPS polling (ADR-025). Sound Map renders local encrypted coordinates at default zoom 17.
 */
internal class PlaceSampler(private val context: Context) {
    private var last = -10000L
    private var cached = Place()
    private fun granted(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED

    fun allowed(): Boolean {
        val locationOn = context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
        return locationOn && maySample(
            context.getSystemService(UserManager::class.java)?.isUserUnlocked == true,
            granted(ACCESS_COARSE_LOCATION), granted(ACCESS_FINE_LOCATION), granted(ACCESS_BACKGROUND_LOCATION)
        )
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun read(salt: ByteArray): Place {
        if (!allowed()) {
            cached = Place()
            return cached
        }
        val now = SystemClock.elapsedRealtime()
        if (now - last < 10000) return cached
        last = now
        val wifi = runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        }.getOrNull()
        val cell = runCatching {
            context.getSystemService(TelephonyManager::class.java)?.allCellInfo.orEmpty()
                .filter { it.isRegistered }.mapNotNull {
                    val identity = when (it) {
                        is CellInfoLte -> it.cellIdentity
                        is CellInfoNr -> it.cellIdentity
                        is CellInfoGsm -> it.cellIdentity
                        is CellInfoWcdma -> it.cellIdentity
                        else -> null
                    }
                    when (val c = identity) {
                        is CellIdentityLte -> cellArea(c.mccString, c.mncString, c.tac, c.ci.toLong())
                        is CellIdentityNr -> cellArea(c.mccString, c.mncString, c.tac, c.nci)
                        is CellIdentityGsm -> cellArea(c.mccString, c.mncString, c.lac, c.cid.toLong())
                        is CellIdentityWcdma -> cellArea(c.mccString, c.mncString, c.lac, c.cid.toLong())
                        else -> null
                    }
                }.minOrNull()
        }.getOrNull()
        val coords = currentLastKnownCoords()
        cached = Place(placeKey(salt, "w", wifi), placeKey(salt, "c", cell), coords?.first, coords?.second)
        return cached
    }

    /**
     * Reads passive / last-known coordinates without waking GPS hardware (zero active battery drain).
     * Coordinates are kept strictly inside local encrypted SQLCipher storage.
     */
    @SuppressLint("MissingPermission")
    fun currentLastKnownCoords(): Pair<Int, Int>? {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        val fineOrCoarse = granted(ACCESS_FINE_LOCATION) || granted(ACCESS_COARSE_LOCATION)
        if (!unlocked || !fineOrCoarse) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        if (!lm.isLocationEnabled) return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val maxAgeMs = 6L * 3600_000L
        val nowMs = System.currentTimeMillis()
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) continue
            if (loc.latitude !in -85.0..85.0 || loc.longitude !in -180.0..180.0) continue
            if (loc.latitude == 0.0 && loc.longitude == 0.0) continue
            if (loc.time > 0L && nowMs - loc.time > maxAgeMs) continue
            if (best == null || loc.time > best.time) best = loc
        }
        val chosen = best ?: return null
        return (chosen.latitude * 100_000.0).roundToInt() to (chosen.longitude * 100_000.0).roundToInt()
    }
}

package com.melonhu.echovault.sos

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import java.util.Locale

internal object SosSmsFallback {
    fun allowed(online: Boolean, enabled: Boolean, number: String) =
        !online && enabled && number.matches(Regex("""\+?[0-9]{3,15}"""))

    fun excerpt(text: String): String {
        val count = text.codePointCount(0, text.length)
        return text.substring(text.offsetByCodePoints(0, (count - 50).coerceAtLeast(0)))
    }
}

internal object SosContextCollector {
    fun online(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    fun location(context: Context): String? {
        val hasFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val best = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).asSequence()
            .plus(runCatching { manager.getProviders(true) }.getOrDefault(emptyList()).asSequence())
            .distinct()
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .filter { loc -> now - loc.time in 0..900_000L }
            .maxByOrNull { it.time }
            ?: return null
        return String.format(Locale.ROOT, "%.3f, %.3f", best.latitude, best.longitude)
    }

    fun excerpt(context: Context): String {
        val storage = StorageTierManager.create(context)
        return SqlcipherSegmentStore(context, storage).use { store ->
            val recent = store.recentSegments(16)
                .firstOrNull { (it.flags and 4) == 0 && it.asrStatus == 1 }
                ?: return ""
            val text = store.transcripts.utterancesForSegment(recent.segmentUuid).joinToString(" ") { it.text }
            SosSmsFallback.excerpt(text)
        }
    }
}

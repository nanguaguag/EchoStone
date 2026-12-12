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
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val last = manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) ?: return null
        if (System.currentTimeMillis() - last.time !in 0..900000L) return null
        return String.format(Locale.ROOT, "%.3f, %.3f", last.latitude, last.longitude)
    }

    fun excerpt(context: Context): String {
        val storage = StorageTierManager.create(context)
        return SqlcipherSegmentStore(context, storage).use { store ->
            val recent = store.recentSegments(10).firstOrNull { it.asrStatus == 1 } ?: return ""
            val text = store.transcripts.utterancesForSegment(recent.segmentUuid).joinToString(" ") { it.text }
            SosSmsFallback.excerpt(text)
        }
    }
}

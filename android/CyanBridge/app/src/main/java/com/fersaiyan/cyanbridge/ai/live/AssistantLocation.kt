package com.fersaiyan.cyanbridge.ai.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * A one-line location for a memo's metadata, or null when the permission is not granted or no fix is
 * known. Reads the system's last known fix only: taking a new fix would wake GNSS for a file name.
 */
object AssistantLocation {
    private const val TAG = "AssistantLocation"

    fun snapshot(context: Context): String? {
        val appContext = context.applicationContext
        val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        return runCatching {
            val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            val best: Location? = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            ).mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }.maxByOrNull { it.time }
            best?.let {
                String.format(Locale.US, "%.5f, %.5f (±%dm)", it.latitude, it.longitude, (it.accuracy).toInt())
            }
        }.getOrElse { error ->
            Log.d(TAG, "No location for the memo: ${error.javaClass.simpleName}")
            null
        }
    }
}

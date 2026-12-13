package com.genieacs.client.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * LocationHelper Utility
 * Provides precise GPS acquisition, accuracy classification, and distance calculation
 * conforming to Phase 12 GPS Location Integrity directives.
 */
object LocationHelper {

    const val ACCURACY_THRESHOLD_METERS = 50.0f
    const val ACCURACY_OPTIMAL_METERS = 20.0f

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasFineLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun getLastKnownLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val fine = hasFineLocationPermission(context)

        var bestLocation: Location? = null
        try {
            val providers = lm.getProviders(true)
            for (provider in providers) {
                if (provider == LocationManager.GPS_PROVIDER && !fine) continue
                val loc = lm.getLastKnownLocation(provider) ?: continue
                if (bestLocation == null || (loc.accuracy > 0 && loc.accuracy < bestLocation.accuracy)) {
                    bestLocation = loc
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {}

        return bestLocation
    }

    @SuppressLint("MissingPermission")
    fun requestFreshLocation(
        context: Context,
        timeoutMs: Long = 8000L,
        onLocationReceived: (Location?) -> Unit
    ) {
        if (!hasLocationPermission(context)) {
            onLocationReceived(null)
            return
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            onLocationReceived(getLastKnownLocation(context))
            return
        }

        val fine = hasFineLocationPermission(context)
        val handler = Handler(Looper.getMainLooper())
        var isDelivered = false

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (!isDelivered) {
                    isDelivered = true
                    try { lm.removeUpdates(this) } catch (_: Exception) {}
                    onLocationReceived(location)
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        // Timeout fallback: if no fresh fix after timeoutMs, return last known or best
        val timeoutRunnable = Runnable {
            if (!isDelivered) {
                isDelivered = true
                try { lm.removeUpdates(listener) } catch (_: Exception) {}
                onLocationReceived(getLastKnownLocation(context))
            }
        }
        handler.postDelayed(timeoutRunnable, timeoutMs)

        try {
            if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
            } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, listener, Looper.getMainLooper())
            } else {
                handler.removeCallbacks(timeoutRunnable)
                onLocationReceived(getLastKnownLocation(context))
            }
        } catch (_: SecurityException) {
            handler.removeCallbacks(timeoutRunnable)
            onLocationReceived(getLastKnownLocation(context))
        } catch (_: Exception) {
            handler.removeCallbacks(timeoutRunnable)
            onLocationReceived(getLastKnownLocation(context))
        }
    }

    /**
     * Calculate straight-line distance between two GPS coordinates in meters.
     */
    fun calculateDistanceMeters(
        lat1: Double?,
        lon1: Double?,
        lat2: Double?,
        lon2: Double?
    ): Float? {
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) return null
        if (lat1 == 0.0 && lon1 == 0.0) return null
        if (lat2 == 0.0 && lon2 == 0.0) return null

        val results = FloatArray(1)
        try {
            Location.distanceBetween(lat1, lon1, lat2, lon2, results)
            return results[0]
        } catch (_: Exception) {
            return null
        }
    }

    /**
     * Human-readable accuracy status string.
     */
    fun getAccuracyDescription(accuracyMeters: Float): String {
        return when {
            accuracyMeters <= ACCURACY_OPTIMAL_METERS -> "Akurasi Tinggi (±${Math.round(accuracyMeters)}m)"
            accuracyMeters <= ACCURACY_THRESHOLD_METERS -> "Akurasi Cukup (±${Math.round(accuracyMeters)}m)"
            else -> "⚠️ Akurasi Rendah (±${Math.round(accuracyMeters)}m - Di atas 50m)"
        }
    }

    fun isAccuracyAcceptable(accuracyMeters: Float?): Boolean {
        if (accuracyMeters == null || accuracyMeters <= 0f) return true
        return accuracyMeters <= ACCURACY_THRESHOLD_METERS
    }
}

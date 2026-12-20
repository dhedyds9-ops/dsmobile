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

    class LocationRequestHandle internal constructor(
        private val onCancel: () -> Unit
    ) {
        @Volatile
        private var cancelled = false

        fun cancel() {
            if (!cancelled) {
                cancelled = true
                onCancel()
            }
        }

        val isCancelled: Boolean get() = cancelled
    }

    @SuppressLint("MissingPermission")
    fun requestFreshLocation(
        context: Context,
        timeoutMs: Long = 8000L,
        onLocationReceived: (Location?) -> Unit
    ): LocationRequestHandle {
        val appContext = context.applicationContext ?: context
        if (!hasLocationPermission(appContext)) {
            onLocationReceived(null)
            return LocationRequestHandle {}
        }

        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            onLocationReceived(getLastKnownLocation(appContext))
            return LocationRequestHandle {}
        }

        val fine = hasFineLocationPermission(appContext)
        val handler = Handler(Looper.getMainLooper())
        val isDelivered = java.util.concurrent.atomic.AtomicBoolean(false)
        var listenerRef: LocationListener? = null
        var timeoutRunnableRef: Runnable? = null

        fun cleanup() {
            timeoutRunnableRef?.let { handler.removeCallbacks(it) }
            timeoutRunnableRef = null
            listenerRef?.let {
                try {
                    lm.removeUpdates(it)
                } catch (_: Throwable) {}
            }
            listenerRef = null
        }

        val handle = LocationRequestHandle {
            isDelivered.set(true)
            cleanup()
        }

        fun deliver(location: Location?) {
            if (handle.isCancelled || !isDelivered.compareAndSet(false, true)) return
            cleanup()
            try {
                onLocationReceived(location)
            } catch (_: Throwable) {}
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                deliver(location)
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        listenerRef = listener

        // Timeout fallback: if no fresh fix after timeoutMs, return last known or best
        val timeoutRunnable = Runnable {
            deliver(getLastKnownLocation(appContext))
        }
        timeoutRunnableRef = timeoutRunnable
        handler.postDelayed(timeoutRunnable, timeoutMs)

        try {
            if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
            } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, listener, Looper.getMainLooper())
            } else {
                deliver(getLastKnownLocation(appContext))
            }
        } catch (_: SecurityException) {
            deliver(getLastKnownLocation(appContext))
        } catch (_: Throwable) {
            deliver(getLastKnownLocation(appContext))
        }

        return handle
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

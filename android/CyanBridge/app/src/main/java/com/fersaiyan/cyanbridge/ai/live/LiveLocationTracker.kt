package com.fersaiyan.cyanbridge.ai.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One moment of where the user is and which way the glasses look.
 *
 * [headingDeg] is the compass azimuth (0 = north, clockwise), i.e. the direction the camera faces —
 * the thing Gemini needs to line a shop front or a crossing up with the route. [bearingDeg] is the
 * GPS travel direction, which is only known while moving.
 */
data class LiveLocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float,
    val headingDeg: Float? = null,
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val atMs: Long = System.currentTimeMillis(),
    val address: String = "",
) {
    /** "35.07720, 128.06370" for prompts and tool answers. */
    fun coordinates(): String = String.format(Locale.US, "%.5f, %.5f", latitude, longitude)

    /** The whole line a prompt or the tool response uses. */
    fun describe(): String = buildString {
        append("위도 ")
        append(String.format(Locale.US, "%.5f", latitude))
        append(", 경도 ")
        append(String.format(Locale.US, "%.5f", longitude))
        append(", 오차 ±")
        append(accuracyM.roundToInt())
        append("m")
        if (address.isNotBlank()) append(", 주소 $address")
        headingDeg?.let { append(", 바라보는 방향 ${LiveLocationTracker.compassLabel(it)}쪽") }
        bearingDeg?.let { if (speedMps == null || speedMps > MOVING_SPEED_MPS) append(", 진행 방향 ${LiveLocationTracker.compassLabel(it)}쪽") }
        speedMps?.let { append(", 속도 "); append(String.format(Locale.US, "%.1f", it)); append("m/s") }
    }

    private companion object {
        const val MOVING_SPEED_MPS = 0.7f
    }
}

/**
 * 실시간 GPS·나침반 for 🧭 길안내: GPS and network fixes plus the compass azimuth, so a Live session can
 * combine "where I am, which way the camera looks" with what the camera sees.
 *
 * No Google Play Services: [LocationManager] and [SensorManager] are part of Android, so this works
 * on a bare Galaxy with nothing installed. Fixes go to [onFix] on the main thread; the Korean
 * address is looked up on a private looper whenever the user has moved far enough for it to change.
 */
class LiveLocationTracker(
    context: Context,
    private val onFix: (LiveLocationFix) -> Unit,
) : LocationListener, SensorEventListener {
    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val sensorManager =
        appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val geocodeThread = HandlerThread("w630-geocode").apply { start() }
    private val geocodeHandler = Handler(geocodeThread.looper)

    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)

    @Volatile
    private var azimuthDeg: Float? = null

    @Volatile
    private var address: String = ""

    @Volatile
    private var lastAddressAtMs = 0L

    @Volatile
    private var lastAddressLat = 0.0

    @Volatile
    private var lastAddressLng = 0.0

    @Volatile
    var lastFix: LiveLocationFix? = null
        private set

    @Volatile
    private var started = false

    /** Starts GPS + compass. False when location permission is missing (nothing else stops it). */
    fun start(): Boolean {
        if (!hasPermission(appContext)) return false
        if (started) return true
        started = true
        runCatching {
            val manager = locationManager ?: return@runCatching
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            for (provider in providers) {
                if (!manager.isProviderEnabled(provider)) continue
                manager.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, UPDATE_DISTANCE_M, this, Looper.getMainLooper())
            }
            // An indoor start (a mall, a subway concourse) has no GPS fix yet: the last known one is
            // better than "위치 확인 중" while the first real fix is on its way.
            val known = providers
                .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time }
            known?.let { onLocationChanged(it) }
        }.onFailure { error ->
            Log.w(TAG, "Location updates unavailable: ${error.javaClass.simpleName}")
        }
        startSensors()
        return true
    }

    fun stop() {
        started = false
        runCatching { locationManager?.removeUpdates(this) }
        stopSensors()
        runCatching { geocodeHandler.removeCallbacksAndMessages(null) }
        runCatching { geocodeThread.quitSafely() }
    }

    override fun onLocationChanged(location: Location) {
        if (!started) return
        val bearing = if (location.hasBearing()) location.bearing else null
        val speed = if (location.hasSpeed()) location.speed else null
        val fix = LiveLocationFix(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
            headingDeg = azimuthDeg,
            bearingDeg = bearing,
            speedMps = speed,
            atMs = location.time.takeIf { it > 0 } ?: System.currentTimeMillis(),
            address = address,
        )
        lastFix = fix
        onFix(fix)
        requestAddress(fix)
    }

    /** The compass turned: refresh the fix with the new facing direction. */
    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                runCatching {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientation)
                }.onSuccess {
                    // getOrientation returns radians; azimuth is measured clockwise from north.
                    val degrees = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    publishHeading(((degrees % 360f) + 360f) % 360f)
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravity, 0, 3)
                updateFromGravityAndField()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                updateFromGravityAndField()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    @Deprecated("Required by LocationListener on Android 10 and below.")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun publishHeading(degrees: Float) {
        val rounded = ((degrees + 2.5f) / 5f).toInt() * 5f
        val previous = azimuthDeg
        if (previous != null && kotlin.math.abs(previous - rounded) < 4f) return
        azimuthDeg = rounded
        val current = lastFix ?: return
        val updated = current.copy(headingDeg = rounded)
        lastFix = updated
        onFix(updated)
    }

    private fun updateFromGravityAndField() {
        if (gravity.all { it == 0f } || geomagnetic.all { it == 0f }) return
        runCatching {
            if (!SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) return
            SensorManager.getOrientation(rotationMatrix, orientation)
            val degrees = Math.toDegrees(orientation[0].toDouble()).toFloat()
            publishHeading(((degrees % 360f) + 360f) % 360f)
        }
    }

    private fun startSensors() {
        val manager = sensorManager ?: return
        val rotation = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        runCatching {
            if (rotation != null) {
                manager.registerListener(this, rotation, SensorManager.SENSOR_DELAY_UI)
            } else {
                // Devices without the fused rotation vector: the classic accelerometer + magnetometer pair.
                manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
                }
                manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
                    manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
                }
            }
        }.onFailure { Log.d(TAG, "No compass: ${it.javaClass.simpleName}") }
    }

    private fun stopSensors() {
        runCatching { sensorManager?.unregisterListener(this) }
    }

    /** Reverse geocoding is slow and rate-limited: only when the user has moved somewhere new. */
    private fun requestAddress(fix: LiveLocationFix) {
        val now = System.currentTimeMillis()
        val moved = metersBetween(lastAddressLat, lastAddressLng, fix.latitude, fix.longitude)
        if (lastAddressAtMs > 0 && now - lastAddressAtMs < ADDRESS_INTERVAL_MS && moved < ADDRESS_DISTANCE_M) return
        lastAddressAtMs = now
        lastAddressLat = fix.latitude
        lastAddressLng = fix.longitude
        geocodeHandler.post {
            val found = reverseGeocode(appContext, fix.latitude, fix.longitude)
            if (found.isNullOrBlank()) return@post
            address = found
            val current = lastFix ?: return@post
            val updated = current.copy(address = found)
            lastFix = updated
            Handler(Looper.getMainLooper()).post { if (started) onFix(updated) }
        }
    }

    companion object {
        private const val TAG = "LiveLocationTracker"
        private const val UPDATE_INTERVAL_MS = 2_000L
        private const val UPDATE_DISTANCE_M = 3f
        private const val ADDRESS_INTERVAL_MS = 60_000L
        private const val ADDRESS_DISTANCE_M = 150.0
        private val DIRECTION_NAMES = listOf("북", "북동", "동", "남동", "남", "남서", "서", "북서")

        fun hasPermission(context: Context): Boolean {
            val appContext = context.applicationContext
            val fine = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        /** "북", "북동" … for an azimuth in degrees. */
        fun compassLabel(degrees: Float): String {
            val normalized = ((degrees % 360f) + 360f) % 360f
            val index = (((normalized + 22.5f) / 45f).toInt()) % DIRECTION_NAMES.size
            return DIRECTION_NAMES[index]
        }

        /**
         * The system's last known fix, without waking GNSS. Used when a session asks where it is
         * before 🧭 길안내 has started the tracker.
         */
        fun lastKnown(context: Context): LiveLocationFix? {
            if (!hasPermission(context)) return null
            val appContext = context.applicationContext
            return runCatching {
                val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                    ?: return null
                listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER,
                ).mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
                    .maxByOrNull { it.time }
                    ?.let { location ->
                        LiveLocationFix(
                            latitude = location.latitude,
                            longitude = location.longitude,
                            accuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
                            bearingDeg = if (location.hasBearing()) location.bearing else null,
                            speedMps = if (location.hasSpeed()) location.speed else null,
                            atMs = location.time.takeIf { it > 0 } ?: System.currentTimeMillis(),
                            address = reverseGeocode(appContext, location.latitude, location.longitude).orEmpty(),
                        )
                    }
            }.getOrNull()
        }

        /** "사천시 사남면" — the two most specific parts of the Korean address, or null. */
        fun reverseGeocode(context: Context, latitude: Double, longitude: Double): String? = runCatching {
            val geocoder = Geocoder(context.applicationContext, Locale.KOREA)
            if (!Geocoder.isPresent()) return null
            @Suppress("DEPRECATION")
            val found: List<Address>? = geocoder.getFromLocation(latitude, longitude, 1)
            val address = found?.firstOrNull() ?: return null
            val parts = listOf(address.locality, address.subLocality, address.thoroughfare)
                .filterNotNull()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            parts.takeLast(2).joinToString(" ").ifBlank { address.getAddressLine(0).orEmpty() }
        }.getOrNull()

        /** Straight-line distance in metres between two fixes. */
        fun metersBetween(from: LiveLocationFix?, to: LiveLocationFix): Double {
            from ?: return Double.MAX_VALUE
            return metersBetween(from.latitude, from.longitude, to.latitude, to.longitude)
        }

        fun metersBetween(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            if (lat1 == 0.0 && lng1 == 0.0) return Double.MAX_VALUE
            val result = FloatArray(1)
            Location.distanceBetween(lat1, lng1, lat2, lng2, result)
            return result[0].toDouble()
        }
    }
}

package com.example.gps

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.osmdroid.util.GeoPoint

class LocationService : Service(), LocationListener {

    companion object {
        const val CHANNEL_ID = "GPS_Service_Channel"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "STOP_SERVICE"

        // StateFlow pentru a partaja datele cu UI-ul
        val isRecording = MutableStateFlow(false)
        val currentPoints = MutableStateFlow<List<GeoPoint>>(emptyList())
        val lastLocation = MutableStateFlow<Location?>(null)
        val totalDistance = MutableStateFlow(0.0) // metri
        val maxSpeed = MutableStateFlow(0f) // m/s
        val altitudeList = MutableStateFlow<List<Double>>(emptyList())
        val speedList = MutableStateFlow<List<Float>>(emptyList())
        val currentPois = MutableStateFlow<List<POI>>(emptyList())
        private val poiList = mutableListOf<POI>()

        fun addPoi(label: String, point: GeoPoint) {
            val poi = POI(
                routeId = 0, // Va fi setat la salvarea rutei
                label = label,
                latitude = point.latitude,
                longitude = point.longitude,
                timestamp = System.currentTimeMillis()
            )
            poiList.add(poi)
            currentPois.value = poiList.toList()
        }
    }

    private lateinit var locationManager: LocationManager
    private val points = mutableListOf<GeoPoint>()
    private val altitudes = mutableListOf<Double>()
    private val speeds = mutableListOf<Float>()
    private var distance = 0.0

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRecording()
            return START_NOT_STICKY
        }

        val notification = createNotification("Înregistrare activă...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        startRecording()
        return START_STICKY
    }

    private fun startRecording() {
        isRecording.value = true
        points.clear()
        altitudes.clear()
        speeds.clear()
        poiList.clear()
        distance = 0.0
        
        totalDistance.value = 0.0
        maxSpeed.value = 0f
        currentPoints.value = emptyList()
        altitudeList.value = emptyList()
        speedList.value = emptyList()
        currentPois.value = emptyList()

        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    private fun stopRecording() {
        isRecording.value = false
        locationManager.removeUpdates(this)
        
        stopForeground(true)
        stopSelf()
    }

    override fun onLocationChanged(location: Location) {
        lastLocation.value = location
        val geoPoint = GeoPoint(location.latitude, location.longitude)
        
        if (points.isNotEmpty()) {
            val lastPoint = points.last()
            val results = FloatArray(1)
            Location.distanceBetween(
                lastPoint.latitude, lastPoint.longitude,
                geoPoint.latitude, geoPoint.longitude,
                results
            )
            distance += results[0]
            totalDistance.value = distance
        }

        points.add(geoPoint)
        altitudes.add(location.altitude)
        speeds.add(location.speed)

        if (location.speed > maxSpeed.value) {
            maxSpeed.value = location.speed
        }

        currentPoints.value = points.toList()
        altitudeList.value = altitudes.toList()
        speedList.value = speeds.toList()

        updateNotification("Distanță: ${String.format("%.2f", distance / 1000)} km")
    }

    private fun createNotification(content: String): Notification {
        val stopIntent = Intent(this, LocationService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPendingIntent = PendingIntent.getActivity(this, 0, mainIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GPS Tracker")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(mainPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "STOP", stopPendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(content: String) {
        val notification = createNotification(content)
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "GPS Service Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onProviderDisabled(provider: String) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
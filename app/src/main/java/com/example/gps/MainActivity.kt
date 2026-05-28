package com.example.gps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var mapView: MapView
    private lateinit var locationManager: LocationManager
    private lateinit var db: AppDatabase

    private lateinit var btnStartStop: Button
    private lateinit var btnLoadLast: Button
    private lateinit var btnPoi: Button
    private lateinit var btnNightMode: ImageButton
    private lateinit var tvStatus: TextView
    private lateinit var tvTotalDistance: TextView
    private lateinit var tvAvgSpeed: TextView

    private lateinit var btnToggleDetails: TextView
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<LinearLayout>
    private lateinit var fabCenter: com.google.android.material.floatingactionbutton.FloatingActionButton
    private lateinit var tvLatitude: TextView
    private lateinit var tvLongitude: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvSatellites: TextView
    private lateinit var tvExtraInfo: TextView

    private var isRecording = false
    private var isViewingHistory = false
    private var isNightMode = false
    private val currentRoutePoints = mutableListOf<GeoPoint>()
    private var livePolyline = Polyline()

    private var myLocationMarker: Marker? = null
    private var lastKnownLocation: GeoPoint? = null

    private val gnssStatusCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) used++
                }
                tvSatellites.text = "Sateliți utilizați: $used (Total: ${status.satelliteCount})"
            }
        }
    } else null

    private var pendingGpxContent: String? = null
    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
            uri?.let {
                contentResolver.openOutputStream(it)?.use { outputStream ->
                    pendingGpxContent?.let { content ->
                        outputStream.write(content.toByteArray())
                        Toast.makeText(this, "GPX salvat cu succes!", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance()
            .load(this, getSharedPreferences("osm_prefs", Context.MODE_PRIVATE))
        setContentView(R.layout.activity_main)

        initViews()
        setupBottomSheet()
        setupMap()
        observeService()

        btnStartStop.setOnClickListener { toggleRecording() }
        btnLoadLast.setOnClickListener { showRouteHistoryDialog() }
        btnPoi.setOnClickListener { showAddPoiDialog() }
        btnNightMode.setOnClickListener { toggleNightMode() }

        fabCenter.setOnClickListener {
            lastKnownLocation?.let {
                mapView.controller.animateTo(it)
                isViewingHistory = false
            }
        }

        updateGpsStatus()
        checkGpsStatus()
        requestPermissions()
    }

    private fun initViews() {
        mapView = findViewById(R.id.mapView)
        btnStartStop = findViewById(R.id.btnStartStop)
        btnLoadLast = findViewById(R.id.btnLoadLast)
        btnPoi = findViewById(R.id.btnPoi)
        btnPoi.text = "Locații speciale"
        btnNightMode = findViewById(R.id.btnNightMode)
        loadNightModeIcon()
        tvStatus = findViewById(R.id.tvStatus)
        tvTotalDistance = findViewById(R.id.tvTotalDistance)
        tvAvgSpeed = findViewById(R.id.tvAvgSpeed)
        db = AppDatabase.getDatabase(this)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        tvLatitude = findViewById(R.id.tvLatitude)
        tvLongitude = findViewById(R.id.tvLongitude)
        tvDate = findViewById(R.id.tvDate)
        tvTime = findViewById(R.id.tvTime)
        tvSatellites = findViewById(R.id.tvSatellites)
        tvExtraInfo = findViewById(R.id.tvExtraInfo)
        btnToggleDetails = findViewById(R.id.btnToggleDetails)
        fabCenter = findViewById(R.id.fabCenter)
    }

    private fun setupBottomSheet() {
        val bottomSheet: LinearLayout = findViewById(R.id.bottomSheetDetails)
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        btnToggleDetails.setOnClickListener {
            bottomSheetBehavior.state =
                if (bottomSheetBehavior.state != BottomSheetBehavior.STATE_EXPANDED)
                    BottomSheetBehavior.STATE_EXPANDED else BottomSheetBehavior.STATE_COLLAPSED
        }

        bottomSheetBehavior.addBottomSheetCallback(object :
            BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                btnToggleDetails.text = if (newState == BottomSheetBehavior.STATE_EXPANDED)
                    "▼ ASCUNDE DETALII GPS ▼" else "▲ APASĂ PENTRU DETALII GPS LIVE ▲"
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                val totalHeight = bottomSheet.height - bottomSheetBehavior.peekHeight
                fabCenter.translationY = -(totalHeight * slideOffset)
            }
        })
    }

    private fun setupMap() {
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(17.0)
        livePolyline.outlinePaint.color = Color.parseColor("#1E88E5")
        livePolyline.outlinePaint.strokeWidth = 10f
        mapView.overlays.add(livePolyline)
    }

    private fun observeService() {
        lifecycleScope.launch {
            LocationService.isRecording.collectLatest { recording ->
                isRecording = recording
                updateUiState()
                if (!recording && currentRoutePoints.size > 2) {
                    showSaveRouteDialog()
                }
            }
        }

        lifecycleScope.launch {
            LocationService.currentPoints.collectLatest { points ->
                currentRoutePoints.clear()
                currentRoutePoints.addAll(points)
                livePolyline.setPoints(currentRoutePoints)
                mapView.invalidate()
            }
        }

        lifecycleScope.launch {
            LocationService.lastLocation.collectLatest { location ->
                location?.let { updateLiveDetails(it) }
            }
        }

        lifecycleScope.launch {
            LocationService.totalDistance.collectLatest { distance ->
                tvTotalDistance.text = String.format("Distanță: %.2f km", distance / 1000)
            }
        }

        lifecycleScope.launch {
            LocationService.speedList.collectLatest { speeds ->
                val avg = if (speeds.isEmpty()) 0.0 else speeds.average() * 3.6
                tvAvgSpeed.text = String.format("Viteză medie: %.2f km/h", avg)
            }
        }
    }

    private fun showSaveRouteDialog() {
        val input = EditText(this).apply { hint = "Nume rută (opțional)" }
        AlertDialog.Builder(this)
            .setTitle("Salvează Ruta")
            .setMessage("Dorești să salvezi acest traseu?")
            .setView(input)
            .setCancelable(false) // Nu lăsăm utilizatorul să ignore dialogul fără o alegere pentru a nu pierde datele
            .setPositiveButton("Salvează") { _, _ ->
                saveRoute(input.text.toString())
            }
            .setNegativeButton("Renunță") { _, _ ->
                resetLiveData()
            }
            .show()
    }

    private fun saveRoute(name: String) {
        val points = LocationService.currentPoints.value
        val poisToSave = LocationService.currentPois.value
        val avgSpeed =
            LocationService.speedList.value.let { if (it.isEmpty()) 0.0 else it.average() * 3.6 }
        val maxSpeed = LocationService.maxSpeed.value * 3.6
        val distance = LocationService.totalDistance.value

        if (points.isEmpty()) {
            Toast.makeText(this, "Nu există date de salvat.", Toast.LENGTH_SHORT).show()
            resetLiveData()
            return
        }

        val jsonArray = JSONArray()
        points.forEach { p ->
            jsonArray.put(JSONObject().apply { put("lat", p.latitude); put("lon", p.longitude) })
        }

        lifecycleScope.launch {
            val route = TrackedRoute(
                routeName = if (name.isBlank()) null else name,
                startTime = System.currentTimeMillis() - (points.size * 1000), // Aproximare
                endTime = System.currentTimeMillis(),
                avgSpeed = avgSpeed,
                maxSpeed = maxSpeed,
                distance = distance,
                coordinatesJson = jsonArray.toString()
            )
            val routeId = db.routeDao().insertRoute(route)

            poisToSave.forEach { poi ->
                db.poiDao().insertPoi(poi.copy(routeId = routeId))
            }

            Toast.makeText(this@MainActivity, "Rută salvată!", Toast.LENGTH_SHORT).show()
            resetLiveData()
        }
    }

    private fun resetLiveData() {
        // Curățăm harta
        clearHistoricalRouteFromMap()

        // Resetăm fluxurile de date din serviciu pentru a curăța UI-ul
        LocationService.totalDistance.value = 0.0
        LocationService.maxSpeed.value = 0f
        LocationService.currentPoints.value = emptyList()
        LocationService.altitudeList.value = emptyList()
        LocationService.speedList.value = emptyList()
        LocationService.currentPois.value = emptyList()
    }

    private fun showAddPoiDialog() {
        if (!isRecording) {
            Toast.makeText(this, "Locațiile speciale pot fi adăugate doar în timpul înregistrării active.", Toast.LENGTH_LONG).show()
            return
        }
        val loc = lastKnownLocation ?: return
        val input = EditText(this).apply { hint = "Nume locație" }
        AlertDialog.Builder(this)
            .setTitle("Adaugă locație specială")
            .setView(input)
            .setPositiveButton("Adaugă") { _, _ ->
                val label = input.text.toString().ifBlank { "Locație specială" }
                addPoiToMap(label, loc)
                LocationService.addPoi(label, loc)
            }
            .setNegativeButton("Anulează", null)
            .show()
    }

    private fun addPoiToMap(label: String, point: GeoPoint) {
        val poiMarker = Marker(mapView).apply {
            position = point
            this.title = label
            icon = createCircleMarkerDrawable(Color.parseColor("#FF9800"))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { marker, _ ->
                showPoiOptionsDialog(marker)
                true
            }
        }
        mapView.overlays.add(poiMarker)
        mapView.invalidate()
    }

    private fun showPoiOptionsDialog(marker: Marker) {
        val options = arrayOf("Editează nume", "Șterge locația")
        AlertDialog.Builder(this)
            .setTitle(marker.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val input = EditText(this).apply { setText(marker.title) }
                        AlertDialog.Builder(this).setTitle("Editează nume").setView(input)
                            .setPositiveButton("Salvează") { _, _ ->
                                marker.title = input.text.toString()
                                marker.showInfoWindow()
                            }.show()
                    }

                    1 -> {
                        mapView.overlays.remove(marker)
                        mapView.invalidate()
                    }
                }
            }.show()
    }

    private val sunIconUrl =
        "https://cdn-icons-png.flaticon.com/512/606/606795.png"
    private val moonIconUrl =
        "https://cdn-icons-png.flaticon.com/512/606/606807.png"

    private fun loadNightModeIcon() {
        val url = if (isNightMode) sunIconUrl else moonIconUrl
        Glide.with(this)
            .load(url)
            .into(btnNightMode)
    }

    private fun toggleNightMode() {
        isNightMode = !isNightMode

        // 1. Aplicare filtru pe hartă
        val matrix = if (isNightMode) {
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        } else null

        mapView.setTilesScaledToDpi(true)
        mapView.overlayManager.tilesOverlay.setColorFilter(
            if (matrix != null) ColorMatrixColorFilter(
                matrix
            ) else null
        )
        mapView.invalidate()

        // 2. Modificare culori UI (FAB și BottomSheet) - Grideschis
        val backgroundColor = if (isNightMode) Color.parseColor("#999999") else Color.WHITE
        val textColor = if (isNightMode) Color.WHITE else Color.BLACK

        findViewById<LinearLayout>(R.id.bottomSheetDetails).setBackgroundColor(backgroundColor)
        fabCenter.backgroundTintList = android.content.res.ColorStateList.valueOf(backgroundColor)
        //fabCenter.setColorFilter(if (isNightMode) Color.WHITE else Color.parseColor("#673AB7"))

        // Actualizare culori texte în detalii pentru contrast
        tvLatitude.setTextColor(textColor)
        tvLongitude.setTextColor(textColor)
        tvDate.setTextColor(textColor)
        tvTime.setTextColor(textColor)
        tvSatellites.setTextColor(textColor)

        // 3. Încărcarea iconiței externe folosind Glide
        loadNightModeIcon()

        Toast.makeText(
            this,
            if (isNightMode) "Mod noapte activat" else "Mod noapte dezactivat",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showRouteHistoryDialog() {
        lifecycleScope.launch {
            val routes = db.routeDao().getAllRoutes()
            if (routes.isEmpty()) {
                Toast.makeText(this@MainActivity, "Istoric gol.", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val listItems = routes.map {
                "${it.routeName ?: "Rută #${it.id}"} (${
                    String.format("%.2f km", it.distance / 1000)
                })"
            }.toTypedArray()

            AlertDialog.Builder(this@MainActivity)
                .setTitle("Istoric rute")
                .setItems(listItems) { _, which ->
                    val selectedRoute = routes[which]
                    displaySelectedRoute(selectedRoute)
                    Toast.makeText(
                        this@MainActivity,
                        "Ruta a fost afișată pe hartă.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .setNeutralButton("Golește hartă") { _, _ -> clearHistoricalRouteFromMap() }
                .setPositiveButton("Setări rute") { _, _ -> showDetailedHistoryManager(routes) }
                .show()
        }
    }

    private fun showDetailedHistoryManager(routes: List<TrackedRoute>) {
        val listItems = routes.map { it.routeName ?: "Rută #${it.id}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Gestionare rute (Export/Ștergere)")
            .setItems(listItems) { _, which ->
                showExportDialog(routes[which])
            }
            .setNegativeButton("Înapoi", null)
            .show()
    }

    private fun displaySelectedRoute(route: TrackedRoute) {
        val points = mutableListOf<GeoPoint>()
        val json = JSONArray(route.coordinatesJson)
        for (i in 0 until json.length()) {
            val o = json.getJSONObject(i)
            points.add(GeoPoint(o.getDouble("lat"), o.getDouble("lon")))
        }

        clearHistoricalRouteFromMap()
        val poly = Polyline().apply {
            outlinePaint.color = Color.GRAY
            outlinePaint.strokeWidth = 8f
            setPoints(points)
        }
        mapView.overlays.add(poly)
        drawRouteBoundsMarkers(points.first(), points.last())

        // Afișăm detaliile rutei istorice în UI
        tvTotalDistance.text = String.format("Distanță: %.2f km", route.distance / 1000)
        tvAvgSpeed.text = String.format("Viteză medie: %.2f km/h", route.avgSpeed)

        lifecycleScope.launch {
            val pois = db.poiDao().getPoisForRoute(route.id)
            pois.forEach { poi ->
                addPoiToMap(poi.label, GeoPoint(poi.latitude, poi.longitude))
            }
        }

        isViewingHistory = true
        mapView.controller.animateTo(points.first())
    }

    private fun showExportDialog(route: TrackedRoute) {
        AlertDialog.Builder(this)
            .setTitle("Opțiuni: ${route.routeName ?: "Rută #${route.id}"}")
            .setMessage("Ce dorești să faci cu această rută?")
            .setPositiveButton("Export GPX") { _, _ ->
                lifecycleScope.launch {
                    val pois = db.poiDao().getPoisForRoute(route.id)
                    val gpx = GPXExporter.generateGPX(
                        route.routeName,
                        route.startTime,
                        route.coordinatesJson,
                        pois
                    )
                    pendingGpxContent = gpx
                    val fileName = (route.routeName ?: "Ruta_${route.id}") + ".gpx"
                    createDocumentLauncher.launch(fileName)
                }
            }
            .setNegativeButton("Șterge din BD") { _, _ ->
                lifecycleScope.launch {
                    db.routeDao().deleteRoute(route.id)
                    clearHistoricalRouteFromMap()
                    Toast.makeText(this@MainActivity, "Ruta a fost ștearsă.", Toast.LENGTH_SHORT)
                        .show()
                }
            }
            .setNeutralButton("Închide", null)
            .show()
    }

    private fun clearHistoricalRouteFromMap() {
        // Corecție: Eliminăm TOATE overlay-urile și re-adăugăm cele esențiale
        mapView.overlays.clear()
        mapView.overlays.add(livePolyline)
        myLocationMarker?.let { mapView.overlays.add(it) }
        mapView.invalidate()
        isViewingHistory = false

        // Resetăm UI-ul pentru detalii traseu
        tvTotalDistance.text = "Distanță: 0.00 km"
        tvAvgSpeed.text = "Viteză medie: 0.00 km/h"
    }

    private fun drawRouteBoundsMarkers(start: GeoPoint, stop: GeoPoint) {
        mapView.overlays.add(Marker(mapView).apply {
            position = start; this.title = "START"; icon = createCircleMarkerDrawable(Color.GREEN)
        })
        mapView.overlays.add(Marker(mapView).apply {
            position = stop; this.title = "STOP"; icon = createCircleMarkerDrawable(Color.RED)
        })
        mapView.invalidate()
    }

    private fun createCircleMarkerDrawable(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(40, 40)
        setColor(color)
        setStroke(3, Color.WHITE)
    }

    private fun checkGpsStatus() {
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            AlertDialog.Builder(this).setTitle("GPS Dezactivat")
                .setMessage("Activați locația pentru a continua.")
                .setPositiveButton("Setări") { _, _ -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                .setNegativeButton("Ieșire") { _, _ -> finish() }.show()
        }
        updateGpsStatus()
    }

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 100)
    }

    private fun startPassiveLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 2f, this)
        }
    }

    private fun updateGpsStatus() {
        val isGpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        tvStatus.text = "Status GPS: ${if (isGpsEnabled) "Activat" else "Dezactivat"}"
        tvStatus.setTextColor(if (isGpsEnabled) Color.parseColor("#2E7D32") else Color.RED)
    }

    private fun updateLiveDetails(location: Location) {
        val geoPoint = GeoPoint(location.latitude, location.longitude)
        lastKnownLocation = geoPoint

        if (myLocationMarker == null) {
            myLocationMarker = Marker(mapView).apply {
                icon = createCircleMarkerDrawable(Color.parseColor("#00E5FF"))
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = "Poziția ta actuală"
            }
            mapView.overlays.add(myLocationMarker)
        }
        myLocationMarker?.position = geoPoint

        tvLatitude.text = String.format(Locale.US, "Latitudine: %.6f", location.latitude)
        tvLongitude.text = String.format(Locale.US, "Longitudine: %.6f", location.longitude)

        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
        val dateStr = sdf.format(Date(location.time)).split(" ")
        tvDate.text = "Data: ${dateStr[0]}"
        tvTime.text = "Ora: ${dateStr[1]}"

        val speedKmH = (location.speed * 3.6).toInt()
        tvExtraInfo.text = "Viteză: $speedKmH km/h | Altitudine: ${location.altitude.toInt()}m"
    }

    private fun toggleRecording() {
        if (!isRecording) {
            val intent = Intent(this, LocationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            clearHistoricalRouteFromMap()
        } else {
            // Trimitem un intent cu acțiunea STOP către serviciu pentru a-l opri corect
            val intent = Intent(this, LocationService::class.java).apply {
                action = LocationService.ACTION_STOP
            }
            startService(intent)
        }
    }

    private fun updateUiState() {
        if (isRecording) {
            btnStartStop.text = "STOP"
            btnStartStop.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.RED))
        } else {
            btnStartStop.text = "START"
            btnStartStop.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(
                    Color.parseColor("#4CAF50")
                )
            )
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        checkGpsStatus()
        startPassiveLocationUpdates()
        updateGpsStatus()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && gnssStatusCallback != null) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    locationManager.registerGnssStatusCallback(mainExecutor, gnssStatusCallback)
                } else {
                    locationManager.registerGnssStatusCallback(
                        gnssStatusCallback,
                        Handler(Looper.getMainLooper())
                    )
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        if (!isRecording) locationManager.removeUpdates(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && gnssStatusCallback != null) {
            locationManager.unregisterGnssStatusCallback(gnssStatusCallback)
        }
    }

    override fun onLocationChanged(l: Location) {
        updateLiveDetails(l)
        updateGpsStatus()
    }

    override fun onProviderDisabled(p: String) {
        if (p == LocationManager.GPS_PROVIDER) {
            checkGpsStatus()
            updateGpsStatus()
        }
    }

    override fun onProviderEnabled(p: String) {
        if (p == LocationManager.GPS_PROVIDER) {
            updateGpsStatus()
        }
    }
}
package com.example.gps

import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.*

object GPXExporter {

    fun generateGPX(routeName: String?, startTime: Long, coordinatesJson: String, pois: List<POI> = emptyList()): String {
        val name = routeName ?: "Ruta_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date(startTime))}"
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"GPS_App\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata>\n")
        sb.append("    <name>$name</name>\n")
        sb.append("    <time>${sdf.format(Date(startTime))}</time>\n")
        sb.append("  </metadata>\n")

        // Adăugăm POI-urile ca waypoints
        pois.forEach { poi ->
            sb.append("  <wpt lat=\"${poi.latitude}\" lon=\"${poi.longitude}\">\n")
            sb.append("    <name>${poi.label}</name>\n")
            sb.append("    <time>${sdf.format(Date(poi.timestamp))}</time>\n")
            sb.append("  </wpt>\n")
        }

        sb.append("  <trk>\n")
        sb.append("    <name>$name</name>\n")
        sb.append("    <trkseg>\n")

        val jsonArray = JSONArray(coordinatesJson)
        for (i in 0 until jsonArray.length()) {
            val point = jsonArray.getJSONObject(i)
            val lat = point.getDouble("lat")
            val lon = point.getDouble("lon")
            sb.append("      <trkpt lat=\"$lat\" lon=\"$lon\"></trkpt>\n")
        }

        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>")

        return sb.toString()
    }
}
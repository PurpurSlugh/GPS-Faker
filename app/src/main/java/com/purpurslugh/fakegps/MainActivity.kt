package com.purpurslugh.fakegps

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var map: MapView
    private lateinit var marker: Marker
    private lateinit var coordsText: TextView
    private lateinit var startBtn: Button
    private lateinit var speedSpinner: Spinner

    private var selected = GeoPoint(MockLocationService.currentLat, MockLocationService.currentLon)
    private val ui = Handler(Looper.getMainLooper())

    // nome, metri al secondo
    private val speeds = listOf(
        "🚶 Camminata (5 km/h)" to 1.4,
        "🏃 Corsa (11 km/h)" to 3.0,
        "🚲 Bici (20 km/h)" to 5.5,
        "🚗 Auto (50 km/h)" to 14.0,
        "🚀 Turbo (120 km/h)" to 33.0
    )

    private val refresher = object : Runnable {
        override fun run() {
            if (MockLocationService.isRunning) {
                val p = GeoPoint(MockLocationService.currentLat, MockLocationService.currentLon)
                marker.position = p
                selected = p
                updateCoords()
                map.invalidate()
            }
            updateButton()
            ui.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        setContentView(R.layout.activity_main)

        map = findViewById(R.id.map)
        coordsText = findViewById(R.id.coords)
        startBtn = findViewById(R.id.startBtn)
        speedSpinner = findViewById(R.id.speed)
        val search = findViewById<EditText>(R.id.search)

        setupMap()

        speedSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, speeds.map { it.first }
        )
        speedSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                if (MockLocationService.isRunning) sendToService(MockLocationService.ACTION_SPEED) {
                    putExtra(MockLocationService.EXTRA_SPEED, speeds[pos].second)
                }
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.goBtn).setOnClickListener { doSearch(search) }
        search.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { doSearch(search); true } else false
        }

        startBtn.setOnClickListener {
            if (MockLocationService.isRunning) stopMock() else startMock()
        }
        findViewById<Button>(R.id.joyBtn).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) askOverlay()
            else if (MockLocationService.isRunning) sendToService(MockLocationService.ACTION_TOGGLE_JOYSTICK)
            else toast(getString(R.string.start_first))
        }
        findViewById<Button>(R.id.devBtn).setOnClickListener { openDevSettings() }

        askPermissions()
        updateCoords()
    }

    // ------------------------------------------------------------------ map

    private fun setupMap() {
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.controller.setZoom(16.0)
        map.controller.setCenter(selected)

        marker = Marker(map).apply {
            position = selected
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = getString(R.string.fake_position)
            isDraggable = true
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                override fun onMarkerDrag(m: Marker) {}
                override fun onMarkerDragStart(m: Marker) {}
                override fun onMarkerDragEnd(m: Marker) { moveTo(m.position, center = false) }
            })
        }
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean = false
            override fun longPressHelper(p: GeoPoint): Boolean { moveTo(p, center = false); return true }
        }))
        map.overlays.add(marker)
    }

    /** Sposta il punto selezionato; se il servizio è attivo, ti "teletrasporta" subito. */
    private fun moveTo(p: GeoPoint, center: Boolean) {
        selected = p
        marker.position = p
        if (center) map.controller.animateTo(p)
        map.invalidate()
        updateCoords()
        if (MockLocationService.isRunning) {
            sendToService(MockLocationService.ACTION_TELEPORT) {
                putExtra(MockLocationService.EXTRA_LAT, p.latitude)
                putExtra(MockLocationService.EXTRA_LON, p.longitude)
            }
            toast(getString(R.string.teleported))
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateCoords() {
        coordsText.text = String.format(Locale.US, "%.6f, %.6f", selected.latitude, selected.longitude)
    }

    // --------------------------------------------------------------- search

    private fun doSearch(input: EditText) {
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)

        // 1) coordinate "lat, lon"
        val parts = q.split(",", " ").filter { it.isNotBlank() }
        if (parts.size == 2) {
            val lat = parts[0].toDoubleOrNull()
            val lon = parts[1].toDoubleOrNull()
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                moveTo(GeoPoint(lat, lon), center = true)
                return
            }
        }
        // 2) indirizzo / nome di un posto
        if (!Geocoder.isPresent()) { toast(getString(R.string.err_geocoder)); return }
        Thread {
            val result = try {
                @Suppress("DEPRECATION")
                Geocoder(this, Locale.getDefault()).getFromLocationName(q, 1)?.firstOrNull()
            } catch (e: Exception) { null }
            runOnUiThread {
                if (result == null) toast(getString(R.string.err_not_found))
                else moveTo(GeoPoint(result.latitude, result.longitude), center = true)
            }
        }.start()
    }

    // ---------------------------------------------------------- start/stop

    private fun startMock() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            askPermissions(); return
        }
        if (!Settings.canDrawOverlays(this)) toast(getString(R.string.err_overlay))
        val i = Intent(this, MockLocationService::class.java).apply {
            action = MockLocationService.ACTION_START
            putExtra(MockLocationService.EXTRA_LAT, selected.latitude)
            putExtra(MockLocationService.EXTRA_LON, selected.longitude)
            putExtra(MockLocationService.EXTRA_SPEED, speeds[speedSpinner.selectedItemPosition].second)
        }
        ContextCompat.startForegroundService(this, i)
        ui.postDelayed({
            if (MockLocationService.lastError == "not_mock_app") showMockAppDialog()
        }, 800)
    }

    private fun stopMock() {
        sendToService(MockLocationService.ACTION_STOP)
    }

    private fun updateButton() {
        startBtn.text = getString(if (MockLocationService.isRunning) R.string.stop else R.string.start)
    }

    private fun sendToService(action: String, extras: Intent.() -> Unit = {}) {
        startService(Intent(this, MockLocationService::class.java).setAction(action).apply(extras))
    }

    // ----------------------------------------------------------- permissions

    private fun askPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun askOverlay() {
        AlertDialog.Builder(this)
            .setTitle(R.string.overlay_title)
            .setMessage(R.string.overlay_msg)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showMockAppDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.mock_title)
            .setMessage(R.string.mock_msg)
            .setPositiveButton(R.string.open_settings) { _, _ -> openDevSettings() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openDevSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: Exception) {
            toast(getString(R.string.err_dev_options))
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        map.onResume()
        ui.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        ui.removeCallbacks(refresher)
    }
}

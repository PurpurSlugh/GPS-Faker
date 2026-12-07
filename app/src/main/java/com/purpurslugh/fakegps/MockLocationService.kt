package com.purpurslugh.fakegps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Servizio in primo piano che "inietta" la posizione finta nei provider GPS e rete
 * e gestisce il joystick flottante per camminare.
 */
class MockLocationService : Service() {

    companion object {
        const val ACTION_START = "com.purpurslugh.fakegps.START"
        const val ACTION_STOP = "com.purpurslugh.fakegps.STOP"
        const val ACTION_TELEPORT = "com.purpurslugh.fakegps.TELEPORT"
        const val ACTION_SPEED = "com.purpurslugh.fakegps.SPEED"
        const val ACTION_TOGGLE_JOYSTICK = "com.purpurslugh.fakegps.TOGGLE_JOYSTICK"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_SPEED = "speed"

        private const val CHANNEL_ID = "fake_gps"
        private const val NOTIF_ID = 42
        private const val TICK_MS = 200L
        private const val METERS_PER_DEG_LAT = 111_320.0

        @Volatile var isRunning = false; private set
        @Volatile var currentLat = 45.8833; private set   // valori di partenza qualsiasi
        @Volatile var currentLon = 8.7333; private set
        @Volatile var lastError: String? = null; private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private lateinit var fused: FusedLocationProviderClient
    private var fusedOk = false
    private val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)

    private var speedMs = 1.4          // m/s (camminata)
    private var bearing = 0f
    private var joyX = 0f              // -1..1 (destra positivo)
    private var joyY = 0f              // -1..1 (giù positivo)
    private var altitude = 250.0

    private var overlay: View? = null
    private lateinit var wm: WindowManager

    private val ticker = object : Runnable {
        override fun run() {
            step()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fused = LocationServices.getFusedLocationProviderClient(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                currentLat = intent.getDoubleExtra(EXTRA_LAT, currentLat)
                currentLon = intent.getDoubleExtra(EXTRA_LON, currentLon)
                speedMs = intent.getDoubleExtra(EXTRA_SPEED, speedMs)
                startMocking()
            }
            ACTION_TELEPORT -> {
                currentLat = intent.getDoubleExtra(EXTRA_LAT, currentLat)
                currentLon = intent.getDoubleExtra(EXTRA_LON, currentLon)
                pushLocation(moving = false)
            }
            ACTION_SPEED -> speedMs = intent.getDoubleExtra(EXTRA_SPEED, speedMs)
            ACTION_TOGGLE_JOYSTICK -> if (overlay == null) showJoystick() else hideJoystick()
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------- mocking

    private fun startMocking() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        try {
            providers.forEach { addProvider(it) }
            lastError = null
        } catch (e: SecurityException) {
            lastError = "not_mock_app"
            Toast.makeText(this, getString(R.string.err_mock_app), Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        enableFusedMock()
        isRunning = true
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        showJoystick()
    }

    /** Servizi Google (fused provider): è la fonte usata da Bump, Maps, Instagram ecc. */
    @SuppressLint("MissingPermission")
    private fun enableFusedMock() {
        try {
            fused.setMockMode(true)
                .addOnSuccessListener { fusedOk = true }
                .addOnFailureListener { fusedOk = false }
        } catch (_: Exception) { fusedOk = false }
    }

    @Suppress("DEPRECATION")
    private fun addProvider(name: String) {
        try { lm.removeTestProvider(name) } catch (_: Exception) {}
        lm.addTestProvider(
            name,
            false, false, false, false,
            true, true, true,
            Criteria.POWER_LOW, Criteria.ACCURACY_FINE
        )
        lm.setTestProviderEnabled(name, true)
    }

    private fun step() {
        val mag = hypot(joyX, joyY).coerceAtMost(1f)
        val moving = mag > 0.08f
        if (moving) {
            val dist = speedMs * mag * (TICK_MS / 1000.0)
            val east = joyX / mag * dist
            val north = -joyY / mag * dist
            currentLat += north / METERS_PER_DEG_LAT
            currentLon += east / (METERS_PER_DEG_LAT * cos(Math.toRadians(currentLat)))
            bearing = ((Math.toDegrees(atan2(east, north)) + 360) % 360).toFloat()
        }
        pushLocation(moving)
    }

    private fun pushLocation(moving: Boolean) {
        if (!isRunning) return
        // piccolo "rumore" realistico: il GPS vero non è mai perfettamente fermo
        val jitterLat = (Random.nextDouble() - 0.5) * 0.6 / METERS_PER_DEG_LAT
        val jitterLon = (Random.nextDouble() - 0.5) * 0.6 /
                (METERS_PER_DEG_LAT * cos(Math.toRadians(currentLat)))
        altitude += (Random.nextDouble() - 0.5) * 0.2

        for (p in providers) {
            val loc = Location(p).apply {
                latitude = currentLat + jitterLat
                longitude = currentLon + jitterLon
                this.altitude = this@MockLocationService.altitude
                accuracy = if (p == LocationManager.GPS_PROVIDER) 3f + Random.nextFloat() * 3f else 12f
                speed = if (moving) (speedMs * hypot(joyX, joyY).coerceAtMost(1f)).toFloat() else 0f
                bearing = this@MockLocationService.bearing
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    bearingAccuracyDegrees = 5f
                    speedAccuracyMetersPerSecond = 0.5f
                    verticalAccuracyMeters = 4f
                }
            }
            try { lm.setTestProviderLocation(p, loc) } catch (_: Exception) {}
            if (p == LocationManager.GPS_PROVIDER && fusedOk) pushFused(loc)
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushFused(src: Location) {
        try {
            val f = Location(src).apply { provider = "fused" }
            fused.setMockLocation(f)
        } catch (_: Exception) {}
    }

    // --------------------------------------------------------------- joystick

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showJoystick() {
        if (overlay != null) return
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, getString(R.string.err_overlay), Toast.LENGTH_LONG).show()
            return
        }
        val dp = resources.displayMetrics.density
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = (16 * dp).toInt(); y = (120 * dp).toInt()
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val handle = TextView(this).apply {
            text = "⠿ sposta"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(Color.argb(170, 30, 30, 40))
            }
        }
        val joystick = JoystickView(this).apply {
            layoutParams = LinearLayout.LayoutParams((150 * dp).toInt(), (150 * dp).toInt())
            onMove = { x, y -> joyX = x; joyY = y }
        }
        container.addView(handle)
        container.addView(joystick)

        // trascina la maniglia per spostare il joystick sullo schermo
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; touchX = e.rawX; touchY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - touchX).toInt()
                    params.y = startY - (e.rawY - touchY).toInt()   // gravity BOTTOM: y cresce verso l'alto
                    wm.updateViewLayout(container, params)
                }
            }
            true
        }

        wm.addView(container, params)
        overlay = container
    }

    private fun hideJoystick() {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        joyX = 0f; joyY = 0f
    }

    // ----------------------------------------------------------- notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Fake GPS", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(ACTION_STOP), flags
        )
        val joy = PendingIntent.getService(
            this, 2, Intent(this, MockLocationService::class.java).setAction(ACTION_TOGGLE_JOYSTICK), flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.joystick), joy)
            .addAction(0, getString(R.string.stop), stop)
            .build()
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(ticker)
        hideJoystick()
        try { fused.setMockMode(false) } catch (_: Exception) {}
        fusedOk = false
        providers.forEach {
            try {
                lm.setTestProviderEnabled(it, false)
                lm.removeTestProvider(it)
            } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}

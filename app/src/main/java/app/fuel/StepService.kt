package app.fuel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Optional: watches the step counter all day, because Android gives no sensor readings to apps in the background.
 * Android ties this to a notification, but the service keeps running when notifications for Fuel are off, so
 * showing it is the user's choice (see NativeBridge.setStepsNotif).
 */
class StepService : Service(), SensorEventListener {
    private val h = Handler(Looper.getMainLooper())
    private var listening = false
    private var latest: Float? = null
    private val save = Runnable { flush() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        try {
            ServiceCompat.startForeground(this, 1, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0)
        } catch (e: Exception) { android.util.Log.w("Fuel", "step service refused", e); stopSelf(); return START_NOT_STICKY }
        if (!Steps.allDay(this) || !Steps.granted(this)) { stopSelf(); return START_NOT_STICKY }
        if (!listening) {
            val sm = getSystemService(SENSOR_SERVICE) as SensorManager
            // Readings may arrive up to 5 minutes late in batches, which lets the phone sleep. None are lost: it is a running total.
            listening = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 300_000_000) } ?: false
            if (!listening) { stopSelf(); return START_NOT_STICKY }
        }
        return START_STICKY
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (latest == null) h.postDelayed(save, 1000)          // a batch is one event per step: save once, not hundreds of times
        latest = e.values[0]
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun flush() { h.removeCallbacks(save); latest?.let { Steps.record(this, it); Steps.live = true }; latest = null }

    override fun onDestroy() {
        if (listening) (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        flush(); Steps.live = false
        super.onDestroy()
    }

    private fun notification() = run {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("steps", "Step counting", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        NotificationCompat.Builder(this, "steps").setSmallIcon(R.drawable.ic_steps).setContentTitle("Counting steps")
            .setOngoing(true).setSilent(true).setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
    }
}

/** Carry on after a restart of the phone or an update of the app. */
class StepStarter : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Steps.startService(c)
    }
}

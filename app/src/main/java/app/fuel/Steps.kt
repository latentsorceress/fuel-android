package app.fuel

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

data class StepState(val day: String, val base: Float, val carry: Float, val last: Float, val lastT: Long)
data class StepResult(val state: StepState, val closed: Int?)      // closed = final total of the previous day, when the day changed

/** The arithmetic, free of Android so it can be tested. The counter is a total since boot and restarts at 0.
 *  live = the counter has been watched without a gap since old.last, so that reading is exact however old it is. */
object StepMath {
    fun next(old: StepState?, raw: Float, now: Long, bootAt: Long, today: String, midnight: Long, repair: Boolean = false, live: Boolean = false): StepResult {
        if (old == null) return StepResult(StepState(today, raw, 0f, raw, now), null)
        val soFar = old.carry + (old.last - old.base).coerceAtLeast(0f)
        val rebooted = raw < old.last || (!live && bootAt > old.lastT)      // bootAt also moves when the clock is changed
        if (old.day != today) {
            val base = when {
                rebooted -> if (bootAt >= midnight) 0f else raw            // only a boot today makes the whole count today's
                old.last >= 0f && (live || old.lastT >= midnight - 90 * 60_000L) -> old.last      // snapshot from just before midnight
                else -> raw                                                // too stale to attribute
            }
            return StepResult(StepState(today, base, 0f, raw, now), soFar.toInt())
        }
        // One-time repair: earlier versions counted everything since a boot on a previous day as today's.
        if (repair && old.base == 0f && bootAt < midnight) return StepResult(StepState(today, raw, 0f, raw, now), null)
        return StepResult(if (rebooted) StepState(today, 0f, soFar, raw, now) else old.copy(last = raw, lastT = now), null)
    }
}

/**
 * Daily steps from the phone's step-counter sensor. The sensor is a running total since boot, so a day's steps are
 * (reading now - reading at the start of the day). A small background job snapshots it every ~15 minutes so the
 * midnight baseline is close, even if the app wasn't open.
 */
object Steps {
    private fun prefs(c: Context) = c.getSharedPreferences("fuel_steps", 0)

    fun granted(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    fun available(c: Context) = (c.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

    @Volatile var live = false                               // StepService is running and has had a reading

    /** Count all day with StepService. Off by default: the user turns it on in Settings. */
    fun allDay(c: Context) = prefs(c).getBoolean("allDay", false)
    fun setAllDay(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("allDay", on).apply()
        if (on) startService(c) else c.stopService(Intent(c, StepService::class.java))
    }
    fun startService(c: Context) {
        if (!allDay(c) || !available(c) || !granted(c)) return
        try { ContextCompat.startForegroundService(c, Intent(c, StepService::class.java)) }
        catch (e: Exception) { android.util.Log.w("Fuel", "step service not started", e) }     // tried again when the app opens
    }

    /** One reading of the cumulative counter; null if no sensor / no permission / no answer within 3 s. */
    fun read(c: Context, cb: (Float?) -> Unit) {
        val sm = c.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (s == null || !granted(c)) { cb(null); return }
        val h = Handler(Looper.getMainLooper())
        var done = false
        var got: Float? = null
        val l = object : SensorEventListener {
            // The first value can be a remembered, slightly old one: wait a moment for the current count.
            override fun onSensorChanged(e: SensorEvent) {
                val first = got == null; got = e.values[0]
                if (first) h.postDelayed({ if (!done) { done = true; sm.unregisterListener(this); cb(got) } }, 600)
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        try { sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL) } catch (e: SecurityException) { cb(null); return }
        h.postDelayed({ if (!done) { done = true; sm.unregisterListener(l); cb(null) } }, 3000)
    }

    @Synchronized fun record(c: Context, raw: Float) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val old = p.getString("day", null)?.let {
            StepState(it, p.getFloat("base", 0f), p.getFloat("carry", 0f), p.getFloat("last", -1f), p.getLong("lastT", 0L))
        }
        val ed = p.edit()
        val r = StepMath.next(old, raw, now, now - SystemClock.elapsedRealtime(), LocalDate.now().toString(),
            LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), repair = !p.getBoolean("repaired", false), live = live)
        r.closed?.let { ed.putInt("h_${old!!.day}", it) }
        val n = r.state
        ed.putString("day", n.day).putFloat("base", n.base).putFloat("carry", n.carry).putFloat("last", n.last).putLong("lastT", n.lastT)
            .putBoolean("repaired", true).apply()
    }

    fun today(c: Context): Int {
        val p = prefs(c)
        if (p.getString("day", null) != LocalDate.now().toString()) return 0
        return (p.getFloat("carry", 0f) + (p.getFloat("last", 0f) - p.getFloat("base", 0f)).coerceAtLeast(0f)).toInt()
    }

    /** Finished days not yet pushed to the server. */
    fun past(c: Context): JSONArray {
        val out = JSONArray()
        prefs(c).all.forEach { (k, v) -> if (k.startsWith("h_") && v is Int) out.put(JSONObject().put("day", k.substring(2)).put("steps", v)) }
        return out
    }
    fun ack(c: Context, day: String) { prefs(c).edit().remove("h_$day").apply() }

    fun snapshot(c: Context, cb: (Boolean) -> Unit) = read(c) { raw -> if (raw != null) record(c, raw); cb(raw != null) }

    fun schedule(c: Context) {
        if (!available(c) || !granted(c)) return
        val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (js.getPendingJob(77) != null) return
        js.schedule(JobInfo.Builder(77, ComponentName(c, StepJob::class.java))
            .setPeriodic(15 * 60_000L).setPersisted(true).build())
    }
}

class StepJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Steps.snapshot(this) { jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters) = false
}

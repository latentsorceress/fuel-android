package app.fuel

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONObject

/** The color picked in the web settings, for the app's own bars and its launcher icon. */
object Look {
    data class Shades(val acc: Color, val onAcc: Color, val bg: Color)

    private const val DEFAULT = "green"
    private val LIGHT = Shades(Color(0xFF15803D), Color.White, Color(0xFFF4F7F5))
    private val DARK = Shades(Color(0xFF4ADE80), Color(0xFF04210F), Color(0xFF0F1A14))
    private var light by mutableStateOf(LIGHT)
    private var dark by mutableStateOf(DARK)

    fun now(isDark: Boolean) = if (isDark) dark else light

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fuel_look", 0)
    private fun shades(o: JSONObject): Shades {
        fun c(k: String) = Color(android.graphics.Color.parseColor(o.getString(k)))
        return Shades(c("acc"), c("onacc"), c("bg"))
    }

    private fun use(json: String): Boolean = try {
        val o = JSONObject(json)
        val l = shades(o.getJSONObject("light")); val d = shades(o.getJSONObject("dark"))
        light = l; dark = d; true
    } catch (_: Exception) { false }          // unreadable: keep the colors we have

    fun load(ctx: Context) { prefs(ctx).getString("json", null)?.let { use(it) } }

    fun set(ctx: Context, json: String) { if (use(json)) prefs(ctx).edit().putString("json", json).apply() }

    /** Turn on the launcher entry for the chosen color and turn the others off. A color this version has no icon for keeps the current icon. */
    fun applyIcon(ctx: Context) {
        val json = prefs(ctx).getString("json", null) ?: return
        val key = JSONObject(json).optString("key")
        val pm = ctx.packageManager
        val all = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS).activities.orEmpty()
                .filter { it.targetActivity != null }
        } catch (_: Exception) { return }
        val want = if (key == DEFAULT) "app.fuel.MainActivity" else "app.fuel.Icon_$key"
        if (all.none { it.name == want }) return
        fun isOn(name: String) = when (pm.getComponentEnabledSetting(ComponentName(ctx.packageName, name))) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> name == "app.fuel.MainActivity"
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> false
        }
        fun turn(name: String, on: Boolean) {
            if (isOn(name) != on) pm.setComponentEnabledSetting(
                ComponentName(ctx.packageName, name),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        turn(want, true)                       // first, so there is never a moment without an icon
        all.forEach { if (it.name != want) turn(it.name, false) }
    }
}

package app.fuel

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Serializable data class Serving(val label: String, val grams: Double)

@Serializable
data class Food(
    val id: String,
    val name: String,
    val brand: String? = null,
    val servings: List<Serving> = emptyList(),
    val per100: Map<String, Double> = emptyMap(),
)

@Serializable
private data class EntryBody(
    val day: String, val meal: String, val food_id: String,
    val qty: Double, val serving_label: String, val serving_grams: Double,
)

class NotFound : Exception("Not found")

/** Server URL + optional password, kept in SharedPreferences. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("fuel", Context.MODE_PRIVATE)
    var url: String
        get() = p.getString("url", "") ?: ""
        set(v) = p.edit().putString("url", v.trim().trimEnd('/')).apply()
    var username: String
        get() = p.getString("username", "admin") ?: "admin"
        set(v) = p.edit().putString("username", v.trim()).apply()
    var password: String
        get() = p.getString("password", "") ?: ""
        set(v) = p.edit().putString("password", v).apply()
    var meal: String
        get() = p.getString("meal", null) ?: guessMeal()
        set(v) = p.edit().putString("meal", v).apply()
    val configured get() = url.startsWith("http")
}

fun guessMeal(): String {
    val h = java.time.LocalTime.now().hour
    return when { h < 10 -> "breakfast"; h < 14 -> "lunch"; h < 17 -> "snacks"; else -> "dinner" }
}

val MEALS = listOf("breakfast", "lunch", "dinner", "snacks")

class Api(private val s: Settings) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun req(path: String) = Request.Builder().url(s.url + path).apply {
        if (s.password.isNotEmpty()) header("Authorization", Credentials.basic(s.username, s.password))
    }

    suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        http.newCall(req("/api/meta").build()).execute().use { it.isSuccessful }
    }

    suspend fun barcode(code: String): Food = withContext(Dispatchers.IO) {
        http.newCall(req("/api/barcode/$code").build()).execute().use {
            if (it.code == 404) throw NotFound()
            if (!it.isSuccessful) error("Server error ${it.code}")
            json.decodeFromString(Food.serializer(), it.body!!.string())
        }
    }

    suspend fun add(food: Food, meal: String, qty: Double, serving: Serving) = withContext(Dispatchers.IO) {
        val body = json.encodeToString(
            EntryBody.serializer(),
            EntryBody(LocalDate.now().toString(), meal, food.id, qty, serving.label, serving.grams),
        ).toRequestBody("application/json".toMediaType())
        http.newCall(req("/api/diary").post(body).build()).execute().use {
            if (!it.isSuccessful) error("Server error ${it.code}")
        }
    }
}

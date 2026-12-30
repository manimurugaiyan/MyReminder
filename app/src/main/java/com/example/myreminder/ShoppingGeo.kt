package com.example.myreminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Alerts near any branch of a shop that still has unticked items. */
object ShoppingGeo {
    private const val REFRESH = "REFRESH"
    private const val CHANNEL = "shopping_nearby"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun isEnabled(c: Context) = prefs(c).getBoolean("enabled", false)

    /** Off removes every circle, so no location is watched or sent. */
    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("enabled", on).remove("signature").apply()
        syncInBackground(c)
    }

    fun gapHours(c: Context) = prefs(c).getInt("gap_hours", 3)
    fun setGapHours(c: Context, hours: Int) = prefs(c).edit().putInt("gap_hours", hours).apply()

    fun maxBranches(c: Context) = prefs(c).getInt("max_branches", 5)

    fun setMaxBranches(c: Context, count: Int) {
        prefs(c).edit().putInt("max_branches", count).remove("signature").apply()
        syncInBackground(c)
    }

    private var placeJob: Job? = null

    /** Gives every shop list with a blank Place its shop name, however it was created. */
    fun keepPlacesFilled(c: Context) {
        if (placeJob?.isActive == true) return
        val dao = ReminderDatabase.getInstance(c.applicationContext).reminderDao()
        placeJob = scope.launch {
            dao.getActiveReminders().collect { reminders ->
                val ids = dao.getAllCategoriesSync()
                    .filter { it.name.equals("Shopping", ignoreCase = true) }.map { it.id }
                reminders.filter {
                    it.categoryId in ids && it.placeName.isNullOrBlank() &&
                        it.title.isNotBlank() && it.getChecklistItems().isNotEmpty()
                }.forEach { dao.updateReminder(it.copy(placeName = it.title)) }
            }
        }
    }

    fun hasPermission(c: Context): Boolean {
        fun ok(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
        return ok(Manifest.permission.ACCESS_FINE_LOCATION) &&
            (Build.VERSION.SDK_INT < 29 || ok(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    fun syncInBackground(c: Context) {
        val app = c.applicationContext
        scope.launch { sync(app) }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("shopping_geo", Context.MODE_PRIVATE)

    private fun pending(c: Context) = PendingIntent.getBroadcast(
        c, 7100, Intent(c, ShoppingGeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
    )

    /** What to search the map for: the Place field, or the title when Place is blank. */
    private fun searchName(r: ReminderEntity): String = r.placeName?.takeIf { it.isNotBlank() } ?: r.title

    suspend fun openLists(c: Context): List<ReminderEntity> {
        val dao = ReminderDatabase.getInstance(c).reminderDao()
        val ids = dao.getAllCategoriesSync().filter { it.name.equals("Shopping", ignoreCase = true) }.map { it.id }
        return dao.getActiveReminders().first()
            .filter { r -> r.categoryId in ids && r.getChecklistItems().any { !it.isChecked } }
    }

    /** Registers circles around nearby branches. Returns a line that says what happened. */
    @SuppressLint("MissingPermission")
    suspend fun sync(c: Context, force: Boolean = false, at: Location? = null): String = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                if (!isEnabled(c)) {
                    Tasks.await(LocationServices.getGeofencingClient(c).removeGeofences(pending(c)), 5, TimeUnit.SECONDS)
                    return@withContext "Alerts are off."
                }
                if (!hasPermission(c)) return@withContext "Location is not set to Allow all the time."
                val client = LocationServices.getGeofencingClient(c)
                val all = openLists(c).sortedByDescending { it.lastModifiedMillis }.map { searchName(it) }
                    .filter { shopKey(it).isNotEmpty() && shopKey(it) !in listOf("amazon", "online") }
                    .distinctBy { shopKey(it) }
                val shops = all.take(10)
                if (shops.isEmpty()) {
                    Tasks.await(client.removeGeofences(pending(c)), 5, TimeUnit.SECONDS)
                    prefs(c).edit().remove("signature").apply()
                    return@withContext "No shop lists with open items."
                }
                val here = at ?: Tasks.await(
                    LocationServices.getFusedLocationProviderClient(c)
                        .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null), 8, TimeUnit.SECONDS
                ) ?: return@withContext "Current location is not available."

                // Skip the map lookup when nothing relevant has changed.
                val signature = "v3:${maxBranches(c)}:" + shops.map { shopKey(it) }.sorted().joinToString()
                val p = prefs(c)
                val moved = FloatArray(1)
                Location.distanceBetween(here.latitude, here.longitude,
                    p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble(), moved)
                if (!force && signature == p.getString("signature", null) && moved[0] < 3000 &&
                    System.currentTimeMillis() - p.getLong("time", 0) < 86_400_000L
                ) return@withContext "Already watching nearby branches."

                val found = lookup(shops, here)
                val per = minOf(maxBranches(c), 99 / shops.size)
                val fences = mutableListOf<Geofence>()
                val counts = shops.map { shop ->
                    val near = found.filter { it.first.any { n -> n.startsWith(shopKey(shop)) } }
                        .sortedBy { here.distanceTo(it.second) }
                        .fold(mutableListOf<Pair<List<String>, Location>>()) { kept, hit ->
                            if (kept.none { it.second.distanceTo(hit.second) < 250f }) kept.add(hit)
                            kept
                        }.take(per)
                    near.forEachIndexed { i, hit ->
                        fences.add(fence("${shopKey(shop)}|$i", hit.second, 200f, Geofence.GEOFENCE_TRANSITION_ENTER))
                    }
                    "$shop: ${near.size}"
                }
                // Leaving this large circle triggers a new lookup.
                fences.add(fence(REFRESH, here, 8000f, Geofence.GEOFENCE_TRANSITION_EXIT))
                Tasks.await(client.removeGeofences(pending(c)), 5, TimeUnit.SECONDS)
                val request = GeofencingRequest.Builder()
                    .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                    .addGeofences(fences).build()
                Tasks.await(client.addGeofences(request, pending(c)), 5, TimeUnit.SECONDS)
                p.edit().putString("signature", signature).putFloat("lat", here.latitude.toFloat())
                    .putFloat("lon", here.longitude.toFloat()).putLong("time", System.currentTimeMillis()).apply()
                val skipped = all.drop(shops.size)
                "Branches watched within 25 miles. " + counts.joinToString(", ") +
                    if (skipped.isEmpty()) "" else ". Over the shop limit: " + skipped.joinToString(", ")
            } catch (e: Exception) {
                "Could not update: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun fence(id: String, l: Location, radius: Float, transition: Int) = Geofence.Builder()
        .setRequestId(id)
        .setCircularRegion(l.latitude, l.longitude, radius)
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        .setTransitionTypes(transition)
        .build()

    /** One OpenStreetMap query for all shops: (normalised names, position) per branch. */
    private fun lookup(shops: List<String>, here: Location): List<Pair<List<String>, Location>> {
        val around = "(around:40234,${here.latitude},${here.longitude});"
        val parts = shops.joinToString("") { shop ->
            val pattern = "^" + shop.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
                .joinToString(".{0,2}") { if (it.length > 2 && it.endsWith("s", true)) it.dropLast(1) + "'?s" else it }
            "(nwr[\"name\"~\"$pattern\",i]$around" + "nwr[\"brand\"~\"$pattern\",i]$around);out center 600;"
        }
        val query = "[out:json][timeout:20];$parts"
        val conn = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 6_000
            conn.readTimeout = 22_000
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", "MyReminder-Android/1.0")
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            check(conn.responseCode == 200) { "map service returned ${conn.responseCode}" }
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            // A timed-out query still answers 200; keep the old circles in that case.
            check(!json.has("remark")) { "map service was too busy" }
            val elements = json.getJSONArray("elements")
            return (0 until elements.length()).mapNotNull { i ->
                val e = elements.getJSONObject(i)
                val pos = e.optJSONObject("center") ?: e
                val tags = e.getJSONObject("tags")
                // Businesses and services only: no roads, bus stops or parking.
                val business = listOf("shop", "amenity", "leisure", "office", "healthcare", "craft", "tourism")
                    .any { tags.has(it) }
                if (!business || tags.optString("amenity") in
                    listOf("parking", "parking_entrance", "parking_space", "bus_station")
                ) return@mapNotNull null
                listOf(shopKey(tags.optString("name")), shopKey(tags.optString("brand"))) to
                    Location("osm").apply { latitude = pos.getDouble("lat"); longitude = pos.getDouble("lon") }
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun notifyNear(c: Context, key: String) {
        if (!isEnabled(c)) return
        val lists = openLists(c).filter { shopKey(searchName(it)) == key }
        if (lists.isEmpty()) return
        val p = prefs(c)
        if (System.currentTimeMillis() - p.getLong("alert_$key", 0) < gapHours(c) * 3_600_000L) return
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Shop nearby", NotificationManager.IMPORTANCE_HIGH)
        )
        lists.forEach { list ->
        val open = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
            .putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, list.id)
        val text = list.getChecklistItems().filter { !it.isChecked }.joinToString(", ") { it.text }
        val notification = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_cart_mic)
            .setContentTitle("You are near ${searchName(list)}" +
                if (shopKey(list.title) == key) "" else ": ${list.title}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(
                c, list.id.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build()
        runCatching {
            manager.notify(list.id.hashCode(), notification)
            p.edit().putLong("alert_$key", System.currentTimeMillis()).apply()
        }
        }
    }
}

class ShoppingGeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val ids = event.triggeringGeofences.orEmpty().map { it.requestId }
                ids.filter { it != "REFRESH" }.map { it.substringBefore('|') }.distinct()
                    .forEach { ShoppingGeo.notifyNear(context, it) }
                if ("REFRESH" in ids) ShoppingGeo.sync(context, true, event.triggeringLocation)
            } finally {
                result.finish()
            }
        }
    }
}

/** Android drops geofences on reboot, so register them again. */
class ShoppingBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { ShoppingGeo.sync(context, true) } finally { result.finish() }
        }
    }
}

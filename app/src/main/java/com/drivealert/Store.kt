package com.drivealert

import android.content.Context
import java.io.File
import java.util.Calendar

data class Event(val time: Long, val type: String, val durationMs: Long, val sms: String)

class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val events = File(context.filesDir, "events.csv")
    val recording = File(context.filesDir, "recording.csv")

    var contacts: List<String>
        get() = prefs.getString("contacts", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) { prefs.edit().putString("contacts", v.joinToString("\n")).apply() }
    var driverName: String
        get() = prefs.getString("name", "")!!
        set(v) { prefs.edit().putString("name", v).apply() }
    var showCamera: Boolean
        get() = prefs.getBoolean("camera", true)
        set(v) { prefs.edit().putBoolean("camera", v).apply() }
    var recordingOn: Boolean
        get() = prefs.getBoolean("record", false)
        set(v) { prefs.edit().putBoolean("record", v).apply() }

    fun log(e: Event) = events.appendText("${e.time},${e.type},${e.durationMs},${e.sms}\n")

    fun events(): List<Event> = if (!events.exists()) emptyList() else events.readLines().mapNotNull {
        val p = it.split(',')
        if (p.size < 4) null else Event(p[0].toLong(), p[1], p[2].toLong(), p[3])
    }

    fun eventHours(): List<Int> {
        val since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        return events().filter { it.time > since }.map { hourOf(it.time) }
    }

    fun hourOf(time: Long) = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.HOUR_OF_DAY)
}

package com.drivealert

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val store = Store(this)
        val since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        val events = store.events().filter { it.time > since && it.type != "model_score_high" }
        val root = column()
        root.add(label("Your patterns", 32f, bold = true), gap = 8)
        root.add(label("Last 30 days", 14f, MUTED))

        val buckets = listOf("Morning" to 5..11, "Afternoon" to 12..16, "Evening" to 17..20, "Night" to null)
        val counts = buckets.map { (_, range) ->
            events.count { val h = store.hourOf(it.time); if (range != null) h in range else h >= 21 || h < 5 }
        }
        val max = maxOf(1, counts.max())
        val chart = card()
        chart.add(label("Alerts by time of day", bold = true), gap = 0)
        val bars = row().apply { gravity = Gravity.BOTTOM }
        buckets.forEachIndexed { i, (name, _) ->
            val one = column(Color.TRANSPARENT, 0).apply { gravity = Gravity.CENTER_HORIZONTAL }
            one.add(label(counts[i].toString(), 13f).apply { gravity = Gravity.CENTER }, gap = 0)
            one.add(View(this).apply { background = shape(AMBER, 6) }, dp(4 + 96 * counts[i] / max), gap = 6)
            one.add(label(name, 12f, MUTED).apply { gravity = Gravity.CENTER }, gap = 6)
            bars.addView(one, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (i > 0) marginStart = dp(12) })
        }
        chart.add(bars)
        root.add(chart)

        root.add(label("Recent events", bold = true), gap = 20)
        val list = card()
        if (events.isEmpty()) list.add(label("Nothing recorded yet", 14f, MUTED), gap = 0)
        val format = SimpleDateFormat("EEE h:mm a", Locale.getDefault())
        for (e in events.takeLast(30).reversed()) {
            val duration = if (e.durationMs > 0) ", %.1f s".format(e.durationMs / 1000.0) else ""
            val sms = if (e.sms == "none") "" else ", SMS ${e.sms}"
            val line = row()
            line.addView(label("${e.type.replace('_', ' ')}$duration$sms", 14f),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(label(format.format(Date(e.time)), 14f, MUTED))
            list.add(line, gap = 10)
        }
        root.add(list)
        root.spacer()
        root.add(label("Saved on this phone. No video is stored.", 13f, MUTED))
        root.add(button("Back", stroke = LINE) { finish() })
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(root) })
    }
}

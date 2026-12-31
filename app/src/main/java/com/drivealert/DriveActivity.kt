package com.drivealert

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import com.drivealert.core.Patterns
import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat

/** Shows what DriveService is doing. Leaving this screen does not stop the watching. */
class DriveActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var drive: LinearLayout
    private lateinit var warning: LinearLayout
    private lateinit var alarmView: LinearLayout
    private lateinit var sent: LinearLayout
    private lateinit var status: TextView
    private lateinit var dot: View
    private lateinit var eyesTile: TextView
    private lateinit var yawnTile: TextView
    private lateinit var faceTile: TextView
    private lateinit var modelLine: TextView
    private lateinit var warningText: TextView
    private lateinit var alarmText: TextView
    private lateinit var countdown: TextView
    private lateinit var sentTitle: TextView
    private lateinit var sentTo: TextView
    private lateinit var sentMessage: TextView
    private lateinit var preview: PreviewView
    private lateinit var hidden: TextView
    private lateinit var wireframe: WireframeView
    private var nightLight = false

    private var tries = 0
    private val connect = object : Runnable {
        override fun run() {
            val service = DriveService.instance
            if (service == null) {
                // Stopped from the notification, or never started: don't show a stale screen.
                if (++tries > 30) finish() else main.postDelayed(this, 100)
                return
            }
            service.listener = { render(it) }
            applyCamera()
            render(service.state)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        store = Store(this)
        buildScreens()
        if (DriveService.instance == null) {
            if (Patterns.isRisky(store.eventHours(), store.hourOf(System.currentTimeMillis())))
                Toast.makeText(this, "You have often been drowsy around this hour. Plan a break.", Toast.LENGTH_LONG).show()
            // Must be started while this screen is visible, or Android refuses camera access.
            ContextCompat.startForegroundService(this, Intent(this, DriveService::class.java))
        }
    }

    override fun onStart() { super.onStart(); tries = 0; main.post(connect) }

    override fun onStop() {
        main.removeCallbacks(connect)
        DriveService.instance?.let { it.listener = null; it.meshListener = null; it.showCamera(null) }
        super.onStop()
    }

    private fun applyCamera() {
        val on = store.showCamera
        preview.visibility = if (on) View.VISIBLE else View.INVISIBLE
        hidden.visibility = if (on) View.GONE else View.VISIBLE
        wireframe.visibility = preview.visibility
        DriveService.instance?.let { s ->
            s.showCamera(if (on) preview.surfaceProvider else null)
            s.meshListener = if (on) wireframe::show else null
        }
    }

    private fun render(s: DriveState) {
        if (s.stopped) { finish(); return }
        status.text = s.status
        dot.background = shape(if (s.good) GREEN else AMBER, 7)
        eyesTile.text = s.eyes
        yawnTile.text = s.yawns.toString()
        faceTile.text = s.face
        if (s.model.isNotEmpty()) modelLine.text = s.model
        warningText.text = s.warning
        alarmText.text = "${s.alarm}\n${s.sentTo}"
        countdown.text = "${s.secondsLeft}\nsec to call"
        alarmView.setBackgroundColor(if (s.flash) RED else Color.BLACK)
        sentTitle.text = s.sentTitle
        sentTo.text = s.sentTo
        sentMessage.text = s.sentMessage
        show(s.screen)
    }

    private fun tile(parent: LinearLayout, name: String, first: Boolean): TextView {
        val box = card()
        box.add(label(name, 13f, MUTED), gap = 0)
        val value = label("-", 18f, bold = true)
        box.add(value, gap = 4)
        parent.addView(box, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { if (!first) marginStart = dp(10) })
        return value
    }

    private fun centred(v: TextView) = v.apply { gravity = Gravity.CENTER }

    private fun buildScreens() {
        drive = column()
        val header = row()
        dot = View(this).apply { background = shape(GREEN, 7) }
        header.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(10) })
        status = label("Starting camera", 28f, bold = true)
        header.addView(status)
        drive.add(header, gap = 0)
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        val camera = FrameLayout(this).apply { background = shape(SURFACE, 24); clipToOutline = true }
        camera.addView(preview)
        wireframe = WireframeView(this)
        camera.addView(wireframe, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        hidden = centred(label("Camera view hidden\nStill watching you", 16f, MUTED))
        camera.addView(hidden, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        drive.add(camera, 0, 1f, 16)
        drive.add(CheckBox(this).apply {
            text = "Show camera view"; textSize = 16f; setTextColor(TEXT); isChecked = store.showCamera
            setOnCheckedChangeListener { _, on -> store.showCamera = on; applyCamera() }
        })
        val tiles = row()
        eyesTile = tile(tiles, "Eyes", true)
        yawnTile = tile(tiles, "Yawns", false)
        faceTile = tile(tiles, "Face", false)
        drive.add(tiles)
        modelLine = label("Keep your eyes on the road. The first minute learns your normal blinks.", 13f, MUTED)
        drive.add(modelLine)
        if (store.recordingOn) {
            lateinit var mark: Button
            mark = button("Recording as: ALERT (tap to change)", stroke = LINE, height = 44) {
                val s = DriveService.instance ?: return@button
                s.drowsyLabel = !s.drowsyLabel
                mark.text = "Recording as: ${if (s.drowsyLabel) "DROWSY" else "ALERT"} (tap to change)"
            }
            drive.add(mark)
        }
        drive.add(button("Night light on / off", stroke = LINE, height = 44) {
            nightLight = !nightLight
            window.attributes = window.attributes.apply { screenBrightness = if (nightLight) 1f else -1f }
            val ink = if (nightLight) BG else TEXT
            drive.setBackgroundColor(if (nightLight) NIGHT else BG)
            status.setTextColor(ink); modelLine.setTextColor(if (nightLight) BG else MUTED)
            for (i in 0 until drive.childCount) (drive.getChildAt(i) as? Button)?.setTextColor(ink)  // includes the checkbox
        })
        drive.add(button("Stop driving", stroke = LINE) { stopService(Intent(this, DriveService::class.java)); finish() })

        warning = column(AMBER).apply { gravity = Gravity.CENTER; isClickable = true }
        warning.add(centred(label("\u2615", 80f, AMBER_INK)))
        warning.add(centred(label("You seem tired", 44f, AMBER_INK, true)), gap = 20)
        warningText = centred(label("", 20f, AMBER_INK))
        warning.add(warningText, gap = 20)
        warning.add(button("OK, I'll take a break", AMBER_INK, Color.WHITE, 18f, 64) { DriveService.instance?.dismiss() }, gap = 24)

        alarmView = column(RED).apply { isClickable = true }
        alarmView.spacer()
        alarmView.add(centred(label("WAKE UP!", 60f, Color.WHITE, true)))
        alarmText = centred(label("", 20f, Color.WHITE))
        alarmView.add(alarmText, gap = 20)
        countdown = centred(label("10\nsec to call", 32f, Color.WHITE, true)).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(8), Color.WHITE) }
        }
        val circle = FrameLayout(this)
        circle.addView(countdown, FrameLayout.LayoutParams(dp(180), dp(180), Gravity.CENTER))
        alarmView.add(circle, gap = 24)
        alarmView.spacer()
        alarmView.add(button("I'm awake", Color.WHITE, RED_INK, 32f, 140) { DriveService.instance?.dismiss() })

        sent = column().apply { isClickable = true }
        sentTitle = label("Sending SMS", 32f, bold = true)
        sent.add(sentTitle, gap = 8)
        sent.add(label("The hooter pauses during the call and returns if you don't respond.", color = MUTED))
        val message = card()
        sentTo = label("", 14f, GREEN, true)
        sentMessage = label("")
        message.add(sentTo, gap = 0)
        message.add(sentMessage, gap = 10)
        sent.add(message, gap = 16)
        sent.spacer()
        sent.add(button("I'm awake", GREEN, GREEN_INK, 32f, 140) { DriveService.instance?.dismiss() })

        val screens = FrameLayout(this)
        for (v in listOf(drive, warning, alarmView, sent)) screens.addView(v)
        setContentView(screens)
        show(Screen.DRIVE)
    }

    /** The camera screen stays underneath so that analysis never stops. */
    private fun show(next: Screen) {
        warning.visibility = if (next == Screen.WARNING) View.VISIBLE else View.GONE
        alarmView.visibility = if (next == Screen.ALARM) View.VISIBLE else View.GONE
        sent.visibility = if (next == Screen.SENT) View.VISIBLE else View.GONE
    }

}

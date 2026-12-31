package com.drivealert

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private var hooter: Hooter? = null
    private var pendingDrive = false
    private var intro = false
    private var inSettings = false
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = openSettings(false)
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (pendingDrive) {
            pendingDrive = false
            if (has(Manifest.permission.CAMERA)) startDrive()
            else toast("Camera permission is needed to watch your eyes")
        }
    }
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) testSms() else explainBlockedSms()
    }

    private fun testSms() {
        val numbers = store.contacts
        if (numbers.isEmpty()) { toast("Add a contact first"); return }
        AlertDialog.Builder(this).setTitle("Send a test SMS?")
            .setMessage("To ${numbers.joinToString()}. Your mobile plan may charge for it.")
            .setPositiveButton("Send") { _, _ ->
                Sms.send(this, numbers, "TEST from Jaagruk drive alarm. No emergency.") { number, ok ->
                    toast(if (ok) "Sent to $number" else "FAILED to $number. Check signal, balance and the default SMS SIM.")
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun explainBlockedSms() {
        AlertDialog.Builder(this).setTitle("SMS is blocked")
            .setMessage("In App info, tap the menu at the top right, then Allow restricted settings. Then open Permissions, SMS, Allow.")
            .setPositiveButton("Open App info") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            .setNegativeButton("Close", null).show()
    }

    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) contentResolver.openOutputStream(uri)?.use { out -> store.recording.inputStream().use { it.copyTo(out) } }
    }

    override fun onCreate(state: Bundle?) {
        setTheme(R.style.App)
        super.onCreate(state)
        store = Store(this)
        onBackPressedDispatcher.addCallback(this, back)
        if (state?.getBoolean("settings") == true) { inSettings = true; back.isEnabled = true }
        if (state == null) showIntro()
    }

    /** A short opening screen. The system splash cannot show text, so the app draws its own. */
    private fun showIntro() {
        intro = true
        val screen = column(BG, 24).apply { gravity = Gravity.CENTER }
        screen.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(160), dp(160)))
        screen.add(label("Jaagruk", 34f, bold = true).apply { gravity = Gravity.CENTER }, gap = 16)
        screen.add(label("In loving memory of Amit", 18f, AMBER).apply { gravity = Gravity.CENTER }, gap = 12)
        setContentView(screen)
        window.decorView.postDelayed({ intro = false; if (!isDestroyed) draw() }, 2000)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("settings", inSettings)
    }

    private fun openSettings(open: Boolean) {
        hooter?.stop(); hooter = null
        inSettings = open; back.isEnabled = open
        draw()
    }

    override fun onResume() { super.onResume(); draw() }

    override fun onPause() { super.onPause(); hooter?.stop() }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun startDrive() {
        if (store.contacts.isEmpty()) toast("No emergency contacts: only the hooter will work")
        else if (!has(Manifest.permission.SEND_SMS)) toast("SMS not allowed: contacts will NOT be messaged")
        startActivity(Intent(this, DriveActivity::class.java))
    }

    private fun toggle(value: String, on: Boolean, change: (Boolean) -> Unit) = CheckBox(this).apply {
        text = value; textSize = 14f; setTextColor(TEXT); isChecked = on
        setOnCheckedChangeListener { _, now -> change(now) }
    }

    private fun input(value: String, placeholder: String, type: Int) = EditText(this).apply {
        hint = placeholder; inputType = type; setText(value); setTextColor(TEXT); setHintTextColor(MUTED)
        background = shape(SURFACE, 16); setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun heading(value: String) = label(value, 14f, MUTED, true)

    private fun draw() {
        if (intro) return
        if (inSettings) { drawSettings(); return }
        val root = column()

        val top = row()
        top.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo); background = shape(SURFACE, 18) },
            LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(14) })
        val titles = column(Color.TRANSPARENT, 0)
        titles.add(label("Jaagruk", 30f, bold = true), gap = 0)
        titles.add(label("Stay awake. Reach home.", 14f, MUTED), gap = 0)
        titles.add(label("In loving memory of Amit", 14f, AMBER), gap = 4)
        top.addView(titles)
        root.add(top, gap = 0)

        val driving = DriveService.instance != null
        val ready = store.contacts.isNotEmpty()
        val banner = card()
        banner.add(label(when { driving -> "Watching you now"; ready -> "Ready to drive"; else -> "One step left" }, 20f,
            if (ready || driving) GREEN else AMBER, true), gap = 0)
        banner.add(label(if (ready || driving) "Mount the phone upright, facing you." else "Add an emergency contact below.", 14f, MUTED), gap = 4)
        root.add(banner, gap = 20)

        root.add(heading("Emergency contacts"), gap = 20)
        store.contacts.forEachIndexed { i, number ->
            val card = card().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val text = column(Color.TRANSPARENT, 0)
            text.add(label("Contact ${i + 1}", bold = true), gap = 0)
            text.add(label(number, 14f, MUTED), gap = 4)
            card.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(button("Remove", ink = MUTED, size = 14f, height = 44) {
                store.contacts = store.contacts - number; draw()
            })
            root.add(card)
        }
        val number = input("", "+91 mobile number", InputType.TYPE_CLASS_PHONE)
        root.add(number)
        root.add(button("+ Add contact", stroke = LINE, dashed = true) {
            val n = number.text.toString().filter { it.isDigit() || it == '+' }
            if (n.length < 10) toast("Enter a full mobile number")
            else { store.contacts = (store.contacts + n).distinct(); draw() }
        })

        val menu = row()
        menu.addView(button("History", SURFACE) { startActivity(Intent(this, HistoryActivity::class.java)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        menu.addView(button("\u2699 Settings", SURFACE) { openSettings(true) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        root.add(menu, gap = 20)

        // Start stays pinned to the bottom, within reach however long the list gets.
        val start = button(if (driving) "Return to driving" else "Start driving", GREEN, GREEN_INK, 20f, 64) {
            hooter?.stop(); hooter = null
            pendingDrive = true
            val wanted = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.SEND_SMS, Manifest.permission.CALL_PHONE,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
            permissions.launch(wanted.toTypedArray())
        }
        val screen = column(BG, 0)
        screen.add(ScrollView(this).apply { addView(root) }, 0, 1f, 0)
        val bottom = column(BG, 16)
        bottom.add(start, gap = 0)
        screen.add(bottom, gap = 0)
        setContentView(screen)
    }

    private fun drawSettings() {
        val root = column()
        root.add(button("\u2190 Back", stroke = LINE, height = 44) { openSettings(false) }, gap = 0)
        root.add(label("Settings", 30f, bold = true), gap = 16)

        root.add(heading("Your name (used in the SMS)"), gap = 20)
        val name = input(store.driverName, "Your name", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        name.doAfterTextChanged { store.driverName = it.toString() }
        root.add(name)

        root.add(heading("While driving"), gap = 20)
        val options = card()
        options.add(toggle("Show camera view while driving", store.showCamera) { store.showCamera = it }, gap = 0)
        options.add(toggle("Record face signals for training", store.recordingOn) { store.recordingOn = it })
        root.add(options)
        if (store.recording.exists()) root.add(button("Export recording", stroke = LINE) { export.launch("jaagruk-recording.csv") })

        root.add(heading("Check before you drive"), gap = 20)
        root.add(button("Test hooter", SURFACE) {
            if (hooter == null) hooter = Hooter(this).also { it.start() } else { hooter?.stop(); hooter = null }
        })
        root.add(button("Send test SMS", SURFACE) { smsPermission.launch(Manifest.permission.SEND_SMS) })

        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })
    }
}

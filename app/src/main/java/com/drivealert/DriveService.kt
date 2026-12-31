package com.drivealert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.telecom.TelecomManager
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.drivealert.core.*
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.concurrent.Executors
import kotlin.math.atan2

enum class Screen { DRIVE, WARNING, ALARM, SENT }

/** What the drive screen should show right now. */
data class DriveState(
    var screen: Screen = Screen.DRIVE,
    var status: String = "Starting camera",
    var good: Boolean = true,
    var eyes: String = "-", var yawns: Int = 0, var face: String = "-",
    var model: String = "",
    var warning: String = "", var alarm: String = "", var secondsLeft: Int = 10, var flash: Boolean = false,
    var sentTitle: String = "", var sentTo: String = "", var sentMessage: String = "",
    var stopped: Boolean = false,
)

/** Watches the driver. Runs as a foreground service so that it continues behind other apps. */
class DriveService : LifecycleService() {
    companion object {
        const val AWAKE = "com.drivealert.AWAKE"
        const val STOP = "com.drivealert.STOP"
        var instance: DriveService? = null; private set
    }

    val state = DriveState()
    var listener: ((DriveState) -> Unit)? = null
    var drowsyLabel = false
    /** Set while the face is on screen: landmarks as x, y pairs (null if no face), image size, eyes shut. */
    var meshListener: ((FloatArray?, Int, Int, Boolean) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val detector = Detector()
    private val clock = AlarmClock(10_000)
    private val readings = Window()
    private lateinit var store: Store
    private lateinit var hooter: Hooter
    private lateinit var locator: Locator
    private var landmarker: FaceLandmarker? = null
    private var model: Gru? = null
    private var preview: Preview? = null
    private var surface: Preview.SurfaceProvider? = null
    private var cameras: ProcessCameraProvider? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var running = false
    private var lastFrameAt = 0L
    private var lastScoreAt = 0L
    private var warningUntil = 0L
    private var alarmStartedWall = 0L
    private var smsState = "none"
    private var alarmType = "eyes_closed"
    private var called = false
    private var lastSmsAt = -60_000L
    private var darkSince = -1L
    private var dark = false
    private val session = System.currentTimeMillis()

    private fun publish() { listener?.invoke(state) }

    private val ticker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (clock.tick(now)) escalate()
            if (clock.active) {
                state.secondsLeft = clock.secondsLeft(now)
                state.flash = now / 500 % 2 == 0L
            }
            if (state.screen == Screen.WARNING && now > warningUntil) state.screen = Screen.DRIVE
            // Never fail silently: beep if the camera stops delivering frames.
            if (!clock.active && now - lastFrameAt > 4000) {
                state.status = "Camera not watching"; state.good = false; hooter.beep(); lastFrameAt = now - 1000
            }
            publish()
            main.postDelayed(this, 250)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            AWAKE -> dismiss()
            STOP -> stopSelf()
            else -> if (!running) begin()
        }
        if (!running) stopSelf()
        return START_NOT_STICKY
    }

    private fun begin() {
        if (!has(Manifest.permission.CAMERA)) return
        channels()
        var types = 0
        if (Build.VERSION.SDK_INT >= 30) types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (Build.VERSION.SDK_INT >= 29 && has(Manifest.permission.ACCESS_FINE_LOCATION))
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        ServiceCompat.startForeground(this, 1, ongoing(), types)
        running = true
        instance = this
        store = Store(this); hooter = Hooter(this); locator = Locator(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jaagruk:drive").apply { acquire(12 * 60 * 60 * 1000L) }

        model = runCatching { Gru.parse(assets.open("drowsy_gru.txt").bufferedReader().readText()) }.getOrNull()
        landmarker = runCatching {
            FaceLandmarker.createFromOptions(this, FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO).setNumFaces(1)
                .setOutputFaceBlendshapes(true).setOutputFacialTransformationMatrixes(true)
                .build())
        }.getOrNull()
        if (landmarker == null) {
            state.status = "Face model failed. Do not rely on this app."; state.good = false; hooter.beep(); return
        }
        locator.start()
        lastFrameAt = SystemClock.elapsedRealtime()
        main.post(ticker)
        startCamera()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!running) return@addListener
            runCatching {
                val provider = future.get()
                val view = Preview.Builder().build()
                val analysis = ImageAnalysis.Builder()
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(worker) { analyse(it) }
                cameras = provider
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, view, analysis)
                view.setSurfaceProvider(surface)
                preview = view
            }.onFailure { state.status = "Camera failed to start"; state.good = false; publish() }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Pass null to stop drawing the face. Watching carries on either way. */
    fun showCamera(provider: Preview.SurfaceProvider?) {
        surface = provider
        preview?.setSurfaceProvider(provider)
    }

    private fun analyse(image: ImageProxy) {
        val frame = image.use {
            val bitmap = it.toBitmap()
            val rotate = Matrix().apply { postRotate(it.imageInfo.rotationDegrees.toFloat()) }
            val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, rotate, true)
            val t = SystemClock.elapsedRealtime()
            val level = brightness(upright)
            main.post { checkLight(level, t) }
            val result = landmarker?.detectForVideo(BitmapImageBuilder(upright).build(), t) ?: return
            val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull()
            if (meshListener != null) {
                val face = result.faceLandmarks().firstOrNull()?.let { marks ->
                    FloatArray(marks.size * 2) { i -> if (i % 2 == 0) marks[i / 2].x() else marks[i / 2].y() }
                }
                main.post { meshListener?.invoke(face, upright.width, upright.height, detector.eyesClosed) }
            }
            if (shapes == null) Frame(t, false) else {
                val s = shapes.associate { c -> c.categoryName() to c.score() }
                val m = result.facialTransformationMatrixes().orElse(null)?.firstOrNull()
                val pitch = if (m == null) 0f else Math.toDegrees(atan2(m[6].toDouble(), m[10].toDouble())).toFloat()
                Frame(t, true, s["eyeBlinkLeft"] ?: 0f, s["eyeBlinkRight"] ?: 0f, s["jawOpen"] ?: 0f, pitch)
            }
        }
        main.post { if (running) onFrame(frame) }
    }

    /** Average brightness, 0..255, from a coarse grid over the middle of the picture. */
    private fun brightness(b: Bitmap): Int {
        var sum = 0
        for (x in 0 until 10) for (y in 0 until 10) {
            val p = b.getPixel(b.width / 4 + x * b.width / 20, b.height / 4 + y * b.height / 20)
            sum += (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10
        }
        return sum / 100
    }

    private fun checkLight(level: Int, now: Long) {
        if (!running) return
        if (level >= 45) { darkSince = -1; dark = false; return }
        if (darkSince < 0) darkSince = now
        if (now - darkSince >= 4000) { dark = true; hooter.beep(); darkSince = now - 1000 }
    }

    private fun onFrame(f: Frame) {
        lastFrameAt = SystemClock.elapsedRealtime()
        val alerts = detector.onFrame(f)
        readings.add(f)
        observeModel(f.timeMs)
        record(f)

        for (a in alerts) when (a) {
            Alert.EYES_CLOSED -> alarm("eyes_closed", "Eyes closed.")
            Alert.DROWSY_ESCALATE -> alarm("repeated_closures", "Your eyes keep closing.")
            Alert.REPEATED_CLOSURES -> warn("Your eyes keep closing", "repeated_closures")
            Alert.FACE_LOST -> hooter.beep()
            Alert.YAWNING -> warn("3 yawns in 5 minutes", "yawning")
            Alert.HEAD_NOD -> warn("Your head is dropping", "head_nod")
            Alert.SLOW_BLINKS -> warn("Your blinks are getting longer", "slow_blinks")
        }

        state.status = when { dark -> "Too dark to see you"; !f.face -> "Face not visible"; !detector.calibrated -> "Learning your normal"; else -> "You look alert" }
        state.good = !dark && f.face
        state.eyes = if (!f.face) "?" else if (detector.eyesClosed) "Closed" else "Open"
        state.yawns = detector.totalYawns
        state.face = if (f.face) "Seen" else "Lost"
    }

    /** The trained model is only shown and logged. It never triggers or cancels an alarm. */
    private fun observeModel(now: Long) {
        val m = model ?: return
        if (now - lastScoreAt < 5000) return
        val values = readings.values() ?: return
        lastScoreAt = now
        worker.execute {
            val s = m.score(values)
            main.post {
                state.model = "Model (observe only): ${"%.2f".format(s)}"
                if (s > 0.8f) store.log(Event(System.currentTimeMillis(), "model_score_high", 0, "none"))
            }
        }
    }

    private var lastRow = 0L
    private fun record(f: Frame) {
        if (!store.recordingOn || !f.face || f.timeMs - lastRow < 200) return
        lastRow = f.timeMs
        store.recording.appendText("$session,${f.timeMs},${Window.features(f).joinToString(",")},${if (drowsyLabel) 1 else 0}\n")
    }

    private fun warn(text: String, type: String) {
        store.log(Event(System.currentTimeMillis(), type, 0, "none"))
        if (clock.active) return
        warningUntil = SystemClock.elapsedRealtime() + 10_000
        state.warning = "$text. Pull over somewhere safe and rest."
        state.screen = Screen.WARNING
        notify(2, alert("You seem tired", state.warning, false))
        repeat(3) { main.postDelayed({ if (running) hooter.beep() }, it * 500L) }
        publish()
    }

    private fun alarm(type: String, reason: String) {
        if (clock.active) return
        alarmStartedWall = System.currentTimeMillis()
        smsState = "none"
        alarmType = type
        called = false
        clock.start(SystemClock.elapsedRealtime())
        hooter.start()
        state.alarm = "$reason Hooter is sounding."
        state.secondsLeft = 10
        state.screen = Screen.ALARM
        sendSms()
        notify(3, alert("WAKE UP!", "Contacts are being texted. Tap I'm awake to stop the call.", true))
        publish()
    }

    fun dismiss() {
        if (!clock.active) { state.screen = Screen.DRIVE; publish(); return }
        store.log(Event(alarmStartedWall, alarmType, System.currentTimeMillis() - alarmStartedWall, smsState))
        clock.stop(); hooter.stop()
        detector.rearm()
        warningUntil = 0
        state.screen = Screen.DRIVE
        getSystemService(NotificationManager::class.java).cancel(3)
        publish()
    }

    /** Texts every contact as soon as the alarm starts, at most once a minute. */
    private fun sendSms() {
        val numbers = store.contacts
        val now = SystemClock.elapsedRealtime()
        if (numbers.isEmpty()) { smsState = "no_contacts"; state.sentTitle = "No contacts"; state.sentTo = "No contacts to message"; return }
        if (now - lastSmsAt < 60_000) { smsState = "sent"; return }   // the screen still shows that text
        lastSmsAt = now
        smsState = "sending"
        val who = store.driverName.ifBlank { "the driver" }
        val message = "URGENT: $who may be asleep while driving and is not responding. CALL NOW. ${locator.describe()}"
        state.sentTitle = "Sending SMS"
        state.sentTo = "To ${numbers.joinToString()}"
        state.sentMessage = message
        var waiting = numbers.size
        var delivered = 0
        val started = alarmStartedWall
        Sms.send(this, numbers, message) { number, ok ->
            waiting--
            if (ok) delivered++
            // A failed text must not block the next alarm from trying again.
            if (waiting == 0 && delivered == 0) lastSmsAt = -60_000L
            if (started != alarmStartedWall) return@send
            if (ok) { smsState = "sent"; state.sentTitle = "Contacts alerted"; state.sentTo = "SMS sent to $number" }
            else if (waiting == 0 && delivered == 0) { smsState = "failed"; state.sentTitle = "SMS failed"; state.sentTo = "No contact received it" }
            publish()
        }
    }

    /** Nobody tapped I'm awake within 10 seconds. */
    private fun escalate() {
        state.screen = Screen.SENT
        callContact()
        publish()
    }

    /** Rings the first contact on speaker. The hooter pauses so they can be heard. */
    @SuppressLint("MissingPermission")
    private fun callContact() {
        if (called || !clock.active || !has(Manifest.permission.CALL_PHONE)) return
        val number = store.contacts.firstOrNull() ?: return
        called = true
        hooter.stop()
        runCatching {
            getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null),
                Bundle().apply { putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) })
            state.sentTo += ". Calling $number"
            resumeHooterAfterCall(alarmStartedWall, 0, false)
        }.onFailure { hooter.start() }
    }

    /** If the call ends, or never connects, and nobody tapped I'm awake, sound the hooter again. */
    private fun resumeHooterAfterCall(started: Long, seconds: Int, inCall: Boolean) {
        main.postDelayed({
            if (started != alarmStartedWall || !clock.active) return@postDelayed
            val busy = getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_CALL
            if (!busy && (inCall || seconds >= 10)) hooter.start()
            else resumeHooterAfterCall(started, seconds + 1, inCall || busy)
        }, 1000)
    }

    private fun channels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("drive", "Driving", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("alarm", "Drowsiness alarm", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun screenIntent() = PendingIntent.getActivity(this, 0,
        Intent(this, DriveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE)

    private fun action(name: String, code: Int) = PendingIntent.getService(this, code,
        Intent(this, DriveService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(): Notification = NotificationCompat.Builder(this, "drive")
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Jaagruk is watching")
        .setContentText("Tap to open").setContentIntent(screenIntent()).setOngoing(true)
        .addAction(0, "Stop", action(STOP, 1)).build()

    private fun alert(title: String, text: String, urgent: Boolean): Notification {
        val b = NotificationCompat.Builder(this, "alarm")
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setContentIntent(screenIntent()).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setAutoCancel(true)
        if (urgent) b.setFullScreenIntent(screenIntent(), true).setOngoing(true).addAction(0, "I'm awake", action(AWAKE, 2))
        return b.build()
    }

    @SuppressLint("MissingPermission")
    private fun notify(id: Int, notification: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(id, notification) }
    }

    override fun onDestroy() {
        if (running) {
            if (clock.active) dismiss()
            running = false
            main.removeCallbacksAndMessages(null)
            cameras?.unbindAll()
            locator.stop()
            hooter.stop()
            worker.execute { landmarker?.close(); landmarker = null }
            wakeLock?.let { if (it.isHeld) it.release() }
            state.stopped = true
            publish()
            listener = null
        }
        worker.shutdown()
        instance = null
        super.onDestroy()
    }
}

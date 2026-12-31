package com.drivealert.core

/** One camera frame. Scores are 0..1, pitch is head tilt in degrees. */
data class Frame(
    val timeMs: Long, val face: Boolean,
    val blinkLeft: Float = 0f, val blinkRight: Float = 0f,
    val jawOpen: Float = 0f, val pitch: Float = 0f,
)

enum class Alert { EYES_CLOSED, REPEATED_CLOSURES, DROWSY_ESCALATE, YAWNING, HEAD_NOD, SLOW_BLINKS, FACE_LOST }

/**
 * Safety rules plus personal calibration. The 2 second eyes-closed rule uses fixed
 * thresholds: calibration only adds earlier warnings and never changes it.
 */
class Detector(private val closedLimitMs: Long = 2000) {
    private var closedScore = 0.5f        // calibration may lower this, never raise it
    private val holdMargin = 0.1f         // once shut, a small dip does not count as open
    private val flickerMs = 150L          // nor does a single odd frame
    private var openSince = -1L
    private val openScores = ArrayList<Float>()
    private val yawnScore = 0.5f
    private val yawnMs = 1500L
    private val calibrationMs = 60_000L

    private var start = -1L
    private var closedSince = -1L
    private var eyesAlerted = false
    private var lostSince = -1L
    private var jawSince = -1L
    private var yawnCounted = false
    private val yawns = ArrayDeque<Long>()
    private var nodSince = -1L
    private var nodAlerted = false
    private val blinks = ArrayDeque<Pair<Long, Long>>()   // end time, duration
    private val pitches = ArrayList<Float>()
    private var basePitch = 0f
    private var baseBlinkMs = 250f
    private var lastSlowWarn = -1_000_000L

    private val closures = ArrayDeque<Pair<Long, Long>>()   // end time, duration, last 60 s
    private var lastPatternAt = -1_000_000L

    var calibrated = false; private set
    var totalYawns = 0; private set
    var eyesClosed = false; private set
    var closedForMs = 0L; private set

    /** After "I'm awake": eyes that are still shut must set the hooter off again. */
    fun rearm() { closedSince = -1; openSince = -1; eyesAlerted = false }

    fun onFrame(f: Frame): List<Alert> {
        val out = ArrayList<Alert>()
        val t = f.timeMs
        if (start < 0) start = t

        if (f.face) {
            lostSince = -1
            val need = if (eyesClosed) closedScore - holdMargin else closedScore
            eyesClosed = f.blinkLeft > need && f.blinkRight > need
        } else {
            if (lostSince < 0) lostSince = t
            if (t - lostSince >= 3000) { out += Alert.FACE_LOST; lostSince = t }
            // A head that drops out of view with eyes shut stays counted as closed.
        }

        if (eyesClosed) {
            openSince = -1
            if (closedSince < 0) closedSince = t
            closedForMs = t - closedSince
            if (closedForMs >= closedLimitMs && !eyesAlerted) { out += Alert.EYES_CLOSED; eyesAlerted = true }
        } else if (closedSince >= 0) {
            if (openSince < 0) openSince = t
            if (t - openSince >= flickerMs) {
                val length = openSince - closedSince
                closures.addLast(openSince to length)
                if (length < closedLimitMs) blinks.addLast(openSince to length)
                closedSince = -1; openSince = -1; closedForMs = 0; eyesAlerted = false
            }
        }
        if (!f.face) return out

        // Sleepiness shows as a pattern before one long closure: several slow ones, or eyes often shut.
        while (closures.isNotEmpty() && t - closures.first().first > 60_000) closures.removeFirst()
        val longOnes = closures.count { it.second >= 500 }
        val shutTooMuch = t - start >= 60_000 && closures.sumOf { it.second } > 9_000 // over 15% of a minute
        if (longOnes >= 3 || shutTooMuch) {
            out += if (t - lastPatternAt < 300_000) Alert.DROWSY_ESCALATE else Alert.REPEATED_CLOSURES
            lastPatternAt = t
            closures.clear()
        }

        if (f.jawOpen > yawnScore) {
            if (jawSince < 0) jawSince = t
            if (!yawnCounted && t - jawSince >= yawnMs) { yawnCounted = true; totalYawns++; yawns.addLast(t) }
        } else { jawSince = -1; yawnCounted = false }
        while (yawns.isNotEmpty() && t - yawns.first() > 300_000) yawns.removeFirst()
        if (yawns.size >= 3) { out += Alert.YAWNING; yawns.clear() }

        if (!calibrated) {
            pitches += f.pitch
            openScores += minOf(f.blinkLeft, f.blinkRight)
            if (t - start >= calibrationMs) {
                basePitch = pitches.sorted()[pitches.size / 2]
                // Capped so that a driver who is already tired does not become "normal".
                if (blinks.isNotEmpty()) baseBlinkMs = blinks.map { it.second }.sorted()[blinks.size / 2].toFloat().coerceIn(100f, 400f)
                // Eyes that normally score low (some glasses, narrow eyes) get a lower bar.
                closedScore = (openScores.sorted()[openScores.size / 2] + 0.35f).coerceIn(0.4f, 0.5f)
                openScores.clear(); pitches.clear(); blinks.clear(); calibrated = true
            }
            return out
        }

        if (kotlin.math.abs(f.pitch - basePitch) > 20f) {
            if (nodSince < 0) nodSince = t
            if (t - nodSince >= 2000 && !nodAlerted) { out += Alert.HEAD_NOD; nodAlerted = true }
        } else { nodSince = -1; nodAlerted = false }

        while (blinks.isNotEmpty() && t - blinks.first().first > 60_000) blinks.removeFirst()
        if (blinks.size >= 5 && t - lastSlowWarn > 300_000 &&
            blinks.map { it.second }.average() > maxOf(baseBlinkMs * 1.8, 400.0)) {
            out += Alert.SLOW_BLINKS; lastSlowWarn = t
        }
        return out
    }
}

/** Countdown between the hooter starting and the SMS going out. */
class AlarmClock(private val waitMs: Long) {
    private var startedAt = -1L
    private var fired = false
    val active get() = startedAt >= 0
    fun start(now: Long) { if (!active) { startedAt = now; fired = false } }
    fun stop() { startedAt = -1 }
    fun secondsLeft(now: Long) = if (!active) 0 else ((waitMs - (now - startedAt) + 999) / 1000).coerceAtLeast(0).toInt()
    /** True exactly once, when the SMS should be sent. */
    fun tick(now: Long): Boolean {
        if (!active || fired || now - startedAt < waitMs) return false
        fired = true
        return true
    }
}

object Patterns {
    /** True when at least 3 past events fall within an hour of [hour]. */
    fun isRisky(eventHours: List<Int>, hour: Int) =
        eventHours.count { val d = Math.abs(it - hour); minOf(d, 24 - d) <= 1 } >= 3
}

/** The last [steps] face readings at 5 per second, as input for the sequence model. */
class Window(private val steps: Int = 150) {
    private val rows = ArrayDeque<FloatArray>()
    private var next = 0L
    fun add(f: Frame) {
        if (!f.face) { rows.clear(); next = 0; return }
        if (f.timeMs < next) return
        next = f.timeMs + 200
        rows.addLast(features(f))
        if (rows.size > steps) rows.removeFirst()
    }
    fun values(): List<FloatArray>? = if (rows.size == steps) rows.toList() else null
    companion object {
        fun features(f: Frame) = floatArrayOf(f.blinkLeft, f.blinkRight, f.jawOpen, f.pitch / 45f)
    }
}

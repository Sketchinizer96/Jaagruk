package com.drivealert.core

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private fun face(t: Long, eyes: Float = 0.1f, jaw: Float = 0f, pitch: Float = 0f) = Frame(t, true, eyes, eyes, jaw, pitch)
    private fun gone(t: Long) = Frame(t, false)

    private fun feed(d: Detector, from: Long, to: Long, f: (Long) -> Frame): List<Alert> =
        (from until to step 100).flatMap { d.onFrame(f(it)) }

    @Test fun eyesClosedOverTwoSecondsSoundsHooterOnce() {
        val d = Detector()
        assertTrue(feed(d, 0, 2000) { face(it, eyes = 0.9f) }.isEmpty())
        assertEquals(listOf(Alert.EYES_CLOSED), feed(d, 2000, 4000) { face(it, eyes = 0.9f) })
    }

    @Test fun hooterReturnsIfEyesStayShutAfterDismiss() {
        val d = Detector()
        feed(d, 0, 3000) { face(it, eyes = 0.9f) }
        d.rearm()
        assertTrue(Alert.EYES_CLOSED in feed(d, 3000, 5500) { face(it, eyes = 0.9f) })
    }

    private fun closures(t: Long, every: Long, len: Long) = face(t, eyes = if (t % every < len) 0.9f else 0.1f)

    @Test fun repeatedLongClosuresWarnEvenDuringFirstMinute() {
        val a = feed(Detector(), 0, 40000) { closures(it, 10000, 800) }
        assertEquals(listOf(Alert.REPEATED_CLOSURES), a)
    }

    @Test fun secondPatternWithinFiveMinutesEscalates() {
        val a = feed(Detector(), 0, 70000) { closures(it, 10000, 800) }
        assertEquals(listOf(Alert.REPEATED_CLOSURES, Alert.DROWSY_ESCALATE), a.filter { it != Alert.SLOW_BLINKS })
    }

    @Test fun eyesOftenShutInAMinuteWarns() {
        // 400 ms every 2 s is shut 20% of the time, with no single closure reaching 500 ms.
        val a = feed(Detector(), 0, 61000) { closures(it, 2000, 400) }
        assertTrue(Alert.REPEATED_CLOSURES in a)
    }

    @Test fun normalBlinksAreIgnored() {
        val d = Detector()
        assertTrue(feed(d, 0, 20000) { face(it, eyes = if (it % 3000 < 300) 0.9f else 0.1f) }.isEmpty())
    }

    @Test fun oneEyeClosedIsNotSleep() {
        val d = Detector()
        assertTrue(feed(d, 0, 4000) { Frame(it, true, 0.9f, 0.1f) }.isEmpty())
    }

    @Test fun faceLostWhileEyesClosedStillSoundsHooter() {
        val d = Detector()
        feed(d, 0, 1000) { face(it, eyes = 0.9f) }
        assertTrue(Alert.EYES_CLOSED in feed(d, 1000, 3000) { gone(it) })
    }

    @Test fun missingFaceBeepsEveryThreeSeconds() {
        val a = feed(Detector(), 0, 7000) { gone(it) }
        assertEquals(listOf(Alert.FACE_LOST, Alert.FACE_LOST), a)
    }

    @Test fun threeYawnsInFiveMinutesWarns() {
        val d = Detector()
        val a = feed(d, 0, 60000) { face(it, jaw = if (it % 20000 < 2000) 0.8f else 0f) }
        assertEquals(listOf(Alert.YAWNING), a)
        assertEquals(3, d.totalYawns)
    }

    @Test fun talkingIsNotYawning() {
        val d = Detector()
        feed(d, 0, 30000) { face(it, jaw = if (it % 1000 < 500) 0.8f else 0f) }
        assertEquals(0, d.totalYawns)
    }

    @Test fun headDroppingWarns() {
        val d = Detector()
        feed(d, 0, 61000) { face(it, pitch = 3f) }
        assertTrue(Alert.HEAD_NOD in feed(d, 61000, 64000) { face(it, pitch = 30f) })
    }

    @Test fun longerBlinksThanBaselineWarn() {
        val d = Detector()
        assertTrue(feed(d, 0, 60100) { face(it, eyes = if (it % 4000 < 200) 0.9f else 0.1f) }.isEmpty())
        assertTrue(d.calibrated)
        assertTrue(Alert.SLOW_BLINKS in feed(d, 60100, 120000) { face(it, eyes = if (it % 4000 < 900) 0.9f else 0.1f) })
    }

    @Test fun tiredCalibrationCannotDelayHooter() {
        val d = Detector()
        feed(d, 0, 60000) { face(it, eyes = if (it % 3000 < 1800) 0.9f else 0.1f) }
        assertTrue(Alert.EYES_CLOSED in feed(d, 60000, 64000) { face(it, eyes = 0.9f) })
    }

    @Test fun oneOddFrameDoesNotRestartTheTwoSeconds() {
        val a = feed(Detector(), 0, 2200) { face(it, eyes = if (it == 1000L) 0.1f else 0.9f) }
        assertEquals(listOf(Alert.EYES_CLOSED), a)
    }

    @Test fun smallDipWhileShutStaysShut() {
        val a = feed(Detector(), 0, 2200) { face(it, eyes = if (it in 800L..1500L) 0.45f else 0.9f) }
        assertEquals(listOf(Alert.EYES_CLOSED), a)
    }

    @Test fun lowScoringEyesAreCaughtAfterCalibration() {
        val d = Detector()
        feed(d, 0, 60100) { face(it, eyes = 0.05f) }
        assertTrue(Alert.EYES_CLOSED in feed(d, 60100, 63000) { face(it, eyes = 0.45f) })
    }

    @Test fun smsOnlyAfterTenSecondsWithoutResponse() {
        val c = AlarmClock(10_000)
        c.start(0)
        assertFalse(c.tick(9_900))
        assertTrue(c.tick(10_000))
        assertFalse(c.tick(20_000))
    }

    @Test fun imAwakeCancelsSms() {
        val c = AlarmClock(10_000)
        c.start(0); c.stop()
        assertFalse(c.tick(30_000))
        assertFalse(c.active)
    }

    @Test fun riskyHourNeedsThreeEvents() {
        assertFalse(Patterns.isRisky(listOf(1, 1), 1))
        assertTrue(Patterns.isRisky(listOf(1, 1, 2, 14), 1))
    }

    @Test fun modelInputIsResampledAtFiveHertz() {
        val w = Window(steps = 3)
        (0L..1000L step 100).forEach { w.add(face(it)) }
        assertEquals(3, w.values()!!.size)
    }
}

package com.drivealert

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.*
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.SmsManager
import kotlin.math.PI
import kotlin.math.sin

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** A two tone siren generated in code, played at full alarm volume. */
class Hooter(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var oldVolume = 0

    private val vibrator = context.getSystemService(Vibrator::class.java)

    /** Square waves stepping through [hz], each followed by a short gap so they don't blur together. */
    private fun tone(hz: List<Int>, msEach: Int, gapMs: Int = 0): ShortArray {
        val rate = 44100
        val n = rate * msEach / 1000
        val gap = rate * gapMs / 1000
        return ShortArray((n + gap) * hz.size) { i ->
            val at = i % (n + gap)
            if (at >= n) 0
            else if (sin(2 * PI * hz[i / (n + gap)] * at / rate) >= 0) Short.MAX_VALUE else Short.MIN_VALUE
        }
    }

    private fun play(data: ShortArray, loop: Boolean): AudioTrack {
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(data.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        t.write(data, 0, data.size)
        if (loop) t.setLoopPoints(0, data.size, -1)
        t.play()
        return t
    }

    fun start() {
        if (track != null) return
        oldVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
        // Harsh, uneven jumps in the range where hearing is sharpest.
        track = play(tone(listOf(2500, 3400, 2100, 3900, 2900, 3600), 140, 40), true)
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 150), 0))
    }

    fun stop() {
        val t = track ?: return
        t.stop(); t.release(); track = null
        vibrator.cancel()
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0) }
    }

    private var chirp: AudioTrack? = null
    fun beep() {
        if (track != null) return
        chirp?.release()
        chirp = play(tone(listOf(700, 700), 150), false)
    }
}

class Locator(private val context: Context) : LocationListener {
    private val manager = context.getSystemService(LocationManager::class.java)
    var last: Location? = null; private set

    @SuppressLint("MissingPermission")
    fun start() {
        if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION)) return
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) runCatching {
            manager.getLastKnownLocation(p)?.let { if (it.time > (last?.time ?: 0)) last = it }
            manager.requestLocationUpdates(p, 10_000L, 20f, this)
        }
    }

    fun stop() = manager.removeUpdates(this)
    override fun onLocationChanged(location: Location) { last = location }
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Needed below Android 11") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    fun describe(): String {
        val l = last ?: return "Location unknown"
        val mins = (System.currentTimeMillis() - l.time) / 60000
        val age = if (mins >= 2) " (${mins} min old)" else ""
        return "Location$age: https://maps.google.com/?q=${l.latitude},${l.longitude}"
    }
}

object Sms {
    private const val ACTION = "com.drivealert.SMS_RESULT"

    /** Sends to every contact and reports each result from the phone network. */
    fun send(context: Context, numbers: List<String>, message: String, onResult: (String, Boolean) -> Unit) {
        val app = context.applicationContext
        if (!app.has(Manifest.permission.SEND_SMS)) { numbers.forEach { onResult(it, false) }; return }
        @Suppress("DEPRECATION")
        val sms = if (Build.VERSION.SDK_INT >= 31) app.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        numbers.forEachIndexed { index, number ->
            val action = "$ACTION.${System.nanoTime()}.$index"
            val parts = sms.divideMessage(message)
            var waiting = parts.size
            var ok = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (resultCode != android.app.Activity.RESULT_OK) ok = false
                    if (--waiting == 0) { app.unregisterReceiver(this); onResult(number, ok) }
                }
            }
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver, filter)
            val intents = ArrayList(parts.indices.map {
                PendingIntent.getBroadcast(app, it, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
            })
            runCatching { sms.sendMultipartTextMessage(number, null, parts, intents, null) }
                .onFailure { app.unregisterReceiver(receiver); onResult(number, false) }
        }
    }
}

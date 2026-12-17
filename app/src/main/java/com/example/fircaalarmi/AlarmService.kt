package com.example.fircaalarmi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class AlarmService : Service() {

    companion object {
        const val CHANNEL_ID = "firca_alarm_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.fircaalarmi.START"
        const val ACTION_STOP = "com.example.fircaalarmi.STOP"

        @Volatile
        var isRinging: Boolean = false
    }

    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var currentLevel = -1

    private val escalateRunnable = object : Runnable {
        private var startMs = 0L
        fun begin() {
            startMs = System.currentTimeMillis()
            handler.removeCallbacks(this)
            run()
        }

        override fun run() {
            if (!isRinging) return
            val elapsedSec = (System.currentTimeMillis() - startMs) / 1000L
            val nextLevel = when {
                elapsedSec >= 60 -> 3
                elapsedSec >= 30 -> 2
                else -> 1
            }
            if (nextLevel != currentLevel) {
                currentLevel = nextLevel
                applyVibrationLevel(nextLevel)
            }
            if (nextLevel < 3) {
                handler.postDelayed(this, 5000L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAlarm()
            return START_NOT_STICKY
        }

        isRinging = true
        currentLevel = -1
        createChannel()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("ringing", true)
            this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            200,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Fırça Alarmı")
            .setContentText("Ses yok. Diş fırçanı gösterene kadar titrer.")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pendingIntent)
            .setFullScreenIntent(pendingIntent, true)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)

        acquireWakeLock()
        initVibrator()
        escalateRunnable.begin()
        return START_STICKY
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Fırça Alarmı",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Titreşimli diş fırçası alarmı"
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "FircaAlarmi::AlarmWakeLock"
        ).apply {
            acquire(15 * 60 * 1000L)
        }
    }

    private fun initVibrator() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    private fun applyVibrationLevel(level: Int) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        vib.cancel()

        val (timings, amps) = when (level) {
            1 -> longArrayOf(0, 300, 500, 300, 500) to intArrayOf(0, 180, 0, 180, 0)
            2 -> longArrayOf(0, 550, 250, 550, 250) to intArrayOf(0, 225, 0, 225, 0)
            else -> longArrayOf(0, 900, 150, 700, 150) to intArrayOf(0, 255, 0, 255, 0)
        }

        val effect = if (vib.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(timings, amps, 0)
        } else {
            VibrationEffect.createWaveform(timings, 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_ALARM)
                .build()
            vib.vibrate(effect, attrs)
        } else {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            @Suppress("DEPRECATION")
            vib.vibrate(effect, attrs)
        }
    }

    private fun stopAlarm() {
        isRinging = false
        handler.removeCallbacksAndMessages(null)
        vibrator?.cancel()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isRinging = false
        handler.removeCallbacksAndMessages(null)
        vibrator?.cancel()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
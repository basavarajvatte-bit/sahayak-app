package com.sahayak.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * PDF chhoti karne / split karne ka kaam lamba chalta hai. Android aise kaam ko background me rok deta hai
 * ya app band kar deta hai, aur file save hone se pehle kaam beech me reh jata hai.
 * Ye service khud koi kaam nahi karti: bas ek "kaam chal raha hai" notification dikhati hai aur phone ko jagaye rakhti hai,
 * taaki PdfActivity ka kaam poora hokar file save ho jaye.
 */
class KeepAliveService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "PDF ka kaam chal raha hai…"
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "PDF ka kaam", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Sahayak PDF")
            .setContentText(text)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, note)
        }
        if (lock == null) {
            try {
                val power = getSystemService(POWER_SERVICE) as PowerManager
                // Zyada se zyada 3 ghante; kaam khatam hote hi service band hoke ise chhod deti hai
                lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sahayak:pdf").apply { acquire(3 * 60 * 60 * 1000L) }
            } catch (e: Exception) {
                // Bina wake lock ke bhi chalega
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try {
            lock?.takeIf { it.isHeld }?.release()
        } catch (e: Exception) {
            // Pehle hi chhoda
        }
        lock = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TEXT = "text"
        private const val CHANNEL = "pdf_work"
        private const val ID = 7709
    }
}

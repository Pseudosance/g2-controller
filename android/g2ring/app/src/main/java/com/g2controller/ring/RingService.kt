package com.g2controller.ring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo

/** Keeps the app alive while the phone is acting as the ring. */
class RingService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ring", "Phone ring", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "ring")
            .setSmallIcon(R.drawable.ic_ring)
            .setContentTitle("G2 Ring is running")
            .setContentText("Your phone is acting as the ring")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        Ring.start(this, Prefs.phoneMac(this))
        return START_STICKY
    }

    override fun onDestroy() {
        Ring.stop()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, RingService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, RingService::class.java))
    }
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("g2ring", Context.MODE_PRIVATE)
    fun ringMacText(ctx: Context) = p(ctx).getString("ring_mac", "") ?: ""
    fun setRingMac(ctx: Context, s: String) = p(ctx).edit().putString("ring_mac", s.trim().uppercase()).apply()
    fun phoneMacText(ctx: Context) = p(ctx).getString("phone_mac", "") ?: ""
    fun setPhoneMac(ctx: Context, s: String) = p(ctx).edit().putString("phone_mac", s.trim().uppercase()).apply()
    fun ringMac(ctx: Context) = Proto.parseMac(ringMacText(ctx))
    fun phoneMac(ctx: Context) = Proto.parseMac(phoneMacText(ctx))
}

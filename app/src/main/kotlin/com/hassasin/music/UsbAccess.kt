package com.hassasin.music

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build

/** Asks Android for the app's access to the plugged-in DAC; when allowed, the sound moves to it. */
object UsbAccess {
    private const val ACTION = "com.hassasin.music.USB_ACCESS"
    @Volatile private var registered = false

    /** True when Android's question was shown (a DAC is plugged in and the app may not use it yet). */
    fun ask(context: Context): Boolean {
        val app = context.applicationContext
        val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
        val dac = UsbDacProbe.findDac(usb) ?: return false
        if (usb.hasPermission(dac)) return false
        if (!registered) {
            registered = true
            val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { Playback.onDacMaybeChanged() } }
            val f = IntentFilter(ACTION)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(r, f)
        }
        val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION).setPackage(app.packageName), PendingIntent.FLAG_MUTABLE)
        return runCatching { usb.requestPermission(dac, pi); true }.getOrDefault(false)
    }
}

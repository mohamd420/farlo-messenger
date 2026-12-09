package com.desertcomm.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if ((action == Intent.ACTION_BOOT_COMPLETED && Build.VERSION.SDK_INT < 35) || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val svcIntent = Intent(context, DesertCommFgService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svcIntent)
                } else {
                    context.startService(svcIntent)
                }
            }
        }
    }
}
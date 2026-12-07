package com.example.jarvistester

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("diagnostic_session", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val event = when (intent.action) {
            Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> {
                val pkg = intent.data?.schemeSpecificPart.orEmpty()
                if (pkg != "com.example.jarvis") return
                "PACKAGE_INSTALLED | package=$pkg | replacing=${intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)}"
            }
            "com.example.jarvistester.DIAGNOSTIC_EVENT" -> {
                val source = intent.getStringExtra("source_package").orEmpty()
                if (source != "com.example.jarvis") return
                "${intent.getStringExtra("event").orEmpty()} | ${intent.getStringExtra("detail").orEmpty()}"
            }
            else -> return
        }
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(now))
        val line = "$time | $event"
        synchronized(DiagnosticEventReceiver::class.java) {
            val previous = prefs.getString("events", "").orEmpty()
            prefs.edit().putString("events", (previous + line + "\\n").takeLast(24000)).apply()
        }
    }

    companion object {
        fun readLog(context: Context): String = context.getSharedPreferences("diagnostic_session", Context.MODE_PRIVATE).getString("events", "").orEmpty()
    }
}

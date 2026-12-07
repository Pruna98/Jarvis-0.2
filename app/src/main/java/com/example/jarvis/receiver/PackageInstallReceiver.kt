
package com.example.jarvis.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class PackageInstallReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_UPDATE_INSTALLED =
            "com.example.jarvis.UPDATE_INSTALLED"
    }

    override fun onReceive(
        context: Context,
        intent: Intent
    ) {

        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val updateIntent = Intent(
            ACTION_UPDATE_INSTALLED
        ).apply {
            setPackage(context.packageName)
        }

        context.sendBroadcast(updateIntent)
    }
}

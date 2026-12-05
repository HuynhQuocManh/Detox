package com.example.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

class DetoxDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context.applicationContext, DetoxDeviceAdminReceiver::class.java)
        }

        fun getAdbActivationCommand(context: Context): String {
            val component = getComponentName(context).flattenToString()
            return "adb shell dpm set-device-owner $component"
        }
    }
}

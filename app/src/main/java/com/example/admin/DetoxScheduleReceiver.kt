package com.example.admin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DetoxScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val action = intent?.action
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED
                ) {
                    runCatching {
                        DeviceOwnerLockManager.healSystemPackagesIfOwner(appContext)
                    }
                }
                runCatching {
                    DeviceOwnerLockManager.syncLockStateAndScheduleNext(appContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_SYNC_DETOX = "com.aistudio.tinhdetox.ACTION_SYNC_DETOX"
    }
}

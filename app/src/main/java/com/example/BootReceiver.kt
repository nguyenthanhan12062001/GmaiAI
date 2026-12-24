package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexo.mailai.feature.assistant.impl.ReminderScheduler
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BootReceiverEntryPoint {
  fun reminderScheduler(): ReminderScheduler
}

class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
    val pendingResult = goAsync()
    val appContext = context.applicationContext
    val entry = EntryPointAccessors.fromApplication(appContext, BootReceiverEntryPoint::class.java)
    CoroutineScope(SupervisorJob()).launch {
      try {
        entry.reminderScheduler().rescheduleAllActive()
        MailSyncScheduler.rescheduleFromPrefs(appContext)
      } finally {
        pendingResult.finish()
      }
    }
  }
}

package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nexo.mailai.feature.assistant.impl.ReminderScheduler
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
  private var pendingConversationId by mutableStateOf<String?>(null)
  private var pendingOpenTab by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    pendingConversationId = intent?.getStringExtra(ReminderScheduler.EXTRA_CONVERSATION_ID)
    pendingOpenTab = intent?.getStringExtra(MailAiWidgetProvider.EXTRA_OPEN_TAB)

    // Configure App Check with launch intent before any UI, ViewModel, or Firebase call.
    configureAppCheck(this, intent)

    enableEdgeToEdge()
    setContent {
      MailAiApp(
        pendingConversationId = pendingConversationId,
        onConsumePendingConversation = { pendingConversationId = null },
        pendingOpenTab = pendingOpenTab,
        onConsumePendingOpenTab = { pendingOpenTab = null },
      )
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    intent.getStringExtra(ReminderScheduler.EXTRA_CONVERSATION_ID)?.let { cid ->
      pendingConversationId = cid
    }
    intent.getStringExtra(MailAiWidgetProvider.EXTRA_OPEN_TAB)?.let { tab ->
      pendingOpenTab = tab
    }
  }
}

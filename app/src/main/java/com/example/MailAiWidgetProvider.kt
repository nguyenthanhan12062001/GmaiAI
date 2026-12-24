package com.example

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.MailDao
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
  fun accountDao(): AccountDao
  fun mailDao(): MailDao
}

class MailAiWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob()).launch {
      try {
        updateWidgets(context.applicationContext, appWidgetManager, appWidgetIds)
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    const val EXTRA_OPEN_TAB = "extra_open_tab"
    const val TAB_CHAT = "chat"

    fun refreshAll(context: Context) {
      val appContext = context.applicationContext
      val mgr = AppWidgetManager.getInstance(appContext)
      val ids = mgr.getAppWidgetIds(ComponentName(appContext, MailAiWidgetProvider::class.java))
      if (ids.isEmpty()) return
      CoroutineScope(SupervisorJob()).launch {
        updateWidgets(appContext, mgr, ids)
      }
    }

    private suspend fun updateWidgets(context: Context, mgr: AppWidgetManager, ids: IntArray) {
      val entry = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
      val activeAccount = runCatching {
        entry.accountDao().getAccounts().firstOrNull { it.isActive }
          ?: entry.accountDao().getAccounts().firstOrNull()
      }.getOrNull()

      val unreadCount = if (activeAccount != null) {
        runCatching { entry.mailDao().getUnreadInboxCount(activeAccount.accountId) }.getOrDefault(0)
      } else {
        0
      }
      val topThreads = if (activeAccount != null) {
        runCatching { entry.mailDao().getTopInboxThreads(activeAccount.accountId, 3) }.getOrDefault(emptyList())
      } else {
        emptyList()
      }

      val openInboxIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
      val openInboxPi = PendingIntent.getActivity(
        context,
        101,
        openInboxIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

      val openChatIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_OPEN_TAB, TAB_CHAT)
      }
      val openChatPi = PendingIntent.getActivity(
        context,
        102,
        openChatIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

      for (id in ids) {
        val views = RemoteViews(context.packageName, R.layout.widget_mailai)
        views.setTextViewText(R.id.widget_unread_badge, "$unreadCount chưa đọc")
        views.setOnClickPendingIntent(R.id.widget_root, openInboxPi)
        views.setOnClickPendingIntent(R.id.widget_ask_ai_btn, openChatPi)

        val slots = listOf(R.id.widget_thread_1, R.id.widget_thread_2, R.id.widget_thread_3)
        slots.forEachIndexed { idx, viewId ->
          val t = topThreads.getOrNull(idx)
          if (t != null) {
            val dot = if (t.isUnread) "● " else ""
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setTextViewText(viewId, "$dot${t.senderName}: ${t.subject}")
          } else if (idx == 0) {
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setTextViewText(viewId, if (activeAccount == null) "Mở MailAI để đăng nhập" else "Không có email mới")
          } else {
            views.setViewVisibility(viewId, View.GONE)
          }
        }
        mgr.updateAppWidget(id, views)
      }
    }
  }
}

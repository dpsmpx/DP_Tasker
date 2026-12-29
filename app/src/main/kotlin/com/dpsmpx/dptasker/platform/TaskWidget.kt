package com.dpsmpx.dptasker.platform

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.widget.RemoteViews
import com.dpsmpx.dptasker.MainActivity
import com.dpsmpx.dptasker.QuickAddActivity
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Agenda
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Виджет «Сегодня»: просроченные и сегодняшние задачи, отметка и быстрое добавление. */
object TaskWidget {
    fun update(context: Context, agenda: Agenda) {
        // До первой разблокировки виджеты системе недоступны.
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, TaskWidgetProvider::class.java))
        if (ids.isEmpty()) return
        val due = agenda.tasks
        val items = RemoteViews.RemoteCollectionItems.Builder()
        due.take(30).forEachIndexed { index, task ->
            val row = RemoteViews(context.packageName, R.layout.widget_row)
            val time = agenda.blocks[task.id]?.let { block ->
                block.carriedFrom?.let { "Вчера " + TimeText.time(context, it.hour, it.minute) }
                    ?: (TimeText.time(context, block.start / 60 % 24, block.start % 60) +
                        if (block.start >= 1440) " +1" else "")
            } ?: task.time?.let { TimeText.time(context, it.hour, it.minute) }
            row.setTextViewText(R.id.title, listOfNotNull(time, task.title).joinToString(" "))
            row.setOnClickFillInIntent(R.id.check, Intent().forTask(task)
                .putExtra(TaskReceiver.EXTRA_COMPLETION, java.util.UUID.randomUUID().toString()))
            items.addItem(index.toLong(), row)
        }
        val views = RemoteViews(context.packageName, R.layout.widget)
        views.setTextViewText(R.id.header, "Сегодня · ${due.size}")
        views.setRemoteAdapter(R.id.list, items.build())
        views.setEmptyView(R.id.list, R.id.empty)
        val done = Intent(context, TaskReceiver::class.java).setAction(TaskReceiver.ACTION_DONE)
        views.setPendingIntentTemplate(R.id.list, PendingIntent.getBroadcast(context, 1, done, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
        views.setOnClickPendingIntent(R.id.header, open(context, MainActivity::class.java))
        views.setOnClickPendingIntent(R.id.add, open(context, QuickAddActivity::class.java))
        manager.updateAppWidget(ids, views)
    }

    private fun open(context: Context, target: Class<*>): PendingIntent =
        PendingIntent.getActivity(context, 0, Intent(context, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
}

class TaskWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val result = goAsync()
        TaskerApp.scope.launch {
            try {
                TaskWidget.update(context, TaskerApp.graph(context).repository.widgetAgenda.first())
            } finally {
                result.finish()
            }
        }
    }
}

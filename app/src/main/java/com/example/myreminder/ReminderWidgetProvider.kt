package com.example.myreminder

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class WidgetColorTheme(
    val label: String,
    val headerColorInt: Int,
    val accentColorInt: Int
) {
    BLUE("Classic Blue", Color.parseColor("#1976D2"), Color.parseColor("#1976D2")),
    GREEN("Emerald Green", Color.parseColor("#2E7D32"), Color.parseColor("#2E7D32")),
    ORANGE("Sunset Orange", Color.parseColor("#EF6C00"), Color.parseColor("#EF6C00")),
    PURPLE("Royal Purple", Color.parseColor("#6A1B9A"), Color.parseColor("#6A1B9A")),
    CHARCOAL("Charcoal Slate", Color.parseColor("#37474F"), Color.parseColor("#455A64"));

    fun key(): String = name

    companion object {
        fun fromKey(key: String?): WidgetColorTheme {
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: BLUE
        }
    }
}

class ReminderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val EXTRA_WIDGET_ACTION = "extra_widget_action"
        const val ACTION_QUICK_ADD = "action_quick_add"
        const val ACTION_VOICE_ADD = "action_voice_add"
        const val ACTION_OPEN_DETAIL = "action_open_detail"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"

        fun isNight(context: Context): Boolean {
            val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return mask == Configuration.UI_MODE_NIGHT_YES
        }

        /** Lightens theme colours in dark mode so they stay readable on the dark widget. */
        fun adaptColor(context: Context, color: Int): Int =
            if (isNight(context)) ColorUtils.blendARGB(color, Color.WHITE, 0.45f) else color

        fun notifyAllWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val componentName = ComponentName(context, ReminderWidgetProvider::class.java)
            val ids = appWidgetManager.getAppWidgetIds(componentName)
            if (ids.isNotEmpty()) {
                appWidgetManager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list_view)
                for (id in ids) {
                    updateAppWidget(context, appWidgetManager, id)
                }
            }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_reminder)
            val theme = WidgetColorTheme.fromKey(AlertPreferences.getWidgetThemeKey(context))

            views.setTextViewText(R.id.widget_title, "MyReminder")
            views.setInt(R.id.widget_title, "setTextColor", adaptColor(context, theme.headerColorInt))

            // Mic icon: open the app and start voice input straight away
            val voiceIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_WIDGET_ACTION, ACTION_VOICE_ADD)
            }
            val voicePending = PendingIntent.getActivity(
                context,
                1004,
                voiceIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_voice_btn, voicePending)

            // Cart mic: shopping voice popup, without opening the app
            val shopIntent = Intent(context, ShoppingVoiceActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            views.setOnClickPendingIntent(
                R.id.widget_shopping_btn,
                PendingIntent.getActivity(context, 1010, shopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )

            // (+) icon: open the app directly to Quick Add
            val quickAddIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_WIDGET_ACTION, ACTION_QUICK_ADD)
            }
            val quickAddPending = PendingIntent.getActivity(
                context,
                1001,
                quickAddIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_quick_add_btn, quickAddPending)

            // Open app home when widget header title is tapped
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                1002,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_title, openAppPending)

            // Bind RemoteViewsService for the scrollable active reminders list
            val serviceIntent = Intent(context, ReminderWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            views.setRemoteAdapter(R.id.widget_list_view, serviceIntent)
            views.setEmptyView(R.id.widget_list_view, R.id.widget_empty_text)

            // Template PendingIntent for clicking individual reminder rows
            val detailTemplateIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_WIDGET_ACTION, ACTION_OPEN_DETAIL)
            }
            val detailTemplatePending = PendingIntent.getActivity(
                context,
                1003,
                detailTemplateIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            views.setPendingIntentTemplate(R.id.widget_list_view, detailTemplatePending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}

class ReminderWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return ReminderRemoteViewsFactory(applicationContext)
    }
}

private class ReminderRemoteViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var reminders: List<ReminderEntity> = emptyList()

    override fun onCreate() {
        loadData()
    }

    override fun onDataSetChanged() {
        loadData()
    }

    private fun loadData() {
        reminders = try {
            runBlocking {
                ReminderDatabase.getInstance(context).reminderDao().getActiveRemindersSync()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun onDestroy() {
        reminders = emptyList()
    }

    override fun getCount(): Int = reminders.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_reminder_item)
        if (position !in reminders.indices) return views

        val item = reminders[position]
        val theme = WidgetColorTheme.fromKey(AlertPreferences.getWidgetThemeKey(context))

        views.setTextViewText(
            R.id.widget_item_title,
            item.title.ifBlank { "Untitled reminder" }
        )

        val triggerMillis = item.triggerTimeMillis
        if (triggerMillis != null) {
            val fmt = if (item.isAllDay) {
                SimpleDateFormat("EEE, MMM d", Locale.getDefault())
            } else {
                SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
            }
            views.setTextViewText(R.id.widget_item_time, fmt.format(Date(triggerMillis)))
            val isPast = triggerMillis < System.currentTimeMillis()
            views.setInt(
                R.id.widget_item_time,
                "setTextColor",
                if (isPast) context.getColor(R.color.widget_past_orange)
                else ReminderWidgetProvider.adaptColor(context, theme.accentColorInt)
            )
        } else {
            views.setTextViewText(R.id.widget_item_time, "No date set")
            views.setInt(R.id.widget_item_time, "setTextColor", context.getColor(R.color.widget_text_secondary))
        }

        val fillInIntent = Intent().apply {
            putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
            putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, item.id)
        }
        views.setOnClickFillInIntent(R.id.widget_item_root, fillInIntent)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = reminders.getOrNull(position)?.id ?: position.toLong()

    override fun hasStableIds(): Boolean = true
}

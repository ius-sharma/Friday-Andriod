package com.personal.friday.widget

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.personal.friday.MainActivity
import com.personal.friday.R
import com.personal.friday.FridayOverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.TimeUnit

class FridayHudWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        Log.d(TAG, "onUpdate called for ${appWidgetIds.size} widgets")
        updateAllWidgets(context)

        // Trigger immediate background refresh if weather is stale (older than 20 mins)
        val cached = FridayWeatherRepository.getCachedWeather(context)
        if (System.currentTimeMillis() - cached.lastUpdatedMillis > 20 * 60 * 1000L) {
            triggerAsyncWeatherRefresh(context)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateAllWidgets(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        Log.i(TAG, "FridayHudWidget enabled. Scheduling WorkManager periodic sync...")
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val syncRequest = PeriodicWorkRequestBuilder<FridayWidgetSyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                syncRequest
            )
        } catch (e: Exception) {
            Log.w(TAG, "Error scheduling WorkManager", e)
        }

        // Fetch fresh weather immediately upon adding widget
        triggerAsyncWeatherRefresh(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        Log.i(TAG, "FridayHudWidget disabled. Cancelling periodic sync...")
        try {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        } catch (e: Exception) {
            Log.w(TAG, "Error cancelling WorkManager", e)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        Log.d(TAG, "onReceive action: ${intent.action}")

        when (intent.action) {
            ACTION_REFRESH_WEATHER -> {
                triggerAsyncWeatherRefresh(context)
            }
            ACTION_TRIGGER_VOICE -> {
                if (FridayOverlayService.isRunning) {
                    val serviceIntent = Intent(context, FridayOverlayService::class.java).apply {
                        action = FridayOverlayService.ACTION_TRIGGER_LISTENING
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                } else {
                    val appIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    context.startActivity(appIntent)
                }
            }
        }
    }

    companion object {
        private const val TAG = "FridayHudWidget"
        const val ACTION_REFRESH_WEATHER = "com.personal.friday.widget.ACTION_REFRESH_WEATHER"
        const val ACTION_TRIGGER_VOICE = "com.personal.friday.widget.ACTION_TRIGGER_VOICE"
        private const val WORK_NAME = "FridayWidgetSyncWorker"

        private val providerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        fun triggerAsyncWeatherRefresh(context: Context) {
            providerScope.launch {
                try {
                    FridayWeatherRepository.fetchCurrentWeather(context.applicationContext)
                    updateAllWidgets(context.applicationContext)
                } catch (e: Exception) {
                    Log.w(TAG, "Async weather fetch error", e)
                }
            }
        }

        fun updateAllWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return
            val widgetIds = appWidgetManager.getAppWidgetIds(
                ComponentName(context, FridayHudWidgetProvider::class.java)
            )
            if (widgetIds.isEmpty()) return

            val weather = FridayWeatherRepository.getCachedWeather(context)
            val running = FridayOverlayService.isRunning
            val wakeWord = context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                .getBoolean("wakeword_enabled", true)
            val state = when {
                !running -> "Off"
                wakeWord -> "Listening"
                else -> "On"
            }
            val vitals = listOfNotNull(getBatteryText(context), getMemoryText(context)).joinToString("  ")

            for (widgetId in widgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_friday_hud)

                views.setTextViewText(R.id.tv_widget_temp, "${Math.round(weather.tempCelsius)}°")
                views.setTextViewText(R.id.tv_widget_condition_city, getConditionText(weather))
                views.setImageViewBitmap(
                    R.id.iv_widget_wave_chart,
                    drawChart(context, weather, appWidgetManager.getAppWidgetOptions(widgetId))
                )

                views.setImageViewResource(
                    R.id.iv_widget_state,
                    if (running) R.drawable.angaar_idle else R.drawable.ic_friday_mark_off
                )
                views.setTextViewText(R.id.tv_widget_state, state)
                views.setTextViewText(R.id.tv_widget_vitals, vitals)

                // 4. CLICK PENDING INTENTS
                // A: Refresh Weather (Tap on Refresh Icon or Right Chart Card)
                val refreshIntent = Intent(context, FridayHudWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH_WEATHER
                }
                val refreshPending = PendingIntent.getBroadcast(
                    context,
                    101,
                    refreshIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.btn_widget_refresh, refreshPending)
                views.setOnClickPendingIntent(R.id.layout_chart_pod, refreshPending)

                // B: Voice Action Button (Direct Friday Voice Listening)
                val voiceIntent = Intent(context, FridayHudWidgetProvider::class.java).apply {
                    action = ACTION_TRIGGER_VOICE
                }
                val voicePending = PendingIntent.getBroadcast(
                    context,
                    102,
                    voiceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.btn_widget_voice, voicePending)

                // C: Open App (Tap on Left Weather Pod or Bottom Telemetry)
                val appIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val appPending = PendingIntent.getActivity(
                    context,
                    103,
                    appIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.layout_weather_pod, appPending)
                views.setOnClickPendingIntent(R.id.layout_telemetry_click, appPending)

                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }

        /** Draws at the size the chart gets in the portrait layout, so it is not scaled. */
        private fun drawChart(context: Context, weather: FridayWeatherData, options: Bundle?): android.graphics.Bitmap {
            val density = context.resources.displayMetrics.density
            val widgetWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)?.takeIf { it > 0 } ?: 340
            val widgetHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)?.takeIf { it > 0 } ?: 160
            // Minus paddings and the gap, then the 1.3 of 2.3 share; minus the rows above and below the chart.
            val chartWidth = ((widgetWidth - 44) * 1.3f / 2.3f).coerceIn(90f, 400f)
            val chartHeight = (widgetHeight - 96f).coerceIn(50f, 240f)
            return FridayWaveChartDrawer.drawWaveChart(
                hourlyList = weather.hourlyForecast,
                width = (chartWidth * density).toInt(),
                height = (chartHeight * density).toInt(),
                density = density
            )
        }

        /** Rain matters more than the city name, so it takes its place when likely. */
        private fun getConditionText(weather: FridayWeatherData): String {
            val condition = weather.conditionText.lowercase().replaceFirstChar { it.uppercase() }
            val rainChance = weather.hourlyForecast.maxOfOrNull { it.secondaryValue }?.toInt() ?: 0
            val city = weather.cityName.takeIf { it.isNotBlank() && it != "Locating..." && it != "My Location" }
            return when {
                rainChance >= 40 -> "$condition, $rainChance% rain"
                city != null -> "$condition, $city"
                else -> condition
            }
        }

        private fun getBatteryText(context: Context): String? {
            return try {
                val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) "Battery ${level * 100 / scale}%" else null
            } catch (_: Exception) {
                null
            }
        }

        private fun getMemoryText(context: Context): String? {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val usedGb = (info.totalMem - info.availMem) / (1024.0 * 1024.0 * 1024.0)
            return String.format(Locale.US, "RAM %.1f GB", usedGb)
        }
    }
}

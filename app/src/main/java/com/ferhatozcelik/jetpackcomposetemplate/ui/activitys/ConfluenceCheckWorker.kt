
package com.ferhatozcelik.jetpackcomposetemplate.ui.activitys

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

data class ConfluenceResult(
    val pair: String,
    val h4Bias: String,
    val h1Bias: String,
    val m15Bias: String,
    val confluencePercent: Int,
    val overallBias: String,
    val isFullAlignment: Boolean
)

object MarketStructureEvaluator {
    suspend fun evaluate(pair: String = "BTCUSD"): ConfluenceResult {
        val h4 = fetchTrend(pair, "H4")
        val h1 = fetchTrend(pair, "H1")
        val m15 = fetchTrend(pair, "M15")

        val trends = listOf(h4, h1, m15)
        val bullish = trends.count { it == "BULLISH" }
        val bearish = trends.count { it == "BEARISH" }
        val maxAligned = maxOf(bullish, bearish)

        val percent = (maxAligned * 100) / trends.size
        val isFull = maxAligned == trends.size && (bullish > 0 || bearish > 0)
        val bias = when {
            bullish > bearish -> "BULLISH"
            bearish > bullish -> "BEARISH"
            else -> "NEUTRAL"
        }

        return ConfluenceResult(
            pair = pair,
            h4Bias = h4,
            h1Bias = h1,
            m15Bias = m15,
            confluencePercent = percent,
            overallBias = bias,
            isFullAlignment = isFull
        )
    }

    private suspend fun fetchTrend(pair: String, timeframe: String): String {
        // TODO: Connect to your existing UI-free market-structure evaluator
        return "NEUTRAL"
    }
}

class ConfluenceCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val pair = "BTCUSD"
            val result = MarketStructureEvaluator.evaluate(pair)

            val prefs = applicationContext.getSharedPreferences(
                "confluence_worker_state",
                Context.MODE_PRIVATE
            )

            val wasFull = prefs.getBoolean("was_full_$pair", false)
            if (result.isFullAlignment && !wasFull) {
                postConfluenceAlert(
                    title = "BTC/USD — 100% Confluence (${result.overallBias})",
                    body = "H4: ${result.h4Bias} | H1: ${result.h1Bias} | M15: ${result.m15Bias}"
                )
            }

            prefs.edit()
                .putBoolean("was_full_$pair", result.isFullAlignment)
                .apply()

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun postConfluenceAlert(title: String, body: String) {
        val context = applicationContext

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        val channelId = "confluence_100_alerts"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "100% Confluence Alerts",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(1001, notification)
    }
}

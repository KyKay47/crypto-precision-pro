package com.ferhatozcelik.jetpackcomposetemplate.ui.activitys

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ferhatozcelik.jetpackcomposetemplate.alerts.ConfluenceNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class MarketBias { BULLISH, BEARISH, NEUTRAL }

data class Candle(
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double
)

data class TimeframeStructure(
    val timeframe: String,
    val bias: MarketBias,
    val lastSwingHigh: Double?,
    val lastSwingLow: Double?,
    val reason: String
)

data class ConfluenceEvaluation(
    val symbol: String,
    val h4: TimeframeStructure,
    val h1: TimeframeStructure,
    val m15: TimeframeStructure,
    val confluencePercent: Int,
    val overallBias: MarketBias,
    val isFullAlignment: Boolean
)

object RealMarketStructureEvaluator {

    fun evaluateFromCandles(
        symbol: String,
        h4Candles: List<Candle>,
        h1Candles: List<Candle>,
        m15Candles: List<Candle>
    ): ConfluenceEvaluation {
        val h4 = analyzeStructure("4h", h4Candles)
        val h1 = analyzeStructure("1h", h1Candles)
        val m15 = analyzeStructure("15min", m15Candles)

        val biases = listOf(h4.bias, h1.bias, m15.bias)
        val bullCount = biases.count { it == MarketBias.BULLISH }
        val bearCount = biases.count { it == MarketBias.BEARISH }
        val maxAligned = maxOf(bullCount, bearCount)

        val percent = (maxAligned * 100) / biases.size
        val isFull = maxAligned == biases.size && (bullCount == 3 || bearCount == 3)
        val overall = when {
            bullCount == 3 -> MarketBias.BULLISH
            bearCount == 3 -> MarketBias.BEARISH
            bullCount > bearCount -> MarketBias.BULLISH
            bearCount > bullCount -> MarketBias.BEARISH
            else -> MarketBias.NEUTRAL
        }

        return ConfluenceEvaluation(
            symbol = symbol,
            h4 = h4,
            h1 = h1,
            m15 = m15,
            confluencePercent = percent,
            overallBias = overall,
            isFullAlignment = isFull
        )
    }

    fun analyzeStructure(timeframe: String, candles: List<Candle>): TimeframeStructure {
        if (candles.size < 7) {
            return TimeframeStructure(timeframe, MarketBias.NEUTRAL, null, null, "INSUFFICIENT_CANDLES")
        }

        val swingHighs = mutableListOf<Double>()
        val swingLows = mutableListOf<Double>()

        for (i in 1 until candles.lastIndex - 1) {
            val prev = candles[i - 1]
            val curr = candles[i]
            val next = candles[i + 1]

            if (curr.high > prev.high && curr.high >= next.high) {
                swingHighs.add(curr.high)
            }
            if (curr.low < prev.low && curr.low <= next.low) {
                swingLows.add(curr.low)
            }
        }

        val lastHigh = swingHighs.lastOrNull()
        val prevHigh = swingHighs.dropLast(1).lastOrNull()
        val lastLow = swingLows.lastOrNull()
        val prevLow = swingLows.dropLast(1).lastOrNull()
        val latestClose = candles.last().close

        if (lastHigh != null && lastLow != null) {
            val brokeHigh = latestClose > lastHigh
            val brokeLow = latestClose < lastLow

            if (brokeHigh && !brokeLow) {
                return TimeframeStructure(timeframe, MarketBias.BULLISH, lastHigh, lastLow, "BOS_BULLISH")
            }
            if (brokeLow && !brokeHigh) {
                return TimeframeStructure(timeframe, MarketBias.BEARISH, lastHigh, lastLow, "BOS_BEARISH")
            }

            if (prevHigh != null && prevLow != null) {
                val hhHl = lastHigh > prevHigh && lastLow > prevLow
                val lhLl = lastHigh < prevHigh && lastLow < prevLow
                if (hhHl) {
                    return TimeframeStructure(timeframe, MarketBias.BULLISH, lastHigh, lastLow, "HH_HL")
                }
                if (lhLl) {
                    return TimeframeStructure(timeframe, MarketBias.BEARISH, lastHigh, lastLow, "LH_LL")
                }
            }
        }

        val lookback = candles.takeLast(12)
        val startClose = lookback.first().close
        val endClose = lookback.last().close
        val fallbackBias = when {
            endClose > startClose -> MarketBias.BULLISH
            endClose < startClose -> MarketBias.BEARISH
            else -> MarketBias.NEUTRAL
        }
        return TimeframeStructure(timeframe, fallbackBias, lastHigh, lastLow, "CLOSE_FALLBACK")
    }
}

class ConfluenceCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val symbol = "BTC/USD"
            val apiKey = inputData.getString("api_key").orEmpty()

            val h4Candles = fetchCandles(symbol, "4h", 60, apiKey)
            val h1Candles = fetchCandles(symbol, "1h", 60, apiKey)
            val m15Candles = fetchCandles(symbol, "15min", 60, apiKey)

            val eval = RealMarketStructureEvaluator.evaluateFromCandles(
                symbol = symbol,
                h4Candles = h4Candles,
                h1Candles = h1Candles,
                m15Candles = m15Candles
            )

            val prefs = applicationContext.getSharedPreferences(
                "confluence_worker_state",
                Context.MODE_PRIVATE
            )
            val prevFull = prefs.getBoolean("was_full_aligned", false)
            val prevBias = prefs.getString("last_bias", "")

            val shouldAlert = eval.isFullAlignment &&
                (!prevFull || prevBias != eval.overallBias.name)

            if (shouldAlert) {
                ConfluenceNotifier.ensureChannel(applicationContext)
                dispatchAlert(
                    context = applicationContext,
                    title = "100% Confluence — ${eval.symbol} (${eval.overallBias})",
                    body = "H4: ${eval.h4.bias} (${eval.h4.reason}) | " +
                        "H1: ${eval.h1.bias} (${eval.h1.reason}) | " +
                        "M15: ${eval.m15.bias} (${eval.m15.reason})"
                )
            }

            prefs.edit()
                .putBoolean("was_full_aligned", eval.isFullAlignment)
                .putString("last_bias", eval.overallBias.name)
                .putString("last_reason", "${eval.h4.reason}/${eval.h1.reason}/${eval.m15.reason}")
                .apply()

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun fetchCandles(
        symbol: String,
        interval: String,
        outputSize: Int,
        apiKey: String
    ): List<Candle> {
        val encodedSymbol = symbol.replace("/", "%2F")
        val keyParam = if (apiKey.isNotBlank()) "&apikey=$apiKey" else ""
        val urlString =
            "https://api.twelvedata.com/time_series?symbol=$encodedSymbol&interval=$interval&outputsize=$outputSize$keyParam"

        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
        }

        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        if (json.optString("status") == "error") {
            throw IllegalStateException("TwelveData error: ${json.optString("message")}")
        }

        val values = json.optJSONArray("values") ?: return emptyList()
        val parsed = ArrayList<Candle>(values.length())

        for (i in values.length() - 1 downTo 0) {
            val item = values.getJSONObject(i)
            val open = item.optString("open").toDoubleOrNull() ?: continue
            val high = item.optString("high").toDoubleOrNull() ?: continue
            val low = item.optString("low").toDoubleOrNull() ?: continue
            val close = item.optString("close").toDoubleOrNull() ?: continue
            parsed.add(Candle(open, high, low, close))
        }
        return parsed
    }

    private fun dispatchAlert(context: Context, title: String, body: String) {
        try {
            val method = ConfluenceNotifier::class.java.declaredMethods.firstOrNull { m ->
                m.parameterTypes.size == 3 &&
                    Context::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                    m.parameterTypes[1] == String::class.java &&
                    m.parameterTypes[2] == String::class.java
            }
            if (method != null) {
                method.isAccessible = true
                method.invoke(ConfluenceNotifier, context, title, body)
                return
            }
        } catch (_: Exception) {
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "confluence_alerts_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Confluence Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }
        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(2001, notif)
    }
}

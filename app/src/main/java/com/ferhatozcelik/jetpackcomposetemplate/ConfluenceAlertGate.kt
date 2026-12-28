package com.ferhatozcelik.jetpackcomposetemplate.alerts

import android.content.Context

class ConfluenceAlertGate(context: Context) {
    private val prefs = context.getSharedPreferences("confluence_alerts", Context.MODE_PRIVATE)

    fun onAnalysisUpdated(
        context: Context,
        confluenceRate: Int,
        bias: String,
        structure: String,
        priceText: String
    ) {
        val lastBias = prefs.getString("last_100_bias", null)

        if (confluenceRate >= 100 && bias.isNotBlank()) {
            if (lastBias != bias) {
                prefs.edit().putString("last_100_bias", bias).apply()
                ConfluenceNotifier.notifyFullConfluence(context, bias, structure, priceText)
            }
        } else if (lastBias != null) {
            prefs.edit().remove("last_100_bias").apply()
        }
    }
}

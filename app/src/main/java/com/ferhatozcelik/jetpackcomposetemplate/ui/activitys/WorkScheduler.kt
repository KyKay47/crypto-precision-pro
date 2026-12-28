package com.ferhatozcelik.jetpackcomposetemplate.ui.activitys

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.ferhatozcelik.jetpackcomposetemplate.BuildConfig
import java.util.concurrent.TimeUnit

fun scheduleConfluenceChecks(context: Context) {
    val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    val inputData = workDataOf(
        "api_key" to BuildConfig.TWELVE_DATA_API_KEY
    )

    val request = PeriodicWorkRequestBuilder<ConfluenceCheckWorker>(15, TimeUnit.MINUTES)
        .setInputData(inputData)
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()

    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "confluence_100_periodic",
        ExistingPeriodicWorkPolicy.UPDATE,
        request
    )
}

package com.example.jarvis.ai

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

/**
 * Фоновая проверка Qwen после завершения загрузки DownloadManager.
 * Загрузка идёт в системном DownloadManager и не прерывается закрытием приложения;
 * WorkManager доводит проверку SHA-256 и установку файла, даже если приложение закрыто.
 */
class QwenVerifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = QwenModelStore(applicationContext)
        if (store.inspect().isVerified) return Result.success()
        val progress = store.queryDownload()
        return when {
            progress.isRunning -> Result.retry()
            progress.isSuccessful -> {
                val result = store.verifyAndInstall()
                if (result.isSuccess) Result.success() else Result.failure()
            }
            else -> Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK = "qwen_verify_after_download"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<QwenVerifyWorker>().build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }
}

/** Приём завершения загрузки DownloadManager; ставит проверку в WorkManager. */
class QwenDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
            QwenVerifyWorker.enqueue(context)
        }
    }
}

package tech.eiki.globeswap.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Lädt eine Chat-Antwort aus dem [ReplyOutbox] hoch. Ohne Netz wartet WorkManager, bis wieder eins da ist;
 * bei Abbrüchen und Serverfehlern wird es mit wachsendem Abstand erneut versucht.
 */
class ReplyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        ServiceLocator.init(applicationContext)
        val conversationId = inputData.getString(KEY_CONVERSATION) ?: return Result.failure()
        val done = ServiceLocator.outbox.upload(conversationId, lastAttempt = runAttemptCount >= MAX_RETRIES)
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        private const val KEY_CONVERSATION = "conversationId"
        private const val MAX_RETRIES = 5

        private fun workName(conversationId: String) = "reply-$conversationId"

        fun enqueue(context: Context, conversationId: String, replace: Boolean) {
            val request = OneTimeWorkRequestBuilder<ReplyWorker>()
                .setInputData(workDataOf(KEY_CONVERSATION to conversationId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(conversationId),
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context, conversationId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(conversationId))
        }
    }
}

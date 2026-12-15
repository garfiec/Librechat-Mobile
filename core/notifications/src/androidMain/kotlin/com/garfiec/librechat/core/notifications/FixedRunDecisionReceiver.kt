package com.garfiec.librechat.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * A notification's Approve or Reject on a fixed-chat run. The decision is sent from a WorkManager job,
 * which outlives the receiver's few seconds; the action itself required an unlocked device.
 */
@Suppress("NoKoinComponentInterface", "NoInjectDelegate") // a manifest receiver resolves from Koin like the worker
class FixedRunDecisionReceiver : BroadcastReceiver(), KoinComponent {
    private val decisions: FixedRunQuickDecisions by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val approve = when (intent.action) {
            ACTION_APPROVE -> true
            ACTION_REJECT -> false
            else -> return
        }
        val target = intent.getStringExtra(EXTRA_TARGET) ?: return
        if (QuickDecisionTarget.decode(target)?.let(decisions::claim) != true) return
        val request = OneTimeWorkRequestBuilder<FixedRunDecisionWorker>()
            .setInputData(workDataOf(EXTRA_TARGET to target, KEY_APPROVE to approve))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }

    companion object {
        const val ACTION_APPROVE = "com.garfiec.librechat.action.FIXED_RUN_APPROVE"
        const val ACTION_REJECT = "com.garfiec.librechat.action.FIXED_RUN_REJECT"
        const val EXTRA_TARGET = "target"
        internal const val KEY_APPROVE = "approve"
    }
}

/** Resolves from Koin like `ScheduleCheckWorker`. */
@Suppress("NoKoinComponentInterface", "NoInjectDelegate") // see KDoc
class FixedRunDecisionWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params), KoinComponent {

    private val decisions: FixedRunQuickDecisions by inject()

    override suspend fun doWork(): Result {
        val target = inputData.getString(FixedRunDecisionReceiver.EXTRA_TARGET)?.let(QuickDecisionTarget::decode)
            ?: return Result.failure()
        decisions.decide(target, approve = inputData.getBoolean(FixedRunDecisionReceiver.KEY_APPROVE, false))
        return Result.success()
    }
}

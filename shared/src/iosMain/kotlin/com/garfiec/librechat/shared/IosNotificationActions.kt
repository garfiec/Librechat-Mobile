package com.garfiec.librechat.shared

import com.garfiec.librechat.core.notifications.FixedRunQuickDecisions
import com.garfiec.librechat.core.notifications.IOS_ACTION_APPROVE
import com.garfiec.librechat.core.notifications.IOS_ACTION_REJECT
import com.garfiec.librechat.core.notifications.QuickDecisionTarget

/** Swift-callable handlers for the actions on the app's notifications; see `AppDelegate`. */
object IosNotificationActions {

    /**
     * A notification's Approve or Reject ([action] is `approve` or `reject`) on the fixed-chat run that
     * [decision], the notification's `decision` userInfo value, names. True when it was sent; a failure
     * re-posts the notification without its actions.
     */
    @Throws(Exception::class)
    suspend fun decideFixedRun(action: String, decision: String): Boolean {
        val target = QuickDecisionTarget.decode(decision) ?: return false
        val approve = when (action) {
            IOS_ACTION_APPROVE -> true
            IOS_ACTION_REJECT -> false
            else -> return false
        }
        val decisions = IosKoinAccessor.koin.get<FixedRunQuickDecisions>()
        return decisions.claim(target) && decisions.decide(target, approve)
    }
}

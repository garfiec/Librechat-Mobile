package com.garfiec.librechat.feature.schedules.components

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.events.EventHook
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_connection_not_set_up
import com.garfiec.librechat.feature.schedules.resources.event_dead_dismissed
import com.garfiec.librechat.feature.schedules.resources.event_dead_error_dismiss
import com.garfiec.librechat.feature.schedules.resources.event_dead_error_gone
import com.garfiec.librechat.feature.schedules.resources.event_dead_error_queue
import com.garfiec.librechat.feature.schedules.resources.event_dead_error_repeat
import com.garfiec.librechat.feature.schedules.resources.event_dead_repeated
import com.garfiec.librechat.feature.schedules.resources.event_error_generic
import com.garfiec.librechat.feature.schedules.resources.event_hook_active
import com.garfiec.librechat.feature.schedules.resources.event_hook_error_credential
import com.garfiec.librechat.feature.schedules.resources.event_hook_error_forbidden
import com.garfiec.librechat.feature.schedules.resources.event_hook_error_limited
import com.garfiec.librechat.feature.schedules.resources.event_hook_error_missing
import com.garfiec.librechat.feature.schedules.resources.event_hook_error_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_hook_failed
import com.garfiec.librechat.feature.schedules.resources.event_hook_failed_need
import com.garfiec.librechat.feature.schedules.resources.event_hook_pending
import com.garfiec.librechat.feature.schedules.resources.event_setup_account_unusable
import com.garfiec.librechat.feature.schedules.resources.event_setup_added
import com.garfiec.librechat.feature.schedules.resources.event_setup_app_refused
import com.garfiec.librechat.feature.schedules.resources.event_setup_forbidden
import com.garfiec.librechat.feature.schedules.resources.event_setup_gone
import com.garfiec.librechat.feature.schedules.resources.event_setup_invalid
import com.garfiec.librechat.feature.schedules.resources.event_setup_kind_disabled
import com.garfiec.librechat.feature.schedules.resources.event_setup_not_recorded
import com.garfiec.librechat.feature.schedules.resources.event_setup_rotation_unconfirmed
import com.garfiec.librechat.feature.schedules.resources.event_setup_secret_unconfirmed
import com.garfiec.librechat.feature.schedules.resources.event_setup_source_limit
import com.garfiec.librechat.feature.schedules.resources.event_setup_source_rotating
import com.garfiec.librechat.feature.schedules.resources.event_setup_source_single
import com.garfiec.librechat.feature.schedules.resources.event_setup_token_refused
import com.garfiec.librechat.feature.schedules.resources.event_setup_unreachable
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** How a personal connection's webhook stands (web `Hooks`). */
@Composable
internal fun eventHookLabel(hook: EventHook): String {
    val need = hook.need
    return when {
        hook.status == "active" -> stringResource(Res.string.event_hook_active, hook.target)
        hook.status != "failed" -> stringResource(Res.string.event_hook_pending, hook.target)
        need != null -> stringResource(Res.string.event_hook_failed_need, hook.target, eventNeedLabel(need))
        else -> stringResource(Res.string.event_hook_failed, hook.target, stringResource(hookErrorLabel(hook.error)))
    }
}

/** Upstream `ConnectionHookError` (scripts/mirrors.json: event-hook-errors). */
private fun hookErrorLabel(error: String?): StringResource = when (error) {
    "forbidden" -> Res.string.event_hook_error_forbidden
    "missing" -> Res.string.event_hook_error_missing
    "credential" -> Res.string.event_hook_error_credential
    "limited" -> Res.string.event_hook_error_limited
    else -> Res.string.event_hook_error_unavailable
}

/** What a setup request came to; those that name a provider or an account take [EventSetupNotice.name]. */
fun eventSetupNoticeLabel(kind: Kind): StringResource = when (kind) {
    Kind.FAILED -> Res.string.event_error_generic
    Kind.FORBIDDEN -> Res.string.event_setup_forbidden
    Kind.INVALID -> Res.string.event_setup_invalid
    Kind.GONE -> Res.string.event_setup_gone
    Kind.NOT_CONFIGURED -> Res.string.event_connection_not_set_up
    Kind.APP_REFUSED -> Res.string.event_setup_app_refused
    Kind.UNREACHABLE -> Res.string.event_setup_unreachable
    Kind.NOT_RECORDED -> Res.string.event_setup_not_recorded
    Kind.SOURCE_LIMIT -> Res.string.event_setup_source_limit
    Kind.SOURCE_ROTATING -> Res.string.event_setup_source_rotating
    Kind.SOURCE_SINGLE -> Res.string.event_setup_source_single
    Kind.KIND_DISABLED -> Res.string.event_setup_kind_disabled
    Kind.TOKEN_REFUSED -> Res.string.event_setup_token_refused
    Kind.ACCOUNT_UNUSABLE -> Res.string.event_setup_account_unusable
    Kind.SECRET_UNCONFIRMED -> Res.string.event_setup_secret_unconfirmed
    Kind.ROTATION_UNCONFIRMED -> Res.string.event_setup_rotation_unconfirmed
    Kind.ADDED -> Res.string.event_setup_added
    Kind.LETTER_GONE -> Res.string.event_dead_error_gone
    Kind.LETTER_NOT_REPEATABLE -> Res.string.event_dead_error_repeat
    Kind.LETTER_NOT_DISMISSABLE -> Res.string.event_dead_error_dismiss
    Kind.QUEUE_UNAVAILABLE -> Res.string.event_dead_error_queue
    Kind.LETTER_REPEATED -> Res.string.event_dead_repeated
    Kind.LETTER_DISMISSED -> Res.string.event_dead_dismissed
}

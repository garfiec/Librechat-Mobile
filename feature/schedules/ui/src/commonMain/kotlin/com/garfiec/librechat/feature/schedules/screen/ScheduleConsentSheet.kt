package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantCopy
import com.garfiec.librechat.core.ui.grant.RunGrantSheet
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_boundary
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_changed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_choose_boundary
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_confirmed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_required
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_required_after
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_title
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_unsupported
import org.jetbrains.compose.resources.stringResource

/**
 * "Scheduled MCP authorization" (v0.8.9-rc1, web `SidePanel/Schedules/Consent.tsx`): the schedule's
 * run grant in the shared sheet, in a schedule's words.
 */
@Composable
internal fun ScheduleConsentSheet(state: RunGrantSheetState, actions: RunGrantActions) {
    RunGrantSheet(
        state = state,
        actions = actions,
        copy = RunGrantCopy(
            title = stringResource(Res.string.schedule_consent_title),
            boundary = stringResource(
                if (state.grantChoices) Res.string.schedule_consent_choose_boundary else Res.string.schedule_consent_boundary,
            ),
            changed = stringResource(Res.string.schedule_consent_changed),
            unsupported = stringResource(Res.string.schedule_consent_unsupported),
            confirmed = stringResource(Res.string.schedule_consent_confirmed),
            required = stringResource(Res.string.schedule_consent_required),
            requiredAfter = { deadline -> stringResource(Res.string.schedule_consent_required_after, deadline) },
        ),
    )
}

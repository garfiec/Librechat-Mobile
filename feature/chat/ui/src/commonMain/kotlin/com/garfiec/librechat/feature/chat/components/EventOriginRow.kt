package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.EventOrigin
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.ui.platform.rememberAppLinkOpener
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The event [message] renders as, when an event subscription started its turn; never while it is edited. */
internal fun eventOriginFor(message: Message, isEditing: Boolean): EventOrigin? =
    if (isEditing) null else EventOrigin.of(message)

/**
 * The turn an event subscription started, drawn as the event (upstream `EventOrigin.tsx`): what
 * happened, to which item, who caused it, and folded away the instructions the agent was given.
 * Nothing the event's authors wrote beyond those names is shown: it went to the model as data.
 */
@Composable
internal fun EventOriginRow(
    origin: EventOrigin,
    message: Message,
    fontSizeMultiplier: Float,
    useKatex: Boolean,
    footer: SystemEventFooter,
    modifier: Modifier = Modifier,
) {
    val event = eventLabel(origin)
    val detail = when (origin) {
        is EventOrigin.Item -> listOfNotNull(origin.item.takeUnless { origin.mixed }, origin.actor.takeIf { origin.count == null })
            .joinToString(" · ")
        is EventOrigin.Posted -> origin.kind.orEmpty()
    }
    SystemEventFrame(
        messageId = message.messageId,
        icon = Icons.Default.Notifications,
        label = event,
        detail = detail,
        failed = false,
        footer = footer,
        modifier = modifier,
    ) {
        val item = (origin as? EventOrigin.Item)?.takeUnless { it.mixed }
        val url = item?.url
        if (item != null && url != null) {
            // The item opens in its own app (GitHub, Linear) when installed, else in a browser tab.
            val links = rememberAppLinkOpener()
            Text(
                stringResource(Res.string.event_origin_open, item.item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clickable(role = Role.Button) { links.open(url) },
            )
        }
        val openAutomation = LocalOpenEventAutomation.current
        val automationId = origin.automationId
        if (openAutomation != null && automationId != null) {
            Text(
                stringResource(Res.string.event_origin_automation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clickable(role = Role.Button) { openAutomation(automationId) },
            )
        }
        if (message.text.isNotBlank()) {
            Text(
                stringResource(Res.string.event_origin_instructions),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            SelectionContainer(Modifier.padding(top = 4.dp)) {
                MarkdownContent(text = message.text, fontSizeMultiplier = fontSizeMultiplier, useKatex = useKatex)
            }
        }
    }
}

@Composable
private fun eventLabel(origin: EventOrigin): String = when (origin) {
    is EventOrigin.Posted -> stringResource(Res.string.event_origin_webhook)
    is EventOrigin.Item -> {
        val single = stringResource(
            EVENT_LABELS[origin.type]
                ?: if (origin.pull) Res.string.event_origin_generic else Res.string.event_origin_outside,
        )
        val count = origin.count
        when {
            origin.mixed -> stringResource(Res.string.event_origin_mixed, single)
            count != null -> pluralStringResource(Res.plurals.event_origin_batch, count, count)
            else -> single
        }
    }
}

/** The label of each event type the server's catalog lists (upstream `EventOrigin.tsx` `LABELS`). */
private val EVENT_LABELS: Map<String, StringResource> = mapOf(
    "linear.issue.create" to Res.string.event_origin_issue_created,
    "linear.issue.update" to Res.string.event_origin_issue_updated,
    "linear.comment.create" to Res.string.event_origin_comment,
    "github.pull_request_review.submitted" to Res.string.event_origin_review,
    "github.pull_request_review_comment.created" to Res.string.event_origin_review_comment,
    "github.issue_comment.created" to Res.string.event_origin_comment,
    "github.check_suite.completed" to Res.string.event_origin_checks,
    "github.pull_request.closed" to Res.string.event_origin_closed,
    "github.issues.opened" to Res.string.event_origin_issue_opened,
    "github.issues.reopened" to Res.string.event_origin_issue_reopened,
    "github.issues.commented" to Res.string.event_origin_comment,
)

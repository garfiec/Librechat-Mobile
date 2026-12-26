package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.live_allow
import com.garfiec.librechat.feature.chat.resources.live_ask_title
import com.garfiec.librechat.feature.chat.resources.live_choice_boolean
import com.garfiec.librechat.feature.chat.resources.live_choice_date
import com.garfiec.librechat.feature.chat.resources.live_choice_integer
import com.garfiec.librechat.feature.chat.resources.live_choice_other
import com.garfiec.librechat.feature.chat.resources.live_close
import com.garfiec.librechat.feature.chat.resources.live_made_copy
import com.garfiec.librechat.feature.chat.resources.live_made_own
import com.garfiec.librechat.feature.chat.resources.live_made_someone
import com.garfiec.librechat.feature.chat.resources.live_missing
import com.garfiec.librechat.feature.chat.resources.live_missing_sign_in
import com.garfiec.librechat.feature.chat.resources.live_not_now
import com.garfiec.librechat.feature.chat.resources.live_offer_account
import com.garfiec.librechat.feature.chat.resources.live_offer_new
import com.garfiec.librechat.feature.chat.resources.live_offer_sign_in
import com.garfiec.librechat.feature.chat.resources.live_offer_silent
import com.garfiec.librechat.feature.chat.resources.live_owner_deployment
import com.garfiec.librechat.feature.chat.resources.live_owner_name
import com.garfiec.librechat.feature.chat.resources.live_owner_someone
import com.garfiec.librechat.feature.chat.resources.live_owner_viewer
import com.garfiec.librechat.feature.chat.resources.live_page_chooses
import com.garfiec.librechat.feature.chat.resources.live_person_unknown
import com.garfiec.librechat.feature.chat.resources.live_person_you
import com.garfiec.librechat.feature.chat.resources.live_reads_as_you
import com.garfiec.librechat.feature.chat.resources.live_review_title
import com.garfiec.librechat.feature.chat.resources.live_row_inside
import com.garfiec.librechat.feature.chat.resources.live_row_maker
import com.garfiec.librechat.feature.chat.resources.live_row_page
import com.garfiec.librechat.feature.chat.resources.live_row_published
import com.garfiec.librechat.feature.chat.resources.live_row_publisher
import com.garfiec.librechat.feature.chat.resources.live_save
import com.garfiec.librechat.feature.chat.resources.live_scroll_more
import com.garfiec.librechat.feature.chat.resources.live_servers_see
import com.garfiec.librechat.feature.chat.resources.live_trouble_changed
import com.garfiec.librechat.feature.chat.resources.live_trouble_off
import com.garfiec.librechat.feature.chat.resources.live_trouble_save
import com.garfiec.librechat.feature.chat.resources.live_trouble_withdraw
import com.garfiec.librechat.feature.chat.resources.live_withdraw
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** So that a tap meant for the page below doesn't allow anything. */
private const val ARM_MS = 1_000L

/**
 * Asks the user whether the page of an artifact may read data as them, or shows them what they have
 * allowed. It has everything that the server will do, and is the app's own, above the page: nothing
 * of it may be drawn by the page.
 */
@Composable
fun LiveConsentSheet(state: LiveConsentUi, actions: LiveDataActions) {
    AdaptiveModalBottomSheet(
        onDismissRequest = { if (!state.busy) actions.onDismiss(state.reader) },
        interceptDismiss = state.busy,
        skipPartiallyExpanded = true,
    ) {
        LiveConsentSheetContent(state, actions, Modifier.weight(1f, fill = false))
    }
}

/** The sheet's body, apart from the sheet so previews can render it. */
@Composable
fun LiveConsentSheetContent(state: LiveConsentUi, actions: LiveDataActions, modifier: Modifier = Modifier) {
    val question = state.question
    val stamp = question?.stamp
    // Each question is looked at anew, also one that takes the place of another.
    var chosen by rememberSaveable(stamp) {
        mutableStateOf(question?.offers.orEmpty().filter { it.isSuggested }.map { it.name })
    }
    val scroll = rememberScrollState()
    Column(modifier) {
        Text(
            text = stringResource(if (state.isAsked) Res.string.live_ask_title else Res.string.live_review_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
        )
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.trouble?.let { Trouble(it) }
            if (question == null) {
                if (state.trouble == null) LoadingIndicator(Modifier.fillMaxWidth().padding(24.dp))
            } else {
                Makers(question)
                question.offers.forEach { offer ->
                    OfferCard(
                        offer = offer,
                        checked = offer.name in chosen,
                        enabled = !state.busy,
                        onCheckedChange = { chosen = if (it) chosen + offer.name else chosen - offer.name },
                    )
                }
                if (question.missing.isNotEmpty()) Missing(question.missing)
                if (question.offers.isNotEmpty()) {
                    if (question.readsAsUser) Note(stringResource(Res.string.live_reads_as_you))
                    Note(stringResource(Res.string.live_servers_see))
                }
            }
        }
        if (scroll.canScrollForward) {
            Text(
                text = stringResource(Res.string.live_scroll_more),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        Buttons(state, actions, chosen, isArmed = rememberArmed(stamp))
    }
}

/** Whether Allow can be used: only after the question was in front for a moment, and again after anything covered it. */
@Composable
private fun rememberArmed(stamp: String?): Boolean {
    val isInFront = LocalWindowInfo.current.isWindowFocused
    var isArmed by remember(stamp, isInFront) { mutableStateOf(false) }
    LaunchedEffect(stamp, isInFront) {
        if (stamp == null || !isInFront) return@LaunchedEffect
        delay(ARM_MS)
        isArmed = true
    }
    return isArmed
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(state: LiveConsentUi, actions: LiveDataActions, chosen: List<String>, isArmed: Boolean) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (!state.isAsked) {
            AdaptiveTextButton(onClick = { actions.onWithdraw(state.reader) }, enabled = !state.busy) {
                Text(stringResource(Res.string.live_withdraw), color = MaterialTheme.colorScheme.error)
            }
        }
        AdaptiveOutlinedButton(onClick = { actions.onDismiss(state.reader) }, enabled = !state.busy) {
            Text(stringResource(if (state.isAsked) Res.string.live_not_now else Res.string.live_close))
        }
        if (!state.question?.offers.isNullOrEmpty()) {
            AdaptiveButton(
                onClick = { actions.onAllow(state.reader, chosen) },
                enabled = isArmed && !(state.isAsked && chosen.isEmpty()),
                loading = state.busy,
            ) {
                Text(stringResource(if (state.isAsked) Res.string.live_allow else Res.string.live_save))
            }
        }
    }
}

@Composable
private fun Trouble(trouble: LiveTrouble) {
    val text = when (trouble) {
        LiveTrouble.CHANGED -> Res.string.live_trouble_changed
        LiveTrouble.SAVE_FAILED -> Res.string.live_trouble_save
        LiveTrouble.SWITCHED_OFF -> Res.string.live_trouble_off
        LiveTrouble.WITHDRAW_FAILED -> Res.string.live_trouble_withdraw
    }
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = if (trouble == LiveTrouble.CHANGED) statusColors().warning else MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/**
 * Who is behind the page. Whoever published it last has written what it does. Title and names stand
 * by themselves, because inside a sentence they could pretend to be the rest of it.
 */
@Composable
private fun Makers(question: LiveQuestionUi) {
    val made = when (question.made) {
        LiveMaker.OWN -> Res.string.live_made_own
        LiveMaker.OWN_COPY -> Res.string.live_made_copy
        LiveMaker.SOMEONE -> Res.string.live_made_someone
    }
    val untitled = stringResource(Res.string.exhibit_untitled)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note(stringResource(made))
        MakerRow(stringResource(Res.string.live_row_page), question.page ?: untitled)
        if (question.isInside) MakerRow(stringResource(Res.string.live_row_inside), question.outer ?: untitled)
        MakerRow(stringResource(Res.string.live_row_maker), question.maker.label())
        question.publisher?.let { MakerRow(stringResource(Res.string.live_row_publisher), it.label()) }
        MakerRow(stringResource(Res.string.live_row_published), rememberAbsoluteDate(question.publishedAt))
    }
}

@Composable
private fun LivePersonUi.label(): String = when {
    isYou -> stringResource(Res.string.live_person_you)
    else -> name ?: stringResource(Res.string.live_person_unknown)
}

/** The value goes below its label where both don't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MakerRow(label: String, value: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Note(label)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OfferCard(offer: LiveOfferUi, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    AdaptiveCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AdaptiveCheckbox(checked = checked, onCheckedChange = null, enabled = enabled)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${offer.server} · ${offer.tool}",
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        fontWeight = FontWeight.Medium,
                    )
                    if (offer.isNew) {
                        Text(
                            stringResource(Res.string.live_offer_new),
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColors().info,
                        )
                    }
                    OfferAbout(offer)
                }
            }
            offer.fixed.forEach { value -> Entry(value.name) { Code(value.text) } }
            if (offer.chosen.isNotEmpty()) {
                Note(stringResource(Res.string.live_page_chooses))
                offer.chosen.forEach { choice -> Entry(choice.name) { Choice(choice) } }
            }
        }
    }
}

@Composable
private fun OfferAbout(offer: LiveOfferUi) {
    val owner = when (offer.owner) {
        LiveOwner.DEPLOYMENT -> Res.string.live_owner_deployment
        LiveOwner.VIEWER -> Res.string.live_owner_viewer
        LiveOwner.SOMEONE -> Res.string.live_owner_someone
    }
    Note(stringResource(owner))
    if (offer.isShared) Note(stringResource(Res.string.live_offer_account))
    offer.ownerName?.let { Note(stringResource(Res.string.live_owner_name, it)) }
    if (offer.getsSignIn) Note(stringResource(Res.string.live_offer_sign_in))
    if (offer.isSilent) {
        Text(
            stringResource(Res.string.live_offer_silent),
            style = MaterialTheme.typography.bodySmall,
            color = statusColors().warning,
        )
    }
}

@Composable
private fun Entry(name: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note(name)
        content()
    }
}

/** A box of its own for each value, so none can imitate another. Never shortened. */
@Composable
private fun Code(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(choice: LiveChoiceUi) {
    when (choice.kind) {
        LiveChoice.ONE_OF -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choice.values.forEach { Code(it) }
        }
        LiveChoice.YES_NO -> Note(stringResource(Res.string.live_choice_boolean))
        LiveChoice.DAY -> Note(stringResource(Res.string.live_choice_date, choice.min, choice.max))
        LiveChoice.NUMBER -> Note(stringResource(Res.string.live_choice_integer, choice.min, choice.max))
        LiveChoice.OTHER -> Note(stringResource(Res.string.live_choice_other))
    }
}

@Composable
private fun Missing(missing: List<LiveMissingUi>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Note(stringResource(Res.string.live_missing))
        missing.forEach {
            Note("• " + if (it.needsSignIn) stringResource(Res.string.live_missing_sign_in, it.server) else it.server)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

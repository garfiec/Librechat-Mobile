package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.AskUserQuestionLimits
import com.garfiec.librechat.core.model.AskUserQuestionOption
import com.garfiec.librechat.core.model.AskUserQuestionRequest
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.rememberDraftField
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.util.AskAnswerDraft
import com.garfiec.librechat.feature.chat.util.askFreeTextBudget
import com.garfiec.librechat.feature.chat.util.composeAskAnswer
import com.garfiec.librechat.feature.chat.util.nextBlankQuestionIndex
import org.jetbrains.compose.resources.stringResource

/** One question as the panel shows it: a batch item, or a single-question pause. */
@Immutable
data class AskPanelQuestion(
    /** The batch item's id, or the action id for a single question — the key its draft lives under. */
    val id: String,
    val header: String?,
    val question: String,
    val description: String?,
    val options: List<AskUserQuestionOption>,
    val multiSelect: Boolean,
)

@Immutable
data class AskPanelModel(
    val questions: List<AskPanelQuestion>,
    /**
     * Whether the pause resolves through the batched `answers` map. `questions` — not `question` —
     * selects the resume channel: upstream keeps `question` populated with the first item as a
     * display fallback even on a batch, so branching on it would submit a body the route rejects.
     */
    val isBatch: Boolean,
)

fun PendingAction.toAskPanelModel(): AskPanelModel? {
    if (!isAskUserQuestion) return null
    val payload = payload ?: return null
    // The batch is bounded server-side and a batch outside 1..MAX_QUESTIONS is rejected as
    // invalid, so render at most that many — and drop items with no usable id, which cannot be
    // answered at all.
    val batch = payload.questions
        ?.filter { it.isAnswerable }
        ?.take(AskUserQuestionLimits.MAX_QUESTIONS)
        .orEmpty()
    if (batch.isNotEmpty()) {
        return AskPanelModel(
            questions = batch.map {
                AskPanelQuestion(it.id, it.header, it.question, it.description, it.options, it.multiSelect)
            },
            isBatch = true,
        )
    }
    val single = payload.question ?: AskUserQuestionRequest()
    val id = actionId?.takeIf { it.isNotEmpty() } ?: return null
    return AskPanelModel(
        questions = listOf(
            AskPanelQuestion(id, null, single.question, single.description, single.options, single.multiSelect),
        ),
        isBatch = false,
    )
}

/**
 * A run paused on `ask_user_question` (v0.8.8 HITL), shown in the composer's place until it
 * resolves, one question at a time.
 *
 * Docked rather than in the thread so the user never has to scroll to find it, and in place of
 * the composer rather than above it because the run is waiting on this answer — a second input
 * beside it only competes with it.
 *
 * Two layouts, split at the same width as the comparison panes:
 * - **Compact** (phones, a folded foldable): the question heads the card with a `‹ ● ━ ○ ›`
 *   page-dot pager, options are numbered rows, and a pick or a per-question Skip moves straight
 *   on — the answer that fills the last blank question submits the batch.
 * - **Wide** (tablets, unfolded): one tab per question with explicit Back / Next / Send, and the
 *   question body pages on a horizontal swipe.
 *
 * Both collapse to a single line so the reply above can be read.
 *
 * The submit is all-or-nothing because the server's is: `resolveAskUserQuestionResume` requires
 * an answers map covering EVERY id in the payload and rejects both a partial map and an unknown
 * id. Nothing goes up until every question has an answer (a skipped one carries the declined
 * sentinel), and a purely local dismiss would leave the run paused until it expires.
 *
 * Every piece of editor state is hoisted ([drafts], [activeQuestionId], [collapsed], owned by
 * `PendingActionDelegate`), so it survives the layout switching on a fold or rotation.
 */
@Composable
fun AskUserQuestionPanel(
    pendingAction: PendingAction,
    isResolving: Boolean,
    drafts: Map<String, AskAnswerDraft>,
    activeQuestionId: String?,
    collapsed: Boolean,
    onDraftChange: (String, AskAnswerDraft) -> Unit,
    /** An option row's tap, with the selection after it; whether it moves the panel on is the delegate's call. */
    onPickOption: (String, AskAnswerDraft, PausePanelAutoAdvance) -> Unit,
    onSelectQuestion: (String) -> Unit,
    onCollapsedChange: (Boolean) -> Unit,
    /** Drops a move a pick scheduled; called when the layout it was picked in leaves the screen. */
    onCancelAutoAdvance: () -> Unit,
    onSubmitAnswer: (String) -> Unit,
    onSubmitAnswers: (Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Aborts the paused run. The panel takes the composer's place, and the composer's Stop is the
     * only other way out of a pause — without this, one the client cannot resolve at all (a
     * fingerprint 403 fails every answer and Skip alike) strands the user until it expires.
     */
    onStop: (() -> Unit)? = null,
    /**
     * A resume has already failed. Stop is offered only then: until an answer or Skip has been
     * tried, it only takes room from the question.
     */
    resumeFailed: Boolean = false,
) {
    val model = remember(pendingAction) { pendingAction.toAskPanelModel() } ?: return
    val questions = model.questions
    val answers = questions.associate { item ->
        item.id to composeAskAnswer(item.options, drafts[item.id] ?: AskAnswerDraft())
    }
    val activeIndex = pausePanelActiveIndex(questions.map { it.id }, activeQuestionId)

    val submit: (Map<String, String>) -> Unit = { filled ->
        if (model.isBatch) onSubmitAnswers(filled) else onSubmitAnswer(filled.getValue(questions.first().id))
    }
    val state = AskPanelState(
        questions = questions,
        drafts = drafts,
        answers = answers,
        activeIndex = activeIndex,
        isResolving = isResolving,
        collapsed = collapsed,
    )
    val stop = onStop?.takeIf { resumeFailed }
    val actions = AskPanelActions(
        onDraftChange = onDraftChange,
        onPick = onPickOption,
        onSelect = { index -> onSelectQuestion(questions[index].id) },
        onCollapsedChange = onCollapsedChange,
        onStop = stop,
        submit = submit,
        skipAll = { submit(questions.associate { it.id to ASK_USER_DECLINED_ANSWER }) },
        advanceOrSubmit = { fromIndex, filled ->
            val next = nextBlankQuestionIndex(questions.map { it.id }, filled, fromIndex)
            if (next == null) submit(filled) else onSelectQuestion(questions[next].id)
        },
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Cap the question body so a long description or option list can't push the card off
        // screen; the header and the action row stay pinned around it.
        val bodyMaxHeight = if (maxHeight == Dp.Infinity) FALLBACK_BODY_MAX_HEIGHT else maxHeight * BODY_HEIGHT_FRACTION
        val isWide = maxWidth >= PAUSE_PANEL_WIDE_MIN_WIDTH
        val cancelAutoAdvance by rememberUpdatedState(onCancelAutoAdvance)
        // A scheduled move belongs to the layout it was picked in: a fold or rotation inside the
        // beat drops it rather than letting a compact pick submit under the wide layout.
        DisposableEffect(isWide) { onDispose { cancelAutoAdvance() } }
        AdaptiveCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        ) {
            if (isWide) {
                WideAskLayout(state = state, actions = actions, bodyMaxHeight = bodyMaxHeight)
            } else {
                CompactAskLayout(state = state, actions = actions, bodyMaxHeight = bodyMaxHeight)
            }
        }
    }
}

@Immutable
private data class AskPanelState(
    val questions: List<AskPanelQuestion>,
    val drafts: Map<String, AskAnswerDraft>,
    val answers: Map<String, String>,
    val activeIndex: Int,
    val isResolving: Boolean,
    val collapsed: Boolean,
) {
    val active: AskPanelQuestion get() = questions[activeIndex]
    val activeDraft: AskAnswerDraft get() = drafts[active.id] ?: AskAnswerDraft()
    val isLast: Boolean get() = activeIndex == questions.lastIndex
    val answeredCount: Int get() = answers.values.count { it.isNotBlank() }
    val allAnswered: Boolean get() = answeredCount == questions.size
    fun isAnswered(id: String): Boolean = answers[id].orEmpty().isNotBlank()
}

private class AskPanelActions(
    val onDraftChange: (String, AskAnswerDraft) -> Unit,
    val onPick: (String, AskAnswerDraft, PausePanelAutoAdvance) -> Unit,
    val onSelect: (Int) -> Unit,
    val onCollapsedChange: (Boolean) -> Unit,
    val onStop: (() -> Unit)?,
    val submit: (Map<String, String>) -> Unit,
    val skipAll: () -> Unit,
    val advanceOrSubmit: (fromIndex: Int, filled: Map<String, String>) -> Unit,
)

// ── compact (phone) ───────────────────────────────────────────────────────

@Composable
private fun CompactAskLayout(
    state: AskPanelState,
    actions: AskPanelActions,
    bodyMaxHeight: Dp,
) {
    val active = state.active
    val draft = state.activeDraft
    // A question too long for the header's cap shrinks there to a one-line summary and is shown in
    // full at the top of the body, so all of it reads in the one scroll region with the options.
    val titleMaxHeight = bodyMaxHeight * HEADER_TO_BODY_HEIGHT_RATIO
    var titleCut by remember(active.id, titleMaxHeight) { mutableStateOf(false) }

    Box {
        Column(
            modifier = Modifier
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)
                .animateContentSize(),
        ) {
            PausePanelCompactHeader(
                title = active.question,
                collapsed = state.collapsed,
                expandedTitleMaxLines = if (titleCut) 1 else Int.MAX_VALUE,
                expandedTitleMaxHeight = titleMaxHeight,
                onTitleOverflow = { titleCut = it },
                pager = if (state.questions.size > 1) {
                    {
                        PausePanelPager(
                            index = state.activeIndex,
                            count = state.questions.size,
                            done = state.questions.map { state.isAnswered(it.id) },
                            enabled = !state.collapsed,
                            onSelect = actions.onSelect,
                            previousLabel = stringResource(Res.string.cd_previous_ask_user_question),
                            nextLabel = stringResource(Res.string.cd_next_ask_user_question),
                        )
                    }
                } else {
                    null
                },
                toggle = { CollapseToggle(collapsed = state.collapsed, onCollapsedChange = actions.onCollapsedChange) },
            )

            if (state.collapsed) return@Column

            key(active.id) {
                // Weighted, so it is measured after the header and the answer row and gets only the
                // height they leave: in a short window the options scroll, the header stays on screen.
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 12.dp)
                        .heightIn(max = bodyMaxHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (titleCut) {
                        Text(
                            text = active.question,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    active.description?.takeIf { it.isNotBlank() }?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    if (active.multiSelect && active.options.isNotEmpty()) {
                        Text(
                            text = stringResource(Res.string.ask_user_question_multi_select_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Column(modifier = if (active.multiSelect) Modifier else Modifier.selectableGroup()) {
                        active.options.forEachIndexed { index, option ->
                            val isSelected = option.value in draft.selectedOptions
                            CompactOptionRow(
                                number = index + 1,
                                label = option.label.ifBlank { option.value },
                                selected = isSelected,
                                multiSelect = active.multiSelect,
                                enabled = !state.isResolving,
                                onClick = {
                                    val next = toggledSelection(draft.selectedOptions, option.value, active.multiSelect)
                                    actions.onPick(
                                        active.id,
                                        draft.copy(selectedOptions = next, skipped = false),
                                        PausePanelAutoAdvance.AdvanceOrSubmit,
                                    )
                                },
                            )
                            AdaptiveDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }

            CompactFreeTextRow(state = state, actions = actions)
        }
        if (state.collapsed) ExpandCollapsedOverlay(onExpand = { actions.onCollapsedChange(false) })
    }
}

@Composable
private fun CompactOptionRow(
    number: Int,
    label: String,
    selected: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val rowModifier = if (multiSelect) {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
    } else {
        Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Inset from the dividers, rounded, and padded inside so the press/hover highlight
            // reads as a pill around the option rather than a slab flush to the card's edges.
            .padding(vertical = 2.dp)
            .clip(MaterialTheme.shapes.medium)
            .then(rowModifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NumberBadge(selected = selected) {
            if (selected && multiSelect) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
            } else {
                Text(text = number.toString(), style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun NumberBadge(selected: Boolean, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.primary else colors.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (selected) colors.onPrimary else colors.onSurfaceVariant,
        ) {
            content()
        }
    }
}

/**
 * The "Something else" row and the one action the compact card offers: Skip while the question
 * is blank, then Next — or Send once every question has an answer. The action moves onto a line of
 * its own, end-aligned, before it would squeeze the field below [FREE_TEXT_MIN_WIDTH].
 */
@Composable
private fun CompactFreeTextRow(state: AskPanelState, actions: AskPanelActions) {
    val active = state.active
    val draft = state.activeDraft
    val answered = state.isAnswered(active.id)
    val proceed = { actions.advanceOrSubmit(state.activeIndex, state.answers) }

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, top = 8.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .widthIn(min = FREE_TEXT_MIN_WIDTH)
                .align(Alignment.CenterVertically),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactFreeTextField(state = state, actions = actions, onDone = { if (answered) proceed() })
        }
        Row(modifier = Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
            if (state.isResolving) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
            }
            actions.onStop?.let { StopRunButton(onStop = it) }
            when {
                !answered -> AdaptiveOutlinedButton(
                    onClick = {
                        actions.onDraftChange(active.id, AskAnswerDraft(skipped = true))
                        actions.advanceOrSubmit(
                            state.activeIndex,
                            state.answers + (active.id to ASK_USER_DECLINED_ANSWER),
                        )
                    },
                    enabled = !state.isResolving,
                ) {
                    Text(stringResource(Res.string.ask_user_question_skip))
                }
                state.allAnswered -> AdaptiveButton(onClick = proceed, enabled = !state.isResolving) {
                    Text(stringResource(Res.string.ask_user_question_send))
                }
                else -> AdaptiveButton(onClick = proceed, enabled = !state.isResolving) {
                    Text(stringResource(Res.string.ask_user_question_next))
                }
            }
        }
    }
}

/** The pencil badge and the free-text field beside it, with its hint while empty. */
@Composable
private fun RowScope.CompactFreeTextField(state: AskPanelState, actions: AskPanelActions, onDone: () -> Unit) {
    val active = state.active
    val draft = state.activeDraft
    NumberBadge(selected = false) {
        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
    }
    Spacer(modifier = Modifier.width(16.dp))
    Box(modifier = Modifier.weight(1f)) {
        val colors = MaterialTheme.colorScheme
        val field = rememberDraftField(draft.freeText, resetKey = active.id)
        BasicTextField(
            value = field.value,
            onValueChange = { typed ->
                field.onValueChange(typed.cappedTo(askFreeTextBudget(active.options, draft.selectedOptions))) {
                    actions.onDraftChange(active.id, draft.copy(freeText = it, skipped = false))
                }
            },
            enabled = !state.isResolving,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth(),
        )
        if (field.value.text.isEmpty()) {
            Text(
                text = stringResource(
                    when {
                        draft.skipped -> Res.string.ask_user_question_skipped
                        active.options.isEmpty() -> Res.string.ask_user_question_answer_hint
                        else -> Res.string.ask_user_question_other_hint
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ── wide (tablet) ─────────────────────────────────────────────────────────

@Composable
private fun WideAskLayout(
    state: AskPanelState,
    actions: AskPanelActions,
    bodyMaxHeight: Dp,
) {
    val questions = state.questions
    val active = state.active
    val isTabbed = questions.size > 1

    Box {
        Column(
            modifier = Modifier
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isTabbed) {
                    AskQuestionTabs(
                        questions = questions,
                        activeIndex = state.activeIndex,
                        isAnswered = state::isAnswered,
                        onSelect = actions.onSelect,
                        enabled = !state.collapsed,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Icon(Icons.Default.HelpOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = active.question,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = if (state.collapsed) 1 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = bodyMaxHeight * HEADER_TO_BODY_HEIGHT_RATIO)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                CollapseToggle(collapsed = state.collapsed, onCollapsedChange = actions.onCollapsedChange)
            }

            if (state.collapsed) return@Column

            Column(modifier = Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // A new pause is a new pager, opening on its own active item.
                key(questions) {
                    PausePanelSwipeArea(
                        index = state.activeIndex,
                        count = questions.size,
                        enabled = isTabbed && !state.isResolving,
                        onSelect = actions.onSelect,
                    ) { page, swipeHandle ->
                        val item = questions[page]
                        AskQuestionBody(
                            optionsModifier = swipeHandle,
                            modifier = Modifier
                                .heightIn(max = bodyMaxHeight)
                                .verticalScroll(rememberScrollState()),
                            item = item,
                            showQuestion = isTabbed,
                            draft = state.drafts[item.id] ?: AskAnswerDraft(),
                            isResolving = state.isResolving,
                            onDraftChange = { draft -> actions.onDraftChange(item.id, draft) },
                            onPick = { draft -> actions.onPick(item.id, draft, PausePanelAutoAdvance.NextTab) },
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(modifier = Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                        actions.onStop?.let { StopRunButton(onStop = it) }
                        AdaptiveTextButton(onClick = actions.skipAll, enabled = !state.isResolving) {
                            Text(
                                stringResource(
                                    if (isTabbed) Res.string.ask_user_question_skip_all else Res.string.ask_user_question_skip,
                                ),
                            )
                        }
                    }
                    // A weighted flow item breaks on its minimum width; IntrinsicSize.Max makes that
                    // the group's natural width, so it drops to its own line whole rather than squeeze.
                    WideAskEndActions(
                        state = state,
                        actions = actions,
                        modifier = Modifier
                            .weight(1f)
                            .width(IntrinsicSize.Max)
                            .align(Alignment.CenterVertically),
                    )
                }
            }
        }
        if (state.collapsed) ExpandCollapsedOverlay(onExpand = { actions.onCollapsedChange(false) })
    }
}

/** The wide row's end: Back, then Next or Send. */
@Composable
private fun WideAskEndActions(
    state: AskPanelState,
    actions: AskPanelActions,
    modifier: Modifier = Modifier,
) {
    val questions = state.questions
    val isTabbed = questions.size > 1
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.isResolving) {
            AdaptiveCircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        if (state.activeIndex > 0) {
            AdaptiveTextButton(
                onClick = { actions.onSelect(state.activeIndex - 1) },
                enabled = !state.isResolving,
            ) {
                Text(stringResource(Res.string.ask_user_question_back))
            }
        }
        if (!state.isLast) {
            AdaptiveButton(
                onClick = { actions.onSelect(state.activeIndex + 1) },
                enabled = !state.isResolving,
            ) {
                Text(stringResource(Res.string.ask_user_question_next))
            }
        } else {
            AdaptiveButton(
                onClick = { actions.submit(state.answers) },
                enabled = !state.isResolving && state.allAnswered,
            ) {
                Text(
                    if (isTabbed) {
                        stringResource(
                            Res.string.ask_user_question_send_progress,
                            state.answeredCount,
                            questions.size,
                        )
                    } else {
                        stringResource(Res.string.ask_user_question_send)
                    },
                )
            }
        }
    }
}

@Composable
private fun AskQuestionTabs(
    questions: List<AskPanelQuestion>,
    activeIndex: Int,
    isAnswered: (String) -> Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    PausePanelTabs(
        labels = questions.mapIndexed { index, item ->
            item.header?.takeIf { it.isNotBlank() }
                ?: stringResource(Res.string.ask_user_question_tab_fallback, index + 1)
        },
        done = questions.map { isAnswered(it.id) },
        activeIndex = activeIndex,
        onSelect = onSelect,
        doneLabel = stringResource(Res.string.cd_ask_user_question_answered),
        modifier = modifier,
        enabled = enabled,
    )
}

/** One question: prompt, description, numbered option rows and the free-text box. */
@Composable
private fun AskQuestionBody(
    item: AskPanelQuestion,
    showQuestion: Boolean,
    draft: AskAnswerDraft,
    isResolving: Boolean,
    onDraftChange: (AskAnswerDraft) -> Unit,
    /** An option row's tap, with the selection after it. */
    onPick: (AskAnswerDraft) -> Unit,
    modifier: Modifier = Modifier,
    optionsModifier: Modifier = Modifier,
) {
    val selected = draft.selectedOptions
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showQuestion && item.question.isNotBlank()) {
            Text(text = item.question, style = MaterialTheme.typography.bodyLarge)
        }
        item.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (item.options.isNotEmpty()) {
            if (item.multiSelect) {
                Text(
                    text = stringResource(Res.string.ask_user_question_multi_select_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(modifier = if (item.multiSelect) optionsModifier else optionsModifier.selectableGroup()) {
                item.options.forEachIndexed { index, option ->
                    val isSelected = option.value in selected
                    val onToggle = {
                        val next = toggledSelection(selected, option.value, item.multiSelect)
                        onPick(draft.copy(selectedOptions = next, skipped = false))
                    }
                    val rowModifier = if (item.multiSelect) {
                        Modifier.toggleable(
                            value = isSelected,
                            enabled = !isResolving,
                            role = Role.Checkbox,
                            onValueChange = { onToggle() },
                        )
                    } else {
                        Modifier.selectable(
                            selected = isSelected,
                            enabled = !isResolving,
                            role = Role.RadioButton,
                            onClick = onToggle,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .then(rowModifier)
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.multiSelect) {
                            AdaptiveCheckbox(checked = isSelected, onCheckedChange = null, enabled = !isResolving)
                        } else {
                            AdaptiveRadioButton(selected = isSelected, onClick = null, enabled = !isResolving)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "${index + 1}. ${option.label.ifBlank { option.value }}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        val field = rememberDraftField(draft.freeText, resetKey = item.id)
        AdaptiveOutlinedTextField(
            value = field.value,
            onValueChange = { typed ->
                field.onValueChange(typed.cappedTo(askFreeTextBudget(item.options, selected))) {
                    onDraftChange(draft.copy(freeText = it, skipped = false))
                }
            },
            enabled = !isResolving,
            modifier = Modifier.fillMaxWidth(),
            label = {
                Text(
                    stringResource(
                        if (item.options.isEmpty()) {
                            Res.string.ask_user_question_answer_hint
                        } else {
                            Res.string.ask_user_question_other_hint
                        },
                    ),
                )
            },
            maxLines = 4,
        )
    }
}

@Composable
private fun BoxScope.ExpandCollapsedOverlay(onExpand: () -> Unit) {
    PausePanelExpandOverlay(restoreLabel = stringResource(Res.string.cd_restore_ask_user_question), onExpand = onExpand)
}

private fun toggledSelection(selected: List<String>, value: String, multiSelect: Boolean): List<String> = when {
    !multiSelect -> if (value in selected) emptyList() else listOf(value)
    value in selected -> selected - value
    else -> selected + value
}

/**
 * Shown only once a resume has failed. Left enabled while a retry is in flight: aborting then is
 * legitimate, and Stop guards its own re-entry.
 */
@Composable
private fun StopRunButton(onStop: () -> Unit) {
    AdaptiveIconButton(onClick = onStop) {
        Icon(
            imageVector = Icons.Default.Stop,
            contentDescription = stringResource(Res.string.cd_stop_generation),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun CollapseToggle(collapsed: Boolean, onCollapsedChange: (Boolean) -> Unit) {
    PausePanelCollapseToggle(
        collapsed = collapsed,
        onCollapsedChange = onCollapsedChange,
        minimizeLabel = stringResource(Res.string.cd_minimize_ask_user_question),
        restoreLabel = stringResource(Res.string.cd_restore_ask_user_question),
    )
}

/**
 * The one-line stand-in the thread keeps for a docked question pause, so the reply still reads
 * as waiting on the user.
 */
@Composable
fun AskUserQuestionWaitingMarker(modifier: Modifier = Modifier) {
    PausePanelWaitingMarker(
        text = stringResource(Res.string.ask_user_question_waiting_marker),
        icon = Icons.Default.HelpOutline,
        modifier = modifier,
    )
}

private const val BODY_HEIGHT_FRACTION = 0.45f

/**
 * The header question's cap, relative to the body's. Upstream allows a 2000-character question,
 * and the Column measures the answer controls into whatever height the header leaves — unbounded,
 * a long one squashes them to nothing.
 */
private const val HEADER_TO_BODY_HEIGHT_RATIO = 0.5f
private val FALLBACK_BODY_MAX_HEIGHT = 320.dp

/** The narrowest the compact free-text field gets before its action moves to a line of its own. */
private val FREE_TEXT_MIN_WIDTH = 160.dp

/** This edit with its text cut to [budget] characters, the caret kept inside it. */
private fun TextFieldValue.cappedTo(budget: Int): TextFieldValue =
    if (text.length <= budget) this else TextFieldValue(text.take(budget), selection, composition = null)

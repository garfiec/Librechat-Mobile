package com.garfiec.librechat.core.ui.grant

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How one kind of run grant is read and written; `id` is the sheet's subject. */
class RunGrantSource(
    val read: suspend (id: String) -> Result<ScheduleMcpConsentView>,
    val confirm: suspend (RunGrantSheetState, ScheduleAuthorization) -> Result<Unit>,
    val revoke: suspend (id: String, revision: String) -> Result<Unit>,
    /** After every write, refused ones included: whatever shows the grant's state re-reads it. */
    val onWritten: suspend () -> Unit,
)

/**
 * Drives [RunGrantSheet] for a ViewModel that keeps the sheet in its own state: [sheet] reads it and
 * [setSheet] stores it, both on the main thread.
 */
class RunGrantController(
    private val scope: CoroutineScope,
    private val source: RunGrantSource,
    private val sheet: () -> RunGrantSheetState?,
    private val setSheet: (RunGrantSheetState?) -> Unit,
) {
    val actions = RunGrantActions(
        onDismiss = { setSheet(null) },
        onHoursChange = { text -> updateOpen { it.copy(hoursText = text) } },
        onChoiceChange = { choice -> updateOpen { it.copy(choice = choice) } },
        onConfirm = ::confirm,
        onRevoke = ::revoke,
        onReload = { sheet()?.let { load(it.subjectId, keepMessage = false) } },
    )

    fun open(state: RunGrantSheetState) {
        setSheet(state)
        load(state.subjectId, keepMessage = false)
    }

    private fun confirm() {
        val open = sheet() ?: return
        val view = open.view ?: return
        val offer = view.offer ?: return
        val hours = open.validHours ?: return
        if (!open.canSubmitConfirm) return
        val base = ScheduleAuthorization(
            offerDigest = offer.digest,
            workspaceDigest = offer.workspaceDigest,
            expectedRevision = view.revision,
            lifetimeHours = hours,
            allow = emptyMap(),
        )
        write(open.subjectId, ConsentMessage.CONFIRMED) { source.confirm(open, open.choice?.applyTo(base) ?: base) }
    }

    private fun revoke() {
        val open = sheet() ?: return
        val revision = open.view?.revision ?: return
        if (!open.showsRevoke || open.isWriting) return
        write(open.subjectId, ConsentMessage.REVOKED) { source.revoke(open.subjectId, revision) }
    }

    private fun write(subjectId: String, success: ConsentMessage, block: suspend () -> Result<Unit>) {
        update(subjectId) { it.copy(isWriting = true, message = null) }
        scope.launch {
            val message = if (block() is Result.Success) success else ConsentMessage.FAILED
            update(subjectId) { it.copy(isWriting = false, message = message) }
            // Re-read either way: a refused write (a stale revision, a changed binding) leaves the
            // server's view authoritative, and a successful one moves its state and deadline.
            load(subjectId, keepMessage = true)
            source.onWritten()
        }
    }

    private fun load(subjectId: String, keepMessage: Boolean) {
        update(subjectId) { it.copy(isLoading = true, loadFailed = false, message = if (keepMessage) it.message else null) }
        scope.launch {
            val result = source.read(subjectId)
            update(subjectId) {
                when (result) {
                    // The ticks start again from each read: after a write the stored grant is what moved.
                    is Result.Success -> it.copy(
                        view = result.data,
                        choice = if (it.grantChoices) GrantChoice.from(result.data, it.startsEmpty) else null,
                        isLoading = false,
                    )
                    is Result.Error -> it.copy(isLoading = false, loadFailed = it.view == null)
                    is Result.Loading -> it
                }
            }
        }
    }

    private fun updateOpen(transform: (RunGrantSheetState) -> RunGrantSheetState) {
        sheet()?.let { setSheet(transform(it)) }
    }

    /** Only while the sheet for [subjectId] is the one open, so a late answer can't land in another. */
    private fun update(subjectId: String, transform: (RunGrantSheetState) -> RunGrantSheetState) {
        sheet()?.takeIf { it.subjectId == subjectId }?.let { setSheet(transform(it)) }
    }
}

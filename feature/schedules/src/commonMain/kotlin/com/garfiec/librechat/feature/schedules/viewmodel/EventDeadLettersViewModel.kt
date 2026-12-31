package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.model.events.EventDeadLetter
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The deliveries that failed every retry, newest first, to run again or dismiss. */
class EventDeadLettersViewModel(
    private val repository: EventSetupRepository,
    private val agentRepository: AgentRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EventDeadLettersUiState())
    val uiState: StateFlow<EventDeadLettersUiState> = _uiState.asStateFlow()

    private val loading = Mutex()

    /** Reads as many again as are shown. */
    fun refresh() = read(PAGE)

    fun loadMore() = read(_uiState.value.letters.size + PAGE)

    fun repeat(letter: EventDeadLetter) = act(letter, Kind.LETTER_REPEATED) { repository.requeueLetter(letter.id) }

    fun dismiss(letter: EventDeadLetter) = act(letter, Kind.LETTER_DISMISSED) { repository.dismissLetter(letter.id) }

    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    private fun read(wanted: Int) {
        if (loading.isLocked) return
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch { load(wanted) }
    }

    private fun act(letter: EventDeadLetter, done: Kind, block: suspend () -> Result<Unit>) {
        if (letter.id in _uiState.value.busyIds) return
        _uiState.update { it.copy(busyIds = it.busyIds + letter.id) }
        viewModelScope.launch {
            val result = block()
            load(PAGE)
            val notice = (result as? Result.Error)?.setupNotice() ?: EventSetupNotice(done)
            _uiState.update { it.copy(busyIds = it.busyIds - letter.id, notice = notice) }
        }
    }

    /** From the top each time: the list moves under an offset as deliveries fail and are handled. */
    private suspend fun load(wanted: Int) = loading.withLock {
        coroutineScope {
            val access = async { repository.access().getOrNull() }
            val agents = if (_uiState.value.agentNames.isEmpty()) async { agentRepository.getAgents().getOrNull() } else null
            val target = maxOf(wanted, _uiState.value.letters.size)
            val letters = mutableListOf<EventDeadLetter>()
            var total = 0
            var failed = false
            do {
                val page = repository.deadLetters(limit = PAGE, offset = letters.size).getOrNull()
                if (page == null) failed = true else letters += page.letters
                total = page?.total ?: total
            } while (page != null && page.letters.isNotEmpty() && letters.size < minOf(target, total))
            val manages = access.await()?.manage
            val names = agents?.await()?.associate { it.id to it.name.orEmpty() }
            _uiState.update {
                it.copy(
                    letters = if (failed) it.letters else letters.distinctBy { letter -> letter.id },
                    total = if (failed) it.total else total,
                    canManage = manages ?: it.canManage,
                    agentNames = names ?: it.agentNames,
                    isLoaded = true,
                    isLoading = false,
                    loadFailed = failed,
                )
            }
        }
    }

    private companion object {
        const val PAGE = 20
    }
}

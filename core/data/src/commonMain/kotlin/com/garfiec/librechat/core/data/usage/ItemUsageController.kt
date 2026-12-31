package com.garfiec.librechat.core.data.usage

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.repository.isInsightsRefusal
import com.garfiec.librechat.core.model.insights.ItemUsageState
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsagePeriod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One item's usage report, held by the ViewModel of whichever page shows it. */
class ItemUsageController(private val repository: UsageRepository, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ItemUsageState?>(null)

    /** Null while no item is open. */
    val state: StateFlow<ItemUsageState?> = _state.asStateFlow()

    private var job: Job? = null

    /** Keeps [item]'s usage open while the server counts any; null closes it. */
    suspend fun follow(item: UsageItem?) = repository.enabled.collect { enabled ->
        when {
            item == null || !enabled -> close()
            _state.value?.item != item -> open(item)
        }
    }

    fun open(item: UsageItem, name: String = "", period: UsagePeriod = UsagePeriod.Rolling.MONTH) =
        load(ItemUsageState(item, name, period))

    fun setPeriod(period: UsagePeriod) {
        val current = _state.value ?: return
        if (current.period != period) load(current.copy(period = period))
    }

    fun retry() {
        _state.value?.let(::load)
    }

    fun close() {
        job?.cancel()
        _state.value = null
    }

    private fun load(asked: ItemUsageState) {
        job?.cancel()
        _state.value = asked.copy(detail = null, failed = false, unavailable = false)
        job = scope.launch {
            val result = repository.item(asked.item, asked.period)
            _state.update {
                val answered = it?.copy(answered = true)
                when {
                    result is Result.Success -> answered?.copy(detail = result.data)
                    result is Result.Error && result.exception.isInsightsRefusal() -> answered?.copy(unavailable = true)
                    else -> answered?.copy(failed = true)
                }
            }
        }
    }
}

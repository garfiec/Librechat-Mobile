package com.garfiec.librechat.feature.skills.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.config.skillsGitHubImportEnabled
import com.garfiec.librechat.core.model.response.SkillImportFailedResponse
import com.garfiec.librechat.core.model.skills.GitHubSkillImport
import com.garfiec.librechat.core.model.skills.GitHubSkillImportErrors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Installs a skill from a public GitHub repository (0.8.10-rc1). A repository holding several
 * skills answers with a list to pick from, and the install repeats with the pick and the commit
 * the list was read at.
 */
class GitHubSkillImportViewModel(
    private val skillsRepository: SkillsRepository,
    configRepository: ConfigRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GitHubSkillImportUiState())
    val uiState: StateFlow<GitHubSkillImportUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(configRepository.startupConfig, configRepository.detectedBackend) { config, detected ->
                BackendVersion.supportsFeature(detected, MIN_VERSION, LANDED) &&
                    skillsGitHubImportEnabled(config?.interfaceConfig?.skills)
            }.collect { available -> _uiState.update { it.copy(available = available) } }
        }
    }

    fun open() {
        _uiState.update { GitHubSkillImportUiState(available = it.available, open = true) }
    }

    fun close() {
        if (_uiState.value.installing) return
        _uiState.update { it.copy(open = false) }
    }

    /** A new source forgets the last answer: its choices belong to the old one. */
    fun onSourceChange(source: String) {
        _uiState.update { it.copy(source = source, choices = null, selectedPath = "", error = null) }
    }

    fun onChoose(path: String) {
        _uiState.update { it.copy(selectedPath = path, error = null) }
    }

    fun install() {
        val state = _uiState.value
        val source = state.source.trim()
        if (state.installing || source.isEmpty()) return
        val choice = state.choices?.choices?.firstOrNull { it.path == state.selectedPath }
        _uiState.update { it.copy(installing = true, error = null) }
        viewModelScope.launch {
            val result = skillsRepository.importGitHubSkill(source, choice, state.choices?.commit)
            when (result) {
                is Result.Success -> when (val answer = result.data) {
                    is GitHubSkillImport.Choose -> _uiState.update {
                        it.copy(
                            installing = false,
                            choices = answer.choices,
                            selectedPath = answer.choices.choices.firstOrNull()?.path.orEmpty(),
                        )
                    }
                    is GitHubSkillImport.Installed -> _uiState.update {
                        it.copy(installing = false, open = false, installedSkillId = answer.skill.id)
                    }
                }
                is Result.Error -> {
                    val body = (result.exception as? ApiException)?.body
                    val failure = SkillImportFailedResponse.from(body)
                    _uiState.update {
                        if (failure != null) {
                            it.copy(installing = false, open = false, failure = failure)
                        } else {
                            it.copy(installing = false, error = result.importError(body))
                        }
                    }
                }
                Result.Loading -> Unit
            }
        }
    }

    fun consumeInstalled() {
        _uiState.update { it.copy(installedSkillId = null) }
    }

    fun dismissFailure() {
        _uiState.update { it.copy(failure = null) }
    }

    private companion object {
        const val MIN_VERSION = "0.8.10-rc1"
        const val LANDED = "2026-12-22"
        const val HTTP_CONFLICT = 409
        const val HTTP_TOO_MANY = 429

        val bodyJson = Json { ignoreUnknownKeys = true }

        fun Result.Error.importError(body: String?): GitHubSkillImportError {
            val code = body?.let { runCatching { bodyJson.parseToJsonElement(it) }.getOrNull() as? JsonObject }
                ?.get("error")?.let { (it as? JsonPrimitive)?.contentOrNull }
            return when (code) {
                GitHubSkillImportErrors.INVALID_SOURCE -> GitHubSkillImportError.INVALID_SOURCE
                GitHubSkillImportErrors.NOT_FOUND -> GitHubSkillImportError.NOT_FOUND
                GitHubSkillImportErrors.DOWNLOAD_FAILED -> GitHubSkillImportError.DOWNLOAD_FAILED
                else -> when ((exception as? ApiException)?.statusCode) {
                    HTTP_TOO_MANY -> GitHubSkillImportError.BUSY
                    HTTP_CONFLICT -> GitHubSkillImportError.DUPLICATE
                    else -> GitHubSkillImportError.FAILED
                }
            }
        }
    }
}

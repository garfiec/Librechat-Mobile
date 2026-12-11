package com.garfiec.librechat.feature.conversations.viewmodel

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.isProjectLimitReached
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.config.ChatProjectLimits
import com.garfiec.librechat.feature.conversations.components.ProjectSaveOutcome
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.project_delete_failed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/**
 * Shared Chat Projects CRUD (create/rename/delete) used by both [ProjectsViewModel] (the browse-all
 * index) and the drawer's folder section. Hosts don't reload from here: every successful change bumps
 * [ProjectRepository.revision], which each host collects, so the drawer also catches a change made on
 * the index and vice versa. A create or edit reports through `onResult`, which its sheet waits on;
 * [emitError] routes a failed delete to the host's one-shot event type, and [onCreated] hands the host
 * a project it just made (the index opens it).
 */
class ProjectActionsDelegate(
    private val scope: CoroutineScope,
    private val projectRepository: ProjectRepository,
    private val emitError: suspend (message: StringResource) -> Unit,
    /** The server's project limits; descriptions off (`maxDescriptionLength: 0`) sends none. */
    private val limits: () -> ChatProjectLimits,
    private val onCreated: suspend (ChatProject) -> Unit = {},
) {

    /** A blank [description] creates the project without one. */
    fun create(name: String, description: String, onResult: (ProjectSaveOutcome) -> Unit) {
        scope.launch {
            val sent = description.takeIf { limits().descriptionsEnabled }?.ifBlank { null }
            when (val result = projectRepository.createProject(name, sent)) {
                is Result.Success -> {
                    onResult(ProjectSaveOutcome.SAVED)
                    onCreated(result.data)
                }
                is Result.Error -> {
                    Logger.e(result.exception) { "Failed to create project" }
                    onResult(if (result.isProjectLimitReached()) ProjectSaveOutcome.LIMIT_REACHED else ProjectSaveOutcome.FAILED)
                }
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * Sends [description] as-is: the server stores `""` as "no description", so a cleared field clears
     * it. With descriptions off it sends none (null leaves it unchanged), as the server refuses any.
     */
    fun edit(projectId: String, name: String, description: String, onResult: (ProjectSaveOutcome) -> Unit) {
        scope.launch {
            val sent = description.takeIf { limits().descriptionsEnabled }
            when (val result = projectRepository.updateProject(projectId, name = name, description = sent)) {
                is Result.Success -> onResult(ProjectSaveOutcome.SAVED)
                is Result.Error -> {
                    Logger.e(result.exception) { "Failed to update project" }
                    onResult(ProjectSaveOutcome.FAILED)
                }
                is Result.Loading -> Unit
            }
        }
    }

    fun delete(projectId: String) {
        scope.launch {
            when (val result = projectRepository.deleteProject(projectId)) {
                is Result.Success -> Unit
                is Result.Error -> {
                    Logger.e(result.exception) { "Failed to delete project" }
                    emitError(Res.string.project_delete_failed)
                }
                is Result.Loading -> Unit
            }
        }
    }
}

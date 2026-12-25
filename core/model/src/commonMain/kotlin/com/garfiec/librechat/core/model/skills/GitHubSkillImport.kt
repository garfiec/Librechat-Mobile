package com.garfiec.librechat.core.model.skills

import com.garfiec.librechat.core.model.Skill
import kotlinx.serialization.Serializable

/** One skill a GitHub repository holds; [path] is empty for a skill at the repository's root. */
@Serializable
data class GitHubSkillChoice(val path: String, val name: String)

/**
 * `POST /api/skills/import/github`'s answer when the source holds several skills: the user picks
 * one, and the next request names it with [commit] so the server reads the same snapshot.
 * MIRRORED from upstream `GitHubSkillChoices` (`packages/data-provider/src/types/skills.ts`).
 */
@Serializable
data class GitHubSkillChoices(val commit: String, val choices: List<GitHubSkillChoice>)

/** What an install from GitHub came to. */
sealed interface GitHubSkillImport {
    data class Installed(val skill: Skill) : GitHubSkillImport

    data class Choose(val choices: GitHubSkillChoices) : GitHubSkillImport
}

/** The `error` codes the route answers with; any other failure reads as a generic one. */
object GitHubSkillImportErrors {
    const val INVALID_SOURCE = "invalid_skill_source"
    const val NOT_FOUND = "skill_not_found"
    const val DOWNLOAD_FAILED = "skill_download_failed"
}

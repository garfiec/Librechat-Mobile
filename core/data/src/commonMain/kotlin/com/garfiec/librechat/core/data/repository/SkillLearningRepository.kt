package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.skills.SkillRevision
import com.garfiec.librechat.core.model.skills.SkillRevisionSummary
import com.garfiec.librechat.core.model.skills.SkillSuggestion
import com.garfiec.librechat.core.model.skills.SkillSuggestionRecord
import com.garfiec.librechat.core.network.api.SkillsApi

/** Adaptive skills (0.8.10-rc1): the author's record of agent edits, and the edits held for them. */
interface SkillLearningRepository {
    suspend fun listRevisions(skillId: String): Result<List<SkillRevisionSummary>>
    suspend fun getRevision(skillId: String, revisionId: String): Result<SkillRevision>

    /** Writes the revision's content back if the skill is still at [expectedVersion]. */
    suspend fun restoreRevision(skillId: String, revisionId: String, expectedVersion: Int): Result<Skill>
    suspend fun deleteRevision(skillId: String, revisionId: String): Result<Unit>
    suspend fun listSuggestions(skillId: String): Result<List<SkillSuggestion>>
    suspend fun getSuggestion(skillId: String, suggestionId: String): Result<SkillSuggestionRecord>

    /** Applies the suggestion if the skill is still at the version it was made against. */
    suspend fun approveSuggestion(skillId: String, suggestionId: String): Result<Skill>
    suspend fun dismissSuggestion(skillId: String, suggestionId: String): Result<Unit>
}

class SkillLearningRepositoryImpl(private val skillsApi: SkillsApi) : SkillLearningRepository {

    override suspend fun listRevisions(skillId: String): Result<List<SkillRevisionSummary>> =
        safeApiCall { skillsApi.listRevisions(skillId).revisions }

    override suspend fun getRevision(skillId: String, revisionId: String): Result<SkillRevision> =
        safeApiCall { skillsApi.getRevision(skillId, revisionId) }

    override suspend fun restoreRevision(skillId: String, revisionId: String, expectedVersion: Int): Result<Skill> =
        safeApiCall { skillsApi.restoreRevision(skillId, revisionId, expectedVersion) }

    override suspend fun deleteRevision(skillId: String, revisionId: String): Result<Unit> =
        safeApiCall { skillsApi.deleteRevision(skillId, revisionId) }

    override suspend fun listSuggestions(skillId: String): Result<List<SkillSuggestion>> =
        safeApiCall { skillsApi.listSuggestions(skillId).suggestions }

    override suspend fun getSuggestion(skillId: String, suggestionId: String): Result<SkillSuggestionRecord> =
        safeApiCall { skillsApi.getSuggestion(skillId, suggestionId) }

    override suspend fun approveSuggestion(skillId: String, suggestionId: String): Result<Skill> =
        safeApiCall { skillsApi.approveSuggestion(skillId, suggestionId) }

    override suspend fun dismissSuggestion(skillId: String, suggestionId: String): Result<Unit> =
        safeApiCall { skillsApi.dismissSuggestion(skillId, suggestionId) }
}

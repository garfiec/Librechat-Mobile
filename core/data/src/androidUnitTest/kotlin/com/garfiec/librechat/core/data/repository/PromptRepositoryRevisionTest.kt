package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Prompt
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.core.model.request.AddPromptToGroupRequest
import com.garfiec.librechat.core.model.request.CreatePromptData
import com.garfiec.librechat.core.model.request.CreatePromptGroupData
import com.garfiec.librechat.core.model.request.CreatePromptRequest
import com.garfiec.librechat.core.model.request.UpdatePromptGroupRequest
import com.garfiec.librechat.core.model.response.PromptGroupListResponse
import com.garfiec.librechat.core.network.api.PromptsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The contract under test is that `revision` follows the *server's* answer: an accepted mutation
 * announces itself, a rejected one stays silent. A bump on a failed call would make the prompts
 * library and the `/` picker refetch and repaint unchanged data as though the user's edit landed.
 */
class PromptRepositoryRevisionTest {

    private val promptsApi = mockk<PromptsApi>(relaxed = true)
    private val repository = PromptRepositoryImpl(promptsApi)

    private val group = PromptGroup(id = "g-1", name = "Group", author = "a", authorName = "A")
    private val prompt = Prompt(id = "p-1", groupId = "g-1", author = "a", prompt = "body", type = "text")

    private val createRequest = CreatePromptRequest(
        prompt = CreatePromptData(prompt = "body", type = "text"),
        group = CreatePromptGroupData(name = "Group"),
    )

    private val addRequest = AddPromptToGroupRequest(
        prompt = CreatePromptData(prompt = "new body", type = "text"),
    )

    @Test
    fun everyAcceptedMutationBumpsTheRevision() = runTest {
        coEvery { promptsApi.createPrompt(any()) } returns group
        coEvery { promptsApi.updatePromptGroup(any(), any()) } returns group
        coEvery { promptsApi.deletePromptGroup(any()) } returns Unit
        coEvery { promptsApi.addPromptToGroup(any(), any()) } returns prompt
        coEvery { promptsApi.updatePromptProductionTag(any()) } returns Unit

        val start = repository.revision.value
        repository.create(createRequest)
        repository.update("g-1", UpdatePromptGroupRequest(name = "Group"))
        repository.addPromptToGroup("g-1", addRequest)
        repository.updatePromptProductionTag("p-1")
        repository.delete("g-1")

        // One per mutation: a missed bump is a surface left serving pre-save values with nothing
        // reporting it, which is the whole bug class this counter exists to close.
        assertThat(repository.revision.value).isEqualTo(start + 5)
    }

    @Test
    fun readsDoNotBumpTheRevision() = runTest {
        coEvery { promptsApi.getAllPromptGroups() } returns listOf(group)
        coEvery { promptsApi.getPromptGroupsPage(null) } returns PromptGroupListResponse(listOf(group), hasMore = false)
        coEvery { promptsApi.getPromptGroup(any()) } returns group
        coEvery { promptsApi.getPromptsByGroupId(any()) } returns listOf(prompt)

        val start = repository.revision.value
        repository.getAllGroups()
        repository.getLibraryGroups()
        repository.getGroup("g-1")
        repository.getPromptsByGroupId("g-1")

        // Each consumer reloads on a bump, so a read that bumps is an infinite refetch loop.
        assertThat(repository.revision.value).isEqualTo(start)
    }

    @Test
    fun aRejectedMutationStaysSilent() = runTest {
        coEvery { promptsApi.createPrompt(any()) } throws RuntimeException("500")
        coEvery { promptsApi.deletePromptGroup(any()) } throws RuntimeException("403")
        coEvery { promptsApi.addPromptToGroup(any(), any()) } throws RuntimeException("offline")

        val start = repository.revision.value
        repository.create(createRequest)
        repository.delete("g-1")
        repository.addPromptToGroup("g-1", addRequest)

        // The bump sits after the API call inside `safeApiCall`, so a throw skips it. Announcing a
        // failed delete would make the library refetch and repaint the prompt the user was told
        // was gone.
        assertThat(repository.revision.value).isEqualTo(start)
    }

    @Test
    fun theLibraryFollowsTheCursorThroughEmptyPages() = runTest {
        val a = group.copy(id = "a", name = "A")
        val b = group.copy(id = "b", name = "B")
        // A page can come back empty with more to follow: a group the filter drops by name still
        // fills its slot before the server projects it out.
        coEvery { promptsApi.getPromptGroupsPage(null) } returns PromptGroupListResponse(emptyList(), true, "c1")
        coEvery { promptsApi.getPromptGroupsPage("c1") } returns PromptGroupListResponse(listOf(a), true, "c2")
        coEvery { promptsApi.getPromptGroupsPage("c2") } returns PromptGroupListResponse(listOf(b), false, null)

        val result = repository.getLibraryGroups()

        assertThat((result as Result.Success).data).containsExactly(a, b).inOrder()
        coVerify(exactly = 1) { promptsApi.getPromptGroupsPage(null) }
        coVerify(exactly = 1) { promptsApi.getPromptGroupsPage("c1") }
        coVerify(exactly = 1) { promptsApi.getPromptGroupsPage("c2") }
    }

    @Test
    fun aFailedPageFailsTheWholeLoad() = runTest {
        coEvery { promptsApi.getPromptGroupsPage(null) } returns PromptGroupListResponse(listOf(group), true, "c1")
        coEvery { promptsApi.getPromptGroupsPage("c1") } throws RuntimeException("offline")

        // A partial list would read as the whole library, with the missing prompts silently gone.
        assertThat(repository.getLibraryGroups()).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun aServerWithoutCursorPagingReadsTheFullList() = runTest {
        val all = (1..150).map { group.copy(id = "g-$it") }
        coEvery { promptsApi.getPromptGroupsPage(null) } returns PromptGroupListResponse(all.take(100))
        coEvery { promptsApi.getAllPromptGroups() } returns all

        // No has_more: the server pages by number and ignores the cursor, so one page is all of it
        // only by luck.
        assertThat((repository.getLibraryGroups() as Result.Success).data).isEqualTo(all)
    }
}

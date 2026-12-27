package com.garfiec.librechat.core.data.marketplace

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.AccessRoleIds
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.marketplace.ListingCard
import com.garfiec.librechat.core.model.marketplace.ListingCardInput
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingSource
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishState
import com.garfiec.librechat.core.model.marketplace.PublishListingRequest
import com.garfiec.librechat.core.model.marketplace.PublishListingResponse
import com.garfiec.librechat.core.model.marketplace.PublishOutcome
import com.garfiec.librechat.core.model.marketplace.PublishPreview
import com.garfiec.librechat.core.model.marketplace.PublishSharing
import com.garfiec.librechat.core.model.marketplace.PublishStep
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MarketplacePublishControllerTest {

    private val repository = mockk<MarketplaceRepository>(relaxed = true) {
        every { available } returns flowOf(true)
        every { canPublish } returns flowOf(true)
    }
    private val permissions = mockk<PermissionsRepository>(relaxed = true) {
        coEvery { getEffectivePermissions(any(), any()) } returns Result.Success(SHARE_BITS)
        coEvery { updateResourcePermissions(any(), any(), any()) } returns Result.Success(ResourcePermissions(public = true))
    }
    private val role = MutableStateFlow<UserRolePermissions?>(
        UserRolePermissions(name = "USER", permissions = mapOf("PROMPTS" to mapOf("SHARE_PUBLIC" to true))),
    )
    private val roles = mockk<RoleRepository>(relaxed = true) { every { userPermissions } returns role }
    private val sent = mutableListOf<Pair<String?, PublishListingRequest>>()

    private fun TestScope.controller() = MarketplacePublishController(repository, permissions, roles, backgroundScope)

    private fun open(controller: MarketplacePublishController): MarketplacePublishState.Open =
        controller.state.value as MarketplacePublishState.Open

    private fun refused(body: String) = Result.Error(ApiException(statusCode = 409, message = "refused", body = body))

    private fun recordPreviews(answer: (String?) -> Result<PublishPreview>) {
        coEvery { repository.preview(any(), any()) } answers {
            val id = firstArg<String?>()
            sent += id to secondArg()
            answer(id)
        }
    }

    @Test
    fun `a first publish shared with everyone publishes, then opens the listing to all users`() = runTest {
        recordPreviews { Result.Success(PublishPreview(digest = "d1")) }
        coEvery { repository.publish(null, any()) } returns Result.Success(
            PublishListingResponse(listingId = "l1", reviewState = "approved", listingState = "published"),
        )
        val controller = controller()
        controller.open(ListingKind.PROMPT, "g1", name = "Haiku")
        controller.next()
        runCurrent()
        controller.next()
        controller.setEveryone(true)
        controller.next()
        runCurrent()

        val done = open(controller)
        assertThat(done.step).isEqualTo(PublishStep.DONE)
        assertThat(done.outcome).isEqualTo(PublishOutcome.PUBLISHED)
        assertThat(done.sharing).isEqualTo(PublishSharing.APPLIED)
        assertThat(sent.single().second.source).isEqualTo(ListingSource("promptGroup", "g1"))
        coVerify {
            repository.publish(null, match { it.previewDigest == "d1" && it.card == ListingCardInput(name = "Haiku") })
            permissions.updateResourcePermissions(
                ResourceType.LISTING,
                "l1",
                UpdateResourcePermissionsRequest(public = true, publicAccessRoleId = AccessRoleIds.LISTING_VIEWER),
            )
        }
    }

    @Test
    fun `a source already listed publishes a version, leaving the stored card alone`() = runTest {
        recordPreviews { id ->
            if (id == null) {
                refused("""{"code":"LISTING_ALREADY_LISTED","listingId":"l9"}""")
            } else {
                Result.Success(PublishPreview(digest = "d2", card = ListingCard(category = "writing", tags = listOf("poems"))))
            }
        }
        coEvery { repository.publish("l9", any()) } returns Result.Success(
            PublishListingResponse(listingId = "l9", reviewState = "approved", listingState = "published"),
        )
        val controller = controller()
        controller.open(ListingKind.PROMPT, "g1", name = "Haiku", summary = "Short poems")
        controller.next()
        runCurrent()

        val review = open(controller)
        assertThat(review.versionMode).isTrue()
        assertThat(review.draft.category).isEqualTo("writing")
        assertThat(review.draft.tags).isEqualTo("poems")
        // Version mode publishes from review: there is no audience step.
        controller.next()
        runCurrent()

        assertThat(open(controller).outcome).isEqualTo(PublishOutcome.VERSION_PUBLISHED)
        coVerify {
            repository.publish("l9", match { it.source == null && it.card == ListingCardInput() })
        }
        coVerify(exactly = 0) { permissions.updateResourcePermissions(any(), any(), any()) }
    }

    @Test
    fun `a server that takes the audience shares the listing itself`() = runTest {
        recordPreviews { Result.Success(PublishPreview(digest = "d1", published = false)) }
        coEvery { repository.publish(null, any()) } returnsMany listOf(
            Result.Success(PublishListingResponse("l1", reviewState = "pending", listingState = "pending")),
            Result.Success(PublishListingResponse("l1", reviewState = "approved", listingState = "published", shared = true)),
            Result.Success(PublishListingResponse("l1", reviewState = "approved", listingState = "published", shared = false)),
        )
        val outcomes = List(3) {
            val controller = controller()
            controller.open(ListingKind.PROMPT, "g1", name = "Haiku")
            controller.next()
            runCurrent()
            controller.next()
            controller.setEveryone(true)
            controller.next()
            runCurrent()
            open(controller).outcome to open(controller).sharing
        }

        assertThat(outcomes).containsExactly(
            PublishOutcome.PENDING_REVIEW to PublishSharing.AFTER_APPROVAL,
            PublishOutcome.PUBLISHED to PublishSharing.APPLIED,
            PublishOutcome.PUBLISHED to PublishSharing.FAILED,
        ).inOrder()
        assertThat(sent.mapNotNull { it.second.audience }).isEmpty()
        coVerify(exactly = 3) { repository.publish(null, match { it.audience == "tenant" }) }
        coVerify(exactly = 0) { permissions.updateResourcePermissions(any(), any(), any()) }
    }

    @Test
    fun `a listed source chooses its audience until a version is approved`() = runTest {
        var published = false
        recordPreviews { id ->
            if (id == null) {
                refused("""{"code":"LISTING_ALREADY_LISTED","listingId":"l9"}""")
            } else {
                Result.Success(PublishPreview(digest = "d2", published = published))
            }
        }
        coEvery { repository.publish("l9", any()) } returns Result.Success(
            PublishListingResponse("l9", reviewState = "approved", listingState = "published"),
        )
        val first = controller()
        first.open(ListingKind.PROMPT, "g1", name = "Haiku")
        first.next()
        runCurrent()
        first.next()
        assertThat(open(first).step).isEqualTo(PublishStep.AUDIENCE)
        first.next()
        runCurrent()
        assertThat(open(first).outcome).isEqualTo(PublishOutcome.PUBLISHED_PRIVATE)

        published = true
        val second = controller()
        second.open(ListingKind.PROMPT, "g1", name = "Haiku")
        second.next()
        runCurrent()
        second.next()
        runCurrent()
        assertThat(open(second).outcome).isEqualTo(PublishOutcome.VERSION_PUBLISHED)
        coVerify(exactly = 1) { repository.publish("l9", match { it.audience == "private" }) }
        coVerify(exactly = 1) { repository.publish("l9", match { it.audience == null }) }
    }

    @Test
    fun `an edited field of a version is sent as typed`() = runTest {
        recordPreviews { id ->
            if (id == null) {
                refused("""{"code":"LISTING_ALREADY_LISTED","listingId":"l9"}""")
            } else {
                Result.Success(PublishPreview(digest = "d2", card = ListingCard(category = "writing", tags = listOf("poems"))))
            }
        }
        coEvery { repository.publish(any(), any()) } returns Result.Success(PublishListingResponse(listingId = "l9"))
        val controller = controller()
        controller.open(ListingKind.PROMPT, "g1", name = "Haiku")
        controller.next()
        runCurrent()
        controller.updateDraft(open(controller).draft.copy(name = "Haiku 2", tags = ""))
        controller.next()
        runCurrent()

        coVerify { repository.publish("l9", match { it.card == ListingCardInput(name = "Haiku 2", tags = emptyList()) }) }
    }

    @Test
    fun `the entry needs SHARE on the source`() = runTest {
        coEvery { permissions.getEffectivePermissions("promptGroup", "g1") } returns Result.Success(1)
        val controller = controller()
        controller.bind(ListingKind.PROMPT, "g1")
        runCurrent()
        assertThat(controller.available.value).isFalse()

        coEvery { permissions.getEffectivePermissions("promptGroup", "g1") } returns Result.Success(SHARE_BITS)
        controller.bind(ListingKind.PROMPT, "g1")
        assertThat(controller.available.first { it }).isTrue()
    }

    private companion object {
        const val SHARE_BITS = 15
    }
}

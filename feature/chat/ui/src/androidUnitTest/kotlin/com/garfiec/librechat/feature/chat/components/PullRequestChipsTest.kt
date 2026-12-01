package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.garfiec.librechat.core.model.pullrequest.ConversationPullRequest
import com.garfiec.librechat.core.model.pullrequest.PullRequestChecksLabel
import com.garfiec.librechat.core.model.pullrequest.presentPullRequest
import com.garfiec.librechat.core.ui.components.pullrequest.pullRequestChecksLine
import com.garfiec.librechat.core.ui.components.pullrequest.pullRequestMenuSubtitle
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PullRequestChipsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun <T> render(items: List<T>, text: @Composable (T) -> String): List<String> {
        var texts = emptyList<String>()
        composeRule.setContent { texts = items.map { text(it) } }
        composeRule.waitForIdle()
        return texts
    }

    private fun openWith(checks: String) = presentPullRequest(ConversationPullRequest(number = 482, checks = checks))

    @Test
    fun `menu subtitle spells out each checks state`() {
        val texts = render(listOf("passing", "failing", "running", "none")) { pullRequestMenuSubtitle(openWith(it)) }

        assertThat(texts).containsExactly(
            "Open · Checks passing",
            "Open · Checks failing",
            "Open · Checks running",
            "Open · No checks",
        ).inOrder()
    }

    @Test
    @Config(qualifiers = "de")
    fun `menu subtitle agrees with its noun in German`() {
        val text = render(listOf("running")) { pullRequestMenuSubtitle(openWith(it)) }.single()

        assertThat(text).isEqualTo("Offen · Checks laufen")
    }

    @Test
    fun `composer chip line leads with the pull request label`() {
        val text = render(listOf(PullRequestChecksLabel.RUNNING)) { pullRequestChecksLine("PR #482", it) }.single()

        assertThat(text).isEqualTo("PR #482 · Checks running")
    }

    @Test
    @Config(qualifiers = "de")
    fun `composer chip line agrees with its noun in German`() {
        val text = render(listOf(PullRequestChecksLabel.RUNNING)) { pullRequestChecksLine("PR #482", it) }.single()

        assertThat(text).isEqualTo("PR #482 · Checks laufen")
    }
}

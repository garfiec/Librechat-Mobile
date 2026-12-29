package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.garfiec.librechat.core.model.preferences.StepLineStyle
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StepTreeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var expanded by mutableStateOf(true)
    private var steps by mutableStateOf(listOf(0, 1, 2))
    private var openStep by mutableIntStateOf(-1)

    @Test
    fun aLineArrivesAtTheRowsHeaderHoweverTallItsBodyIs() {
        assertThat(stepAnchor(top = 48, height = 400, center = 24, density = 1f)).isEqualTo(StepAnchor(72f, 59f, 85f))
    }

    @Test
    fun aCardIsMetNearItsTopAndAtItsEdgesAndAnEmptyStepNotAtAll() {
        val none = AlignmentLine.Unspecified
        assertThat(stepAnchor(top = 10, height = 200, center = none, density = 1f)).isEqualTo(StepAnchor(34f, 10f, 210f))
        assertThat(stepAnchor(top = 10, height = 20, center = none, density = 1f)).isEqualTo(StepAnchor(20f, 10f, 30f))
        assertThat(stepAnchor(top = 10, height = 0, center = none, density = 1f)).isNull()
    }

    @Test
    fun theThreadRunsFromIconToIconAndSkipsWhereCardsTouch() {
        val row = StepAnchor(24f, 11f, 37f)
        val card = StepAnchor(72f, 48f, 148f)
        val touching = StepAnchor(172f, 148f, 200f)
        assertThat(threadSegments(listOf(row, card, touching))).containsExactly(0f..11f, 37f..48f, null).inOrder()
    }

    @Test
    fun aBranchAndItsStepAppearAsTheLinesReachThem() {
        assertThat(branchFraction(front = 10f, start = 16f, density = 1f)).isEqualTo(0f)
        assertThat(branchFraction(front = 27f, start = 16f, density = 1f)).isEqualTo(0.5f)
        assertThat(branchFraction(front = 90f, start = 16f, density = 1f)).isEqualTo(1f)
        assertThat(stepReveal(front = 20f, center = 24f, density = 1f)).isEqualTo(0f)
        assertThat(stepReveal(front = 38f, center = 24f, density = 1f)).isEqualTo(1f)
    }

    @Test
    fun aLongListOpensInUnderHalfASecond() {
        assertThat(stepTreeOpenMillis(5)).isEqualTo(420)
        assertThat(stepTreeOpenMillis(60)).isEqualTo(480)
    }

    @Test
    fun aTapHalfwayTurnsTheListRoundWithoutAJump() {
        expanded = false
        show(StepLineStyle.CURVED)
        composeRule.onNodeWithText("Step 0").assertDoesNotExist()
        composeRule.mainClock.autoAdvance = false

        change { expanded = true }
        composeRule.mainClock.advanceTimeBy(120)
        val halfway = height()
        assertThat(halfway.value).isGreaterThan(0f)
        assertThat(halfway.value).isLessThan(152f)

        change { expanded = false }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertThat(height().value).isWithin(40f).of(halfway.value)
        composeRule.mainClock.advanceTimeBy(400)
        composeRule.onNodeWithText("Step 0").assertDoesNotExist()
    }

    @Test
    fun anArrivingStepGrowsTheOpenList() {
        show(StepLineStyle.CURVED)
        composeRule.onNodeWithTag(TREE).assertHeightIsEqualTo(152.dp)
        composeRule.mainClock.autoAdvance = false
        change { steps = listOf(0, 1, 2, 3) }
        composeRule.mainClock.advanceTimeBy(100)
        assertThat(height().value).isGreaterThan(152f)
        assertThat(height().value).isLessThan(200f)
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithTag(TREE).assertHeightIsEqualTo(200.dp)
    }

    @Test
    fun aStepThatJoinsAheadOfTheOthersIsTheOneThatGrows() {
        show(StepLineStyle.CURVED)
        composeRule.mainClock.autoAdvance = false
        change { steps = listOf(9, 0, 1, 2) }
        composeRule.mainClock.advanceTimeBy(60)
        val gap = composeRule.onNodeWithText("Step 0").getUnclippedBoundsInRoot().top -
            composeRule.onNodeWithText("Step 9").getUnclippedBoundsInRoot().top
        assertThat(gap.value).isLessThan(47f)
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithTag(TREE).assertHeightIsEqualTo(200.dp)
    }

    @Test
    fun aRowInsideACardIsNotTakenForTheCardsHeader() {
        var card = 0
        var row = 0
        composeRule.setContent {
            LibreChatTheme {
                Layout(content = {
                    Column { Column(Modifier.stepCard()) { ActivityRow(icon = Icons.Default.Build, label = "Inside") } }
                    Column { ActivityRow(icon = Icons.Default.Build, label = "Alone") }
                }) { measurables, constraints ->
                    val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
                    card = placeables[0].stepCenter()
                    row = placeables[1].stepCenter()
                    layout(constraints.maxWidth, placeables.sumOf { it.height }) { placeables.forEach { it.place(0, 0) } }
                }
            }
        }
        composeRule.waitForIdle()
        assertThat(card).isEqualTo(AlignmentLine.Unspecified)
        assertThat(row).isEqualTo(with(composeRule.density) { 24.dp.roundToPx() })
    }

    @Test
    fun aRowsHighlightReachesPastItsIconWithoutMovingIt() {
        show(StepLineStyle.CURVED)
        composeRule.onNodeWithText("Step 0").assertLeftPositionInRootIsEqualTo(12.dp)
        composeRule.onNodeWithText("Step 0", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(44.dp)
    }

    @Test
    fun anOpenedBodyStaysClearOfTheThread() {
        openStep = 1
        show(StepLineStyle.THREAD)
        composeRule.onNodeWithText("Body 1").assertLeftPositionInRootIsEqualTo(24.dp)
    }

    @Test
    fun anOpenedBodyLinesUpWithItsRowBesideABranch() {
        openStep = 1
        show(StepLineStyle.CURVED)
        composeRule.onNodeWithText("Body 1").assertLeftPositionInRootIsEqualTo(20.dp)
    }

    @Test
    fun anOpenedBodyKeepsClearOfItsRowsHighlight() {
        openStep = 1
        show(StepLineStyle.CURVED)
        val header = composeRule.onNodeWithText("Step 1").getUnclippedBoundsInRoot()
        val body = composeRule.onNodeWithText("Body 1").getUnclippedBoundsInRoot()
        assertThat(body.top - header.bottom).isEqualTo(8.dp)
    }

    /** A write the paused clock's next frame sees. */
    private fun change(write: () -> Unit) {
        write()
        Snapshot.sendApplyNotifications()
    }

    private fun height(): Dp = composeRule.onNodeWithTag(TREE).getUnclippedBoundsInRoot().height

    private fun show(style: StepLineStyle) = composeRule.setContent {
        LibreChatTheme {
            CompositionLocalProvider(LocalStepLineStyle provides style) {
                StepTree(expanded = expanded, stepKeys = steps, modifier = Modifier.testTag(TREE)) {
                    steps.forEach { index ->
                        key(index) {
                            Column {
                                ActivityRow(
                                    icon = Icons.Default.Build,
                                    label = "Step $index",
                                    expanded = openStep == index,
                                    onToggle = {},
                                    body = { Text("Body $index", Modifier.height(40.dp)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val TREE = "tree"
    }
}

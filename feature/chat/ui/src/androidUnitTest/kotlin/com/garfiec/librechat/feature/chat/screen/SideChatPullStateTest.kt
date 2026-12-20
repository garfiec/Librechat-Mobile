package com.garfiec.librechat.feature.chat.screen

import androidx.compose.runtime.MonotonicFrameClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SideChatPullStateTest {

    /** A frame clock that moves 16 ms a frame, so the fall-back animation ends without waiting. */
    private class StepClock : MonotonicFrameClock {
        private var nanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            nanos += 16_000_000L
            return onFrame(nanos)
        }
    }

    private var armed = 0
    private var opened = 0
    private var enabled = true

    private fun TestScope.pull(): SideChatPullState =
        SideChatPullState(thresholdPx = 80f, maxPx = 120f, scope = TestScope(StandardTestDispatcher(testScheduler) + StepClock()))
            .also { state ->
                state.enabled = { enabled }
                state.onArmed = { armed++ }
                state.onOpen = { opened++ }
                state.onGestureStart()
            }

    @Test
    fun `letting go past the threshold opens once and the hint falls back`() = runTest {
        val state = pull()

        state.pull(100f)
        state.pull(100f)
        assertThat(state.armed).isTrue()
        assertThat(armed).isEqualTo(1)
        state.release()
        state.release()
        advanceUntilIdle()

        assertThat(opened).isEqualTo(1)
        assertThat(state.distance).isEqualTo(0f)
    }

    @Test
    fun `letting go short of the threshold opens nothing`() = runTest {
        val state = pull()

        state.pull(120f)
        state.release()
        advanceUntilIdle()

        assertThat(state.distance).isEqualTo(0f)
        assertThat(opened).isEqualTo(0)
        assertThat(armed).isEqualTo(0)
    }

    @Test
    fun `pulling back below the threshold disarms, and crossing it again buzzes again`() = runTest {
        val state = pull()

        state.pull(200f)
        state.unpull(60f)
        assertThat(state.armed).isFalse()
        state.pull(60f)
        state.release()
        advanceUntilIdle()

        assertThat(armed).isEqualTo(2)
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `a gesture that scrolled the list on its way down never pulls`() = runTest {
        val state = pull()
        state.onListScrolled()

        assertThat(state.pull(200f)).isEqualTo(0f)
        assertThat(state.distance).isEqualTo(0f)

        state.onGestureStart()
        assertThat(state.pull(200f)).isEqualTo(200f)
    }

    @Test
    fun `a chat with nothing to ask about never pulls`() = runTest {
        enabled = false
        val state = pull()

        assertThat(state.pull(300f)).isEqualTo(0f)
        state.release()

        assertThat(opened).isEqualTo(0)
    }

    @Test
    fun `the hint stops at its ceiling`() = runTest {
        val state = pull()

        state.pull(1_000f)

        assertThat(state.distance).isEqualTo(120f)
    }

    @Test
    fun `a wheel pull past the threshold opens once the wheel pauses`() = runTest {
        val state = pull()

        state.onWheelScroll()
        state.pull(100f)
        state.onWheelScroll()
        state.pull(100f)
        advanceTimeBy(SideChatPullState.WHEEL_IDLE_MS - 1)
        assertThat(opened).isEqualTo(0)
        advanceUntilIdle()

        assertThat(opened).isEqualTo(1)
        assertThat(state.distance).isEqualTo(0f)
    }

    @Test
    fun `a wheel burst that scrolled the list to its bottom never pulls, the next one does`() = runTest {
        val state = pull()

        state.onWheelScroll()
        state.onListScrolled()
        assertThat(state.pull(200f)).isEqualTo(0f)
        advanceUntilIdle()

        state.onWheelScroll()
        assertThat(state.pull(200f)).isEqualTo(200f)
    }
}

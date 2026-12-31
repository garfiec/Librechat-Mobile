package com.garfiec.librechat.core.data.usage

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePeriod
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ItemUsageControllerTest {
    private val skill = UsageItem(UsageKind.SKILL, "s1")
    private val counting = MutableStateFlow(true)
    private val repository = mockk<UsageRepository> {
        every { enabled } returns counting
        coEvery { item(any(), any()) } returns Result.Success(UsageDetail(uses = 4))
    }

    @Test
    fun `follows an item only while the server counts usage`() = runTest {
        counting.value = false
        val controller = ItemUsageController(repository, backgroundScope)
        backgroundScope.launch { controller.follow(skill) }
        runCurrent()
        assertNull(controller.state.value)
        coVerify(exactly = 0) { repository.item(any(), any()) }

        counting.value = true
        runCurrent()
        assertEquals(4, controller.state.value?.detail?.uses)

        counting.value = false
        runCurrent()
        assertNull(controller.state.value)
    }

    @Test
    fun `following the same item again keeps its period`() = runTest {
        val controller = ItemUsageController(repository, backgroundScope)
        backgroundScope.launch { controller.follow(skill) }
        runCurrent()
        controller.setPeriod(UsagePeriod.Rolling.WEEK)
        runCurrent()
        backgroundScope.launch { controller.follow(skill) }
        runCurrent()
        assertEquals(UsagePeriod.Rolling.WEEK, controller.state.value?.period)
        coVerify(exactly = 2) { repository.item(any(), any()) }
    }

    @Test
    fun `stays answered while another period loads`() = runTest {
        val controller = ItemUsageController(repository, backgroundScope)
        controller.open(skill)
        assertFalse(controller.state.value!!.answered)
        runCurrent()
        controller.setPeriod(UsagePeriod.Rolling.WEEK)
        assertNull(controller.state.value!!.detail)
        assertTrue(controller.state.value!!.answered)
    }

    @Test
    fun `a refusal is not a failure`() = runTest {
        coEvery { repository.item(any(), any()) } returns Result.Error(ApiException(404, "Not found"), "Not found")
        val controller = ItemUsageController(repository, backgroundScope)
        controller.open(skill)
        runCurrent()
        assertTrue(controller.state.value!!.unavailable)
        assertFalse(controller.state.value!!.failed)
    }
}

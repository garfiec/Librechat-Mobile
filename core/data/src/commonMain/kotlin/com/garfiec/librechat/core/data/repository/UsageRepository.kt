package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePage
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageSection
import com.garfiec.librechat.core.network.api.InsightsApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** How often skills, prompts, MCP servers and agents are used. What the server answers is never stored on the device. */
interface UsageRepository {
    /** Whether the server counts usage; it refuses every call here while it doesn't. */
    val enabled: Flow<Boolean>

    /** For the item's owner and administrators; anyone else is refused as if it didn't exist. */
    suspend fun item(item: UsageItem, period: UsagePeriod): Result<UsageDetail>

    /** The [page]th page, counting from 1, of the items of [kind], or of every kind; administrators only. */
    suspend fun compare(period: UsagePeriod, kind: UsageKind?, leastFirst: Boolean, page: Int): Result<UsagePage>

    /** Each kind's totals; administrators only. */
    suspend fun sections(period: UsagePeriod): Result<List<UsageSection>>
}

class UsageRepositoryImpl(
    private val api: InsightsApi,
    configRepository: ConfigRepository,
) : UsageRepository {
    override val enabled: Flow<Boolean> = configRepository.startupConfig
        .map { (it?.interfaceConfig?.usageStats as? JsonPrimitive)?.booleanOrNull == true }
        .distinctUntilChanged()

    override suspend fun item(item: UsageItem, period: UsagePeriod) = safeApiCall { api.itemUsage(item, period) }

    override suspend fun compare(period: UsagePeriod, kind: UsageKind?, leastFirst: Boolean, page: Int) =
        safeApiCall { api.compareUsage(period, kind, leastFirst, page) }

    override suspend fun sections(period: UsagePeriod) = safeApiCall { api.usageSections(period) }
}

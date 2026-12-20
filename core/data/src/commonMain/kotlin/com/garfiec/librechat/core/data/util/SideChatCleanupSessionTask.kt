package com.garfiec.librechat.core.data.util

import com.garfiec.librechat.core.data.repository.SideChatRepository

class SideChatCleanupSessionTask(
    private val sideChatRepository: SideChatRepository,
) : SessionTask {
    override suspend fun run() {
        sideChatRepository.sweepLeftovers()
    }
}

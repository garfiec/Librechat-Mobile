package com.garfiec.librechat.feature.agents.util

import com.garfiec.librechat.core.common.extensions.namesUser
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UserRepository

/**
 * The signed-in user's name for descriptions that say `{{user.name}}`. The profile is read only
 * when a text needs it, and once it has answered; until then the placeholder is dropped.
 */
internal class ProfileNameReader(private val userRepository: UserRepository) {
    private var name: String? = null

    suspend fun nameFor(texts: List<String?>): String? {
        if (name == null && texts.any { it?.namesUser() == true }) {
            name = (userRepository.getUser() as? Result.Success)?.data?.name
        }
        return name
    }
}

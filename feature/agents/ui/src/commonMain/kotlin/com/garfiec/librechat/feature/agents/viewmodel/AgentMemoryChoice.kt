package com.garfiec.librechat.feature.agents.viewmodel

/**
 * What an agent does with memories. The wire splits it in two: `memory_access` says whether it reads
 * them, and the `memory` tool adds changing them (upstream `getMemoryChoice`, scripts/mirrors.json).
 */
enum class AgentMemoryChoice { UPDATE, READ, NONE }

const val MEMORY_ACCESS_READ = "read"
const val MEMORY_ACCESS_NONE = "none"
const val MEMORY_SCOPE_USER = "user"
const val MEMORY_SCOPE_AGENT = "agent"

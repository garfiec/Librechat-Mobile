package com.garfiec.librechat.core.model

/**
 * The key shape upstream's memory validators accept (`packages/data-provider/src/memory.ts`): from
 * 0.8.10-rc1 digits too ([MEMORY_KEY_PATTERN]), before that only [MEMORY_KEY_PATTERN_LETTERS]. Any
 * other key is refused (a bare 500 before rc3, a 400 since). Registered in `scripts/mirrors.json`;
 * upstream labels its own client copy a mirror too.
 */
val MEMORY_KEY_PATTERN: Regex = Regex("^[a-z0-9_]+\$")

/** The key shape a server before 0.8.10-rc1 accepts: no digits. */
val MEMORY_KEY_PATTERN_LETTERS: Regex = Regex("^[a-z_]+\$")

/** First release whose memory keys may hold digits (`landingCommit` 2a421135977b). */
const val MEMORY_KEY_DIGITS_MIN_VERSION: String = "0.8.10-rc1"
const val MEMORY_KEY_DIGITS_LANDED: String = "2026-12-05"

/**
 * The longest key the memory routes accept (`api/server/routes/memories.js`, and the by-id
 * handlers in `packages/api/src/memory/handlers.ts`). Enforced on every version. Registered in
 * `scripts/mirrors.json`.
 */
const val MEMORY_KEY_MAX_LENGTH: Int = 1000

/**
 * A key the storage layer refuses to write, compared case-insensitively
 * (`packages/data-schemas/src/methods/memory.ts`: `createMemory`, `setMemory`, `setMemoryById`).
 * The methods answer `{ ok: false }` with no reason, so the routes word it as something else: a
 * 500 ("Failed to create memory." and the like) on create and on the key route, and on the by-id
 * PATCH a 404 `Memory not found.`, which reads as a row deleted elsewhere. It is caught here
 * instead. Registered in `scripts/mirrors.json`.
 */
const val MEMORY_RESERVED_KEY: String = "nothing"

/** Why a memory key would be refused. Null means it is usable. */
enum class MemoryKeyProblem {
    REQUIRED,
    TOO_LONG,
    PATTERN,
    RESERVED,
    DUPLICATE,
}

/**
 * Port of upstream's `getMemoryKeyError` (`client/src/utils/memory.ts`), widened to the server's
 * own checks: blank, then length, then shape, then the reserved key, then a duplicate in the same
 * partition.
 *
 * A key equal to [originalKey] passes once it is non-blank: an unchanged key is never sent
 * (`UpdateMemoryRequest.key` is omitted), so nothing about it can be refused, and a legacy key the
 * pattern now rejects must still let its value be edited.
 *
 * Only the shape is version-gated ([allowDigits]); every other rule is one every server enforces, so
 * a key refused here is one the server would refuse too (older ones with a 500 that says nothing
 * useful).
 *
 * The duplicate check is partition-aware because an agent-scoped memory and a personal one may
 * share a key, and mobile only ever creates personal ones ([agentId] null).
 */
fun memoryKeyProblem(
    key: String,
    memories: List<Memory>,
    agentId: String? = null,
    originalKey: String? = null,
    allowDigits: Boolean = false,
): MemoryKeyProblem? {
    val trimmed = key.trim()
    if (trimmed.isEmpty()) return MemoryKeyProblem.REQUIRED
    if (trimmed == originalKey) return null
    if (trimmed.length > MEMORY_KEY_MAX_LENGTH) return MemoryKeyProblem.TOO_LONG
    val pattern = if (allowDigits) MEMORY_KEY_PATTERN else MEMORY_KEY_PATTERN_LETTERS
    if (!pattern.matches(trimmed)) return MemoryKeyProblem.PATTERN
    if (trimmed.equals(MEMORY_RESERVED_KEY, ignoreCase = true)) return MemoryKeyProblem.RESERVED
    val taken = memories.any { it.key == trimmed && it.agentId == agentId }
    return if (taken) MemoryKeyProblem.DUPLICATE else null
}

/**
 * A key field's new text with only the characters just typed fixed up: a space becomes `_` and a
 * capital its lower case, so "Likes Tea" reads as `likes_tea`. Text kept from [previous] is never
 * changed, so an unchanged legacy key still saves as stored. Lengths are kept, so the caret holds.
 */
fun normalizeTypedMemoryKey(previous: String, typed: String): String {
    val prefix = previous.commonPrefixWith(typed).length
    val suffix = previous.substring(prefix).commonSuffixWith(typed.substring(prefix)).length
    val end = typed.length - suffix
    if (end <= prefix) return typed
    val inserted = typed.substring(prefix, end).map { char ->
        when {
            char == ' ' -> '_'
            char.isUpperCase() -> char.lowercaseChar()
            else -> char
        }
    }.joinToString("")
    return typed.substring(0, prefix) + inserted + typed.substring(end)
}

package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.config.CurrencyConfig
import com.garfiec.librechat.core.model.config.DEFAULT_STEER_ARM_CONFIRMATION_TIMEOUT_MS
import com.garfiec.librechat.core.model.queuedturn.QUEUED_TURN_RECONCILIATION_MS
import com.garfiec.librechat.core.ui.websearch.WebSearchKeysState
import kotlinx.serialization.json.JsonElement

/**
 * Feature availability gates loaded from the server's `interface.*` config AND role
 * permissions (effective value = flag AND permission, matching the web client). Default
 * permissive (true) until both the RoleRepository and the interface config emit; fails open
 * when a flag is absent (older backends). The role/interface gates are written by
 * `ChatConfigDelegate.loadFlags`; the version gates and [traceViewerConversationId] by
 * [ChatViewModel]'s own collectors.
 */
@Immutable
data class FeatureGatesState(
    val promptsEnabled: Boolean = true,
    val promptsCreateEnabled: Boolean = true,
    val agentsEnabled: Boolean = true,
    val agentsCreateEnabled: Boolean = true,
    val mcpServersEnabled: Boolean = true,
    val multiConvoEnabled: Boolean = true,
    val temporaryChatEnabled: Boolean = true,
    /**
     * `interface.retentionMode: "ephemeral"` (v0.8.9-rc1): the server forces every new chat
     * temporary, so a new chat is temporary whatever the toggle says and the toggle is locked on.
     */
    val temporaryChatEnforced: Boolean = false,
    /**
     * `interface.landingHeading: "greeting"` (v0.8.9-rc1): the time-of-day greeting heads the new
     * chat even with an agent or a branded spec selected (see `landingText`).
     */
    val landingGreetingHeading: Boolean = false,
    /**
     * `interface.queuedTurnReconciliationTimeoutMs` (v0.8.9-rc1): how long a queued turn whose
     * enqueue outcome the transport hid stays polled for. Default upstream's 60 s.
     */
    val queuedTurnReconciliationMs: Long = QUEUED_TURN_RECONCILIATION_MS,
    /**
     * `interface.steerArmConfirmationTimeoutMs`: how long an "Interrupt now" waits for the server
     * before the client says it couldn't confirm. Default upstream's 10 s.
     */
    val steerArmConfirmationMs: Long = DEFAULT_STEER_ARM_CONFIRMATION_TIMEOUT_MS,
    /** LibreChat search allowed: `WEB_SEARCH.USE` AND `interface.webSearch`. */
    val webSearchEnabled: Boolean = true,
    /**
     * The provider's built-in search allowed: `WEB_SEARCH.USE` alone. The server strips the built-in
     * search for a role without it, but `interface.webSearch` is a web interface flag, and web's
     * parameters panel offers the built-in switch whatever it says.
     */
    val webSearchPermitted: Boolean = true,
    /**
     * Whether LibreChat's own web search is set up: the server's key check passes
     * (`GET /api/agents/tools/web_search/auth`), asked whether or not `/api/config` serves `webSearch`
     * (it does only when the admin pins a provider). Fails closed: false until there is an answer
     * (`ChatConfigDelegate.loadWebSearchReadiness`). Until the user enters keys the server leaves to
     * them ([webSearchKeys], the "+" sheet's key row), chats use the provider's built-in search. Not
     * caught: a key that is present but wrong, or a provider that is down. Read with
     * [webSearchEnabled] through `ChatUiState.webSearchRoute`.
     */
    val librechatSearchReady: Boolean = false,
    /**
     * The key check behind [librechatSearchReady] is out (or retrying) for a config that names a
     * search provider. A send that would run LibreChat search runs none meanwhile
     * (`WebSearchRoute.CHECKING`) instead of switching to the built-in one. Never set for a config
     * without `webSearch`: there a send doesn't wait for the check.
     */
    val librechatSearchChecking: Boolean = false,
    /** The key check's answer behind [librechatSearchReady], with the pinned providers; null until it answers. */
    val webSearchKeys: WebSearchKeysState? = null,
    val runCodeEnabled: Boolean = true,
    val fileSearchEnabled: Boolean = true,
    val bookmarksEnabled: Boolean = true,
    /**
     * Interface-only gates (no corresponding role permission on web). Driven solely by
     * the server's `interface.*` config: presets on `interface.presets && interface.modelSelect`,
     * model select on `interface.modelSelect`, parameters on `interface.parameters`.
     */
    val presetsEnabled: Boolean = true,
    val modelSelectEnabled: Boolean = true,
    val parametersEnabled: Boolean = true,
    /** `interface.feedback` (v0.8.8-rc2). False withholds the thumbs handler entirely, mirroring
     *  web's `useMessageActions`, rather than rendering the buttons disabled — that state means
     *  "not while streaming", and reusing it would tell the user to wait for something that is
     *  never coming. */
    val feedbackEnabled: Boolean = true,
    /** `interface.messageAuthor: "whenDifferent"` with the model selector showing (`StartupConfig.hidesSelectedAuthor`). */
    val hidesSelectedAuthor: Boolean = false,
    /** `interface.defaultPinnedTools` (v0.8.7): tool keys the server pins to the prompt bar.
     *  Raw, as sent; mapped and gated into the settings line by `settingChipsOf`. */
    val pinnedTools: List<String> = emptyList(),
    /** `endpointsDropParamsMap` (v0.8.8-rc3): parameters this server strips before calling the
     *  provider. Raw, as sent — the endpoint/model lookup is a union shape and is resolved inside
     *  [com.garfiec.librechat.core.ui.components.EndpointParameterRegistry]. */
    val dropParamsMap: Map<String, JsonElement>? = null,
    /** `/api/config.compactionEnabled` (v0.8.8-rc3). An announced capability, so absence is the
     *  gate on its own and nothing stacks a version check on it — a server that does not know the
     *  flag would answer a `compact` send as an ordinary empty turn. */
    val compactionEnabled: Boolean = false,
    /** `/api/config.queuedCompactionEnabled` (0.9.0-rc1): Compact is offered while a reply streams. */
    val queuedCompactionEnabled: Boolean = false,
    /** `interface.playground` (0.9.0-rc1): the owner may write turns into the history. */
    val playgroundEnabled: Boolean = false,
    /**
     * `agentEventsEnabled` on a server that isn't clustered, and AGENT_EVENTS USE: the chat lists the
     * pull requests it follows and links an event to its automation.
     */
    val eventWatchesEnabled: Boolean = false,
    /** `/api/config.sessionHandoff` (served only without `modelSpecs.enforce`) and AGENTS USE. */
    val sessionHandoffEnabled: Boolean = false,
    /** `interface.schedules.fixed` and SCHEDULES CREATE: a schedule can be made to post into this chat. */
    val fixedSchedulesEnabled: Boolean = false,
    /**
     * Context-usage gauge gate (v0.8.7). = `interface.contextUsage` AND backend ≥ 0.8.7.
     * Fails closed on older/unknown servers (the gauge has no data source there).
     */
    val contextUsageEnabled: Boolean = false,
    /** `interface.contextCost`: the breakdown shows the branch's cost. */
    val costEnabled: Boolean = false,
    /** `interface.currency`: the display currency for that cost; null means USD. */
    val currency: CurrencyConfig? = null,
    /**
     * Composer memory toggle. = MEMORIES USE+CREATE+UPDATE (the write set the inline
     * `set_memory`/`delete_memory` tools need) AND the agents endpoint's `memory` capability
     * AND the user not having opted out via `personalization.memories`. Mirrors web's
     * `useHasMemoryAccess` + `useAgentCapabilities().memoryEnabled` + opt-out check.
     */
    val memoryEnabled: Boolean = false,
    /**
     * The memory card's Manage action, which opens the Memories page. = MEMORIES USE+READ
     * (permissive). Independent of the user's own opt-out: the page is where they turn memories
     * back on.
     */
    val memoriesPageEnabled: Boolean = false,
    /**
     * Role half of the composer Skills toggle and the skill picker: SKILLS.USE, permissive until
     * the role loads (the drawer's shape). The agents `skills` capability half is folded in at
     * read time (`ChatUiState.isSkillsToolAvailable`), fail-closed.
     */
    val skillsEnabled: Boolean = true,
    /**
     * Mid-run steering (v0.8.8): whether `POST /api/agents/chat/steer` exists on this server.
     *
     * Fails closed, and unlike the HITL pause this one *can* fail closed safely. A pause is
     * self-proving — the server pushed it, and hiding the card would strand the run — whereas
     * steering must be offered before any server has said anything about it. Closed here means
     * the composer keeps queueing mid-run, which is what mobile did before steering existed and
     * works against every supported server.
     *
     * Consequence of the date-gate's coverage window: a server built from an upstream commit
     * newer than the app's pin resolves to a null `DetectedBackend`, so steering hides there
     * until the next sync. Documented in VERSION_GATES.md.
     */
    val steeringSupported: Boolean = false,
    /**
     * Whether the read-only subagent child-thread routes are worth offering (v0.8.8-rc2).
     *
     * **Fail-SAFE, not fail-closed**: true unless the server is KNOWN to predate them, because the
     * affordance has to be decided before anything is requested and an unplaceable server is the
     * population most likely to have the routes. It gates the affordance only — the repository
     * asks the same question again before it issues a request, and a 404 from the route is never
     * a verdict about the server (see VERSION_GATES.md).
     *
     * Needed at all because `on_subagent_update` is v0.8.6: a 0.8.6/0.8.7 server renders subagent
     * trace cards, so without this the "View thread" row would appear on exactly the servers that
     * cannot serve it.
     */
    val subagentThreadsSupported: Boolean = false,
    /**
     * Whether follow-ups queued during an agents run go to the server's queue (v0.8.8-rc2) rather
     * than the local drain.
     *
     * **Fail-closed, and decided by version rather than by probing.** rc1 already stamps
     * `generationCreatedAt` on the run, so every other precondition holds there, but it has no
     * queued-turns route: its chat router takes the POST as `/:endpoint` and fails it without a
     * 404, so no capability fallback can ever latch and each follow-up becomes a row that never
     * sends and blocks the queue behind it. Closed means the local drain, which every supported
     * server handles.
     */
    val serverQueueSupported: Boolean = false,
    /**
     * Whether the server queue takes a turn's code approval mode (`/queued-turns/v2`, v0.8.8).
     * Fail-closed for the same reason as [serverQueueSupported]: rc2-rc4 route that POST into the
     * chat router, which fails it without a 404. Closed keeps a turn with a mode in the local drain.
     */
    val serverQueueApprovalModeSupported: Boolean = false,
    /**
     * Whether the server restores an enforced agents spec on a queued turn
     * (`restoreAgentTriggerModelSpec`, v0.8.9-rc1). Below it the worker's re-post has no spec and
     * `enforce` refuses it, so under `enforce` a follow-up stays in the local drain. Fail-closed.
     */
    val serverQueueEnforcedAgentSpecSupported: Boolean = false,
    /**
     * Whether the server queues follow-ups and promotes steers in model-only chats too (0.9.0-rc1).
     * Fail-closed: older servers answer such a turn 501, and the local drain sends it.
     */
    val serverQueueModelOnlySupported: Boolean = false,
    /**
     * Whether `/queued-turns/v3` exists, the route a turn carrying `reasoningOverride` must use
     * (0.9.0-rc1): a replica that predates the field 404s it there instead of dropping the choice.
     */
    val serverQueueReasoningRouteSupported: Boolean = false,
    /**
     * Whether `GET /api/convos/:id/title/stream` exists (0.9.0-rc1): agent titles no longer ride the
     * chat stream, so a new chat follows its title there while the first reply streams.
     */
    val titleStreamSupported: Boolean = false,
    /**
     * Whether the server has retired the Assistants endpoints (0.9.0-rc1), so a chat on one opens
     * read-only ([ChatUiState.isConversationReadOnly]).
     */
    val retiredEndpointsReadOnly: Boolean = false,
    /**
     * Whether a message can be deleted (0.9.0-rc1): the server then re-parents its children, so
     * deleting one keeps the turns after it. Older servers get no Delete.
     */
    val messageDeletionSupported: Boolean = false,
    /** `GET|POST /api/convos/:id/files/exclusion` (0.9.0-rc1): a chat can leave its files out of later turns. */
    val fileExclusionSupported: Boolean = false,
    /** The delete dialog offers to move the chat's files to Trash. */
    val canTrashFiles: Boolean = false,
    /**
     * Whether a steer may ask the server to promote itself to a durable queued turn if the run ends
     * without applying it (`promoteLeftover`, v0.8.9). Fail-closed: older servers keep the
     * local re-home.
     */
    val steerPromotionSupported: Boolean = false,
    /**
     * Whether the server validates a saved agent's upload under the agent's provider rather than
     * `agents` (`resolveUploadEndpoint`, v0.8.8-rc3, #15763). Read by
     * [ChatUiState.fileConfigEndpoint].
     *
     * **Fail-open to `agents`**: only PRESENT turns it on. Resolving under the provider on a server
     * that still validates under `agents` refuses uploads the server would accept; the reverse
     * only lets through a file the server then rejects.
     */
    val providerScopedUploadsSupported: Boolean = false,
    /**
     * Whether the server keys a provider-less Bedrock `claude` id as Anthropic when it resolves a
     * `reasoningOverride` (v0.8.9, PRESENT only); an older one refuses the override for it.
     */
    val bareBedrockClaudeReasoning: Boolean = false,
    /**
     * Whether the server's `ThinkingLevel` takes `xhigh` (v0.8.9, PRESENT only), so a Gemini Hydrogen
     * model is offered its own levels; an older server refuses an `xhigh` override.
     */
    val thinkingLevelXhighSupported: Boolean = false,
    /**
     * Whether a turn sent without a `reasoningOverride` inherits the nearest user turn's on its
     * branch (v0.8.9, PRESENT only), so a Thinking pick holds for the rest of the conversation.
     */
    val reasoningLastsForConversation: Boolean = false,
    /**
     * The conversation whose trace `/availability` confirmed readable (v0.8.8-rc3).
     *
     * Held as the id rather than a Boolean so the entry point cannot survive a conversation
     * switch: the resolve is a network round trip, and a plain flag stays true across the gap
     * between leaving a traced conversation and the next answer arriving. Read through
     * [ChatUiState.traceViewerAvailable], which compares it to the conversation on screen.
     */
    val traceViewerConversationId: String? = null,
    /**
     * The detected backend version string (null while unresolved), for the handful of version
     * gates that live in pure state helpers rather than in a collector — currently the
     * shell-script MIME aliasing inside [ChatUiState.uploadRouteFor] and the .potx picker offer.
     * Written by the same `detectedBackend` collector that sets [steeringSupported].
     */
    val backendVersion: String? = null,
    /** Whether the server's parser extracts `.xlsm`/`.xlsb`, so they may route to text (`parsesMacroExcel`). */
    val macroExcelTextSupported: Boolean = false,
    /** Whether the server's parser extracts `.pptx`, so it may route to text (`parsesPptx`). */
    val pptxTextSupported: Boolean = false,
    /** Whether the admin's default file limits also apply to agents, Anthropic and custom endpoints. */
    val defaultFileLimitsCoverAll: Boolean = false,
)

/**
 * Feature gates that flow into the composer ([ChatInput] → [ChatToolsSheetContent]),
 * bundled so they thread as one value across Android and iOS. Each defaults to true
 * (shown) so a default-constructed bundle is fully permissive. Built by
 * [ChatUiState.chatInputGates]; see [ChatUiState.modelPickerShown] /
 * [ChatUiState.parametersEnabled] / [ChatUiState.toolbarShown] /
 * [ChatUiState.fileUploadEnabled] for the individual gating rules.
 */
@Immutable
data class ChatInputGates(
    val modelPickerShown: Boolean = true,
    val parametersEnabled: Boolean = true,
    /** Whether the tool controls show ([ChatUiState.toolbarShown]). */
    val showEphemeralTools: Boolean = true,
    val fileUploadEnabled: Boolean = true,
    /** Camera and Photos: off when the selected model is declared unable to read images. */
    val imageAttachEnabled: Boolean = true,
    /** Tools the active model spec turns on: shown on, and not switchable ([ChatUiState.lockedTools]). */
    val lockedTools: Set<String> = emptySet(),
    /** MCP servers the active model spec adds, likewise ([ChatUiState.lockedMcpServers]). */
    val lockedMcpServers: Set<String> = emptySet(),
)

/** Why [ChatUiState.toolbarShown] is false: an agent brings its own tools, a `hideBadgeRow` spec sets them. */
enum class ToolsHiddenReason { AGENT, SPEC }

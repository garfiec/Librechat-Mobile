package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.background.SubagentDigest
import com.garfiec.librechat.core.model.background.SubagentDigestKind
import com.garfiec.librechat.core.model.background.SubagentDigestNode
import com.garfiec.librechat.core.model.background.SubagentDigestStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.content.SubagentIdentity
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import kotlinx.serialization.json.JsonPrimitive

// A subagent card led by its agent's name and brief, a self-spawn's verb alone, a finished
// foreground call with its timeline, one still being briefed, and a background subagent's progress.

@PreviewNarrowScreens
@Composable
private fun SubagentCardsPreview() = SubagentCardsSurface(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun SubagentCardsGlassPreview() = SubagentCardsSurface(UiStyle.LIQUID_GLASS)

@Composable
private fun SubagentCardsSurface(style: UiStyle) {
    LibreChatTheme(darkTheme = false, uiStyle = style) {
        CompositionLocalProvider(LocalAgentNames provides mapOf("agent_research" to "Research assistant")) {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SubagentTraceCard(
                    persistedParts = emptyList(),
                    liveTrace = null,
                    toolCall = AgentToolCall(
                        id = "call_1",
                        name = "subagent",
                        args = JsonPrimitive(PREVIEW_ARGS),
                        output = "Done",
                        subagentIdentity = SubagentIdentity(subagentKind = "agent", subagentAgentId = "agent_research"),
                    ),
                )
                SubagentTraceCard(
                    persistedParts = null,
                    liveTrace = null,
                    toolCall = AgentToolCall(
                        id = "call_2",
                        name = "subagent",
                        args = JsonPrimitive("""{"prompt":"Draft the summary","subagent_type":"self"}"""),
                    ),
                )
                // A finished foreground call: its total time and the child's timeline with duration bars.
                SubagentTraceCard(
                    persistedParts = PREVIEW_CHILD_PARTS,
                    liveTrace = null,
                    toolCall = AgentToolCall(
                        id = "call_3",
                        name = "subagent",
                        args = JsonPrimitive(PREVIEW_ARGS),
                        output = "Done",
                        runStepDurationMs = 80_000,
                        subagentIdentity = SubagentIdentity(subagentKind = "agent", subagentAgentId = "agent_research"),
                    ),
                )
                // The parent still writing the call: "Writing the brief…" before the child starts.
                SubagentTraceCard(
                    persistedParts = null,
                    liveTrace = null,
                    toolCall = AgentToolCall(id = "call_4", name = "subagent"),
                    callComplete = false,
                    briefing = true,
                )
                SubagentProgressBlock(digest = PREVIEW_DIGEST, settled = false)
            }
        }
    }
}

private const val PREVIEW_ARGS = """{"intent":"Comparing three hosting plans",""" +
    """"prompt":"Compare pricing and limits of the three plans the user listed, then recommend one.",""" +
    """"subagent_type":"agent_research"}"""

private fun node(
    path: String,
    kind: SubagentDigestKind,
    status: SubagentDigestStatus,
    ms: Long,
    label: String? = null,
    name: String? = null,
    summary: String? = null,
    chars: Long? = null,
) = SubagentDigestNode(path, kind, status = status, name = name, label = label, ms = ms, chars = chars, summary = summary)

private val PREVIEW_DIGEST = SubagentDigest(
    turns = 5,
    tools = 9,
    errors = 1,
    nodes = listOf(
        node("1-3", SubagentDigestKind.RANGE, SubagentDigestStatus.OK, 41_000, summary = "web_search ×4, text +1 more"),
        node("4", SubagentDigestKind.TURN, SubagentDigestStatus.OK, 12_400, label = "Read the pricing pages", summary = "fetch ×2"),
        node("5", SubagentDigestKind.TURN, SubagentDigestStatus.RUNNING, 8_100),
        node("5.1", SubagentDigestKind.TOOL, SubagentDigestStatus.ERROR, 3_200, label = "Totalling yearly costs", name = "execute_code"),
        node("5.2", SubagentDigestKind.TEXT, SubagentDigestStatus.RUNNING, 4_900, chars = 1_820),
    ),
    thinking = false,
)

private fun childCall(name: String, intent: String, ms: Long) = MessageContentPart(
    type = ContentType.TOOL_CALL,
    toolCall = AgentToolCall(name = name, args = JsonPrimitive("""{"intent":"$intent"}"""), output = "ok", runStepDurationMs = ms),
)

private val PREVIEW_CHILD_PARTS = listOf(
    childCall("web_search", "Searching for plan pricing", 6_200),
    childCall("fetch", "Reading the pricing pages", 14_800),
    MessageContentPart(type = ContentType.TEXT, text = "Comparing the three plans."),
    childCall("execute_code", "Totalling yearly costs", 3_100),
    MessageContentPart(type = ContentType.TEXT, text = "Plan B is the best value for the stated limits."),
)

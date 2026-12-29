package com.garfiec.librechat.core.common

object EndpointConstants {
    const val AGENTS = "agents"
}

object ToolConstants {
    /** The chat's one web-search control, which runs LibreChat's search tool or the provider's
     *  built-in search, never both (`feature/chat`'s `WebSearchRoute`); also the tool's own name. */
    const val WEB_SEARCH = "web_search"

    /** Google Gemini "URL Context" grounding (v0.8.7). A Google-only model parameter,
     *  sibling of [WEB_SEARCH] — backed by `modelParameters.urlContext`, not `enabledTools`. */
    const val URL_CONTEXT = "url_context"
    const val CODE_INTERPRETER = "code_interpreter"

    /** Inline memory tools (`set_memory`/`delete_memory`). Doubles as the `memory` agent
     *  capability key and the `ephemeralAgent.memory` request flag. */
    const val MEMORY = "memory"

    /** The two inline memory tools, matched EXACTLY and case-sensitively on the tool's own name
     *  (upstream `Part.tsx` routes on `toolCall.name === 'set_memory' || … 'delete_memory'`), so
     *  an MCP tool whose name merely contains "memory" is not drawn as a memory write.
     *  Registered in scripts/mirrors.json. */
    const val SET_MEMORY = "set_memory"
    const val DELETE_MEMORY = "delete_memory"

    /** A step a remote (A2A) agent says it took, and the files it sent back. Neither ran here. */
    const val A2A_STEP = "a2a_step"
    const val A2A_FILES = "a2a_files"

    /** The `skills` agent capability key: without it the server injects no skills into any run
     *  (upstream `resolveAgentScopedSkillIds`). Doubles as the `ephemeralAgent.skills` flag. */
    const val SKILLS = "skills"

    /** The `artifacts` agent capability key and the chat's Artifacts toggle, sent as
     *  `ephemeralAgent.artifacts` with a mode, not a boolean. */
    const val ARTIFACTS = "artifacts"

    /** The Artifact Library's agent capability key and its marker in `agent.tools`. */
    const val ARTIFACT_TOOLS = "artifact_tools"
    const val FILE_SEARCH = "file_search"
    const val EXECUTE_CODE = "execute_code"
    const val PROGRAMMATIC_TOOLS = "programmatic_tools"
    const val DEFERRED_TOOLS = "deferred_tools"

    /** Server-side retrieval tool (`retrieval` / RAG). Renders the same sources card as
     *  [FILE_SEARCH] — both carry their citations in the attachment's `file_search` payload. */
    const val RETRIEVAL = "retrieval"

    /** Sandbox "bash tool" — runs a shell command whose `code` arg is the command line.
     *  Routed to the code-execution card (matches upstream `BashCall`, `commandField="code"`). */
    const val BASH_TOOL = "bash_tool"

    /** Programmatic tool calling: the agent emits Python (`run_tools_with_code`) or bash
     *  (`run_tools_with_bash`) that orchestrates other tools. Both surface a `code` arg and
     *  render as the code-execution card, like upstream ExecuteCode/BashCall. */
    const val PROGRAMMATIC_TOOL_CALLING = "run_tools_with_code"
    const val BASH_PROGRAMMATIC_TOOL_CALLING = "run_tools_with_bash"

    /** Prefix of the agent-handoff tool a supervisor emits to transfer control to a named
     *  child agent (`lc_transfer_to_<agent>`). Rendered as an agent-handoff row (upstream
     *  `AgentHandoff`). */
    const val LC_TRANSFER_TO_PREFIX = "lc_transfer_to_"

    /** Prefix of a model spec's graph id as a handoff target (upstream `MODEL_SPEC_AGENT_PREFIX`). */
    const val MODEL_SPEC_AGENT_PREFIX = "model_spec__"

    /**
     * The clarifying-question tool an agent calls to pause the run on the user (v0.8.8 HITL).
     *
     * The same literal as the interrupt discriminator
     * ([com.garfiec.librechat.core.model.PendingActionTypes.ASK_USER_QUESTION] on the mobile side)
     * — upstream keys the tool, the interrupt payload and the content part on one string by
     * design. Named here too because this is where a tool *name* is matched.
     */
    const val ASK_USER_QUESTION = "ask_user_question"

    /** The `subagent` tool a parent agent invokes to delegate to a child agent
     *  (v0.8.6). Matches upstream `Constants.SUBAGENT`; used to correlate live
     *  `on_subagent_update` traces to their parent tool_call and to render the
     *  subagent trace card. */
    const val SUBAGENT = "subagent"
}

object ChatLayoutConstants {
    const val THREAD = "thread"
    const val TWO_SIDED = "two_sided"
}

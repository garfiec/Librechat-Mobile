package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.EndpointConstants

/**
 * How a composer attachment is delivered to the model.
 *
 * Both modes are the same multipart upload; only the `tool_resource` form field differs.
 * See `client/src/hooks/Files/useFileHandling.ts` upstream.
 */
enum class UploadRoute {
    /** Sent to the provider natively — no `tool_resource` field. This is what mobile has always done. */
    PROVIDER,

    /** `tool_resource=context` — the server extracts the document to text and injects it each turn. */
    TEXT,

    /**
     * `tool_resource=execute_code` — the file goes to the code environment, not the model. Only ever
     * the user's explicit pick ("Upload to Code Environment", legacy upload UX); never chosen by
     * [resolveUploadRoute] and never offered by the per-file routing sheet.
     */
    CODE,

    /**
     * `tool_resource=file_search` — the server embeds the file for retrieval, and the turn reads it
     * through the File Search tool. Only ever the user's pick in the per-file routing sheet; never
     * chosen by [resolveUploadRoute] (web offers it as an opt-in too).
     */
    FILE_SEARCH,
}

/**
 * The `tool_resource` form field an upload in this mode carries; null for the native provider path,
 * where upstream sends no such field at all.
 */
fun UploadRoute.toolResource(): String? = when (this) {
    UploadRoute.PROVIDER -> null
    UploadRoute.TEXT -> "context"
    UploadRoute.CODE -> "execute_code"
    UploadRoute.FILE_SEARCH -> "file_search"
}

/**
 * Providers that accept documents natively in the agent system.
 *
 * Verbatim mirror of `documentSupportedProviders` in upstream
 * `packages/data-provider/src/schemas.ts`, including its deliberate omissions.
 *
 * `azureOpenAI` is absent upstream because it only takes documents with `useResponsesApi`
 * enabled, which upstream handles in the two menu components rather than in the set. Since
 * v0.8.8-rc4 that input is no longer the raw toggle but a server-policy resolution
 * (`resolveEffectiveUseResponsesApi` over `/api/endpoints` `responsesApiRouting`), so modelling it
 * would mean mirroring that policy too. We choose not to model the corner — an Azure document
 * therefore routes to text, which works, rather than to a path that depends on a per-agent toggle
 * and a deployment policy.
 *
 * This set is a hardcoded mirror because the server never serves it. It has changed roughly
 * every seven weeks and is net growing, so treat it as structurally behind the server: an
 * unknown name must fail toward [UploadRoute.PROVIDER], never toward text.
 */
private val DOCUMENT_SUPPORTED_PROVIDERS: Set<String> = setOf(
    "anthropic",
    "openAI",
    "bedrock",
    "custom",
    "google",
    "vertexai",
    "mistralai",
    "mistral",
    "deepseek",
    "moonshot",
    "openrouter",
    "xai",
)

/**
 * data-provider `isDocumentSupportedProvider`, as the v0.8.8 file-config resolution runs it
 * (case-insensitive). Routing uses the version-gated [isDocumentSupported] instead.
 */
internal fun isDocumentSupportedProvider(name: String): Boolean =
    DOCUMENT_SUPPORTED_PROVIDERS.any { it.equals(name, ignoreCase = true) }

/**
 * MIME types Bedrock accepts as native document blocks — the keys of upstream's
 * `bedrockDocumentFormats` (`packages/data-provider/src/file-config.ts`). The values there are
 * Converse API `format` strings the client never needs.
 */
private val BEDROCK_DOCUMENT_MIME_TYPES: Set<String> = setOf(
    "application/pdf",
    "text/csv",
    "application/csv",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.ms-excel",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "text/html",
    "text/plain",
    "text/markdown",
)

/**
 * Verbatim mirror of upstream's `mimeTypeAliases`. The server normalises these on receipt, so the
 * router must apply them *before* any lookup or `text/x-markdown` misses the Bedrock table.
 *
 * The two shell-script entries landed in v0.8.8-rc1 (upstream 5e464bc93078): Chrome on Linux
 * reports `.sh` as `application/x-shellscript` (freedesktop shared-mime-info) and libmagic as
 * `text/x-shellscript`. A PRE-rc1 server does not normalise them and rejects the raw type at
 * upload, so [normalizeMimeType] applies these two only when the detected server is ≥ 0.8.8-rc1
 * — see [SHELL_SCRIPT_MIME_ALIASES]. The later rows need no gate: their sources route the same on
 * an older server (text that reads as text, or a type [isTextExtractable] gates itself).
 */
private val MIME_TYPE_ALIASES: Map<String, String> = mapOf(
    "application/x-zip-compressed" to "application/zip",
    "text/x-python-script" to "text/x-python",
    "text/x-markdown" to "text/markdown",
    "application/x-shellscript" to "application/x-sh",
    "text/x-shellscript" to "application/x-sh",
    "text/vbscript" to "text/plain",
    "text/vbs" to "text/plain",
    "text/x-vbscript" to "text/plain",
    "application/x-vbscript" to "text/plain",
    "text/x-vb" to "text/plain",
    "text/x-basic" to "text/plain",
    "text/x-rst" to "text/plain",
    "text/prs.fallenstein.rst" to "text/plain",
    "text/vnd.typst" to "text/plain",
    "text/x-typst" to "text/plain",
    "text/x-ms-regedit" to "text/plain",
    "application/jsonl" to "text/plain",
    "application/jsonlines" to "text/plain",
    "application/x-jsonlines" to "text/plain",
    "application/ndjson" to "text/plain",
    "application/x-ndjson" to "text/plain",
    "application/vnd.ms-excel.sheet.macroenabled.12" to "application/vnd.ms-excel.sheet.macroEnabled.12",
    "application/vnd.ms-excel.sheet.binary.macroenabled.12" to "application/vnd.ms-excel.sheet.binary.macroenabled.12",
    "application/x-msg" to "application/vnd.ms-outlook",
)

/**
 * Platform-reported MIME strings rewritten to a name the server knows. **Deliberately NOT part of
 * [MIME_TYPE_ALIASES] and deliberately NOT in `scripts/mirrors.json`.**
 *
 * Upstream's alias table targets what a *browser* reports — freedesktop shared-mime-info and
 * libmagic — because that is the only client it has. Android's `DocumentsProvider` reports `.sh`
 * as `text/x-sh`, a spelling that appears nowhere upstream: not in the alias table, not in
 * `fullMimeTypesList`, not in the accept regexes. The server therefore answers the upload
 * 415 `Unsupported file type: text/x-sh`, and no amount of mirroring fixes it — there is nothing
 * upstream to mirror. Adding the row to the mirrored map instead would make every future
 * `check-mirrors.py` run report a phantom drift against a table upstream will never contain.
 *
 * **Not version-gated, unlike [SHELL_SCRIPT_MIME_ALIASES].** The target here is the canonical
 * `application/x-sh`, which upstream has listed in `fullMimeTypesList` since well before this
 * sync's baseline — verified present at v0.8.6, v0.8.7 and at the commit that introduced the
 * shellscript aliases (`packages/data-provider/src/file-config.ts`, and `sh: 'application/x-sh'`
 * in the extension map beside it). Every supported server accepts it, so there is no older
 * behaviour to preserve. The shellscript rows need their gate because their targets only became
 * *aliases* at rc1; this row's target was always a first-class type.
 *
 * Applied ahead of the mirrored table so a platform spelling reaches the same canonical name a
 * browser's would, and applied to the type actually sent on the wire — otherwise the router
 * decides against one string while the multipart part carries another.
 */
private val PLATFORM_MIME_NORMALIZATION: Map<String, String> = mapOf(
    // Android DocumentsProvider for `.sh`. Probed against a live rc1 server: `text/x-sh` 415s;
    // `application/x-sh` passes the gate.
    "text/x-sh" to "application/x-sh",
)

/**
 * The MIME type to *send* for a file the platform reported as [mimeType].
 *
 * Only [PLATFORM_MIME_NORMALIZATION] applies here. The upstream aliases are deliberately left
 * alone: the server normalises those itself on receipt and every one of them already clears the
 * upload gate, so rewriting them on the wire would change what the server records for no reason.
 *
 * MIME parameters are preserved — this rewrites a type, it does not sanitise a header.
 */
fun uploadMimeType(mimeType: String?): String? {
    val raw = mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: return mimeType
    val bare = raw.substringBefore(';').trim()
    val normalized = PLATFORM_MIME_NORMALIZATION[bare] ?: return raw
    val params = raw.substringAfter(';', missingDelimiterValue = "")
    return if (params.isEmpty()) normalized else "$normalized;$params"
}

/**
 * The [MIME_TYPE_ALIASES] keys whose aliasing is version-gated at ≥ 0.8.8-rc1. On an older or
 * UNKNOWN server the raw type passes through unaliased, restoring the pre-alias behaviour:
 * `application/x-shellscript` reads as an unknown application-tree type and fails toward
 * [UploadRoute.PROVIDER] (this file's doctrine for anything uncertain), while
 * `text/x-shellscript` keeps the text/-tree extractability it has always had — only its
 * canonical name changes with the gate, not its outcome.
 */
private val SHELL_SCRIPT_MIME_ALIASES: Set<String> = setOf(
    "application/x-shellscript",
    "text/x-shellscript",
)

/** First server version that normalises [SHELL_SCRIPT_MIME_ALIASES] on receipt. */
private const val SHELL_SCRIPT_ALIAS_MIN_VERSION = "0.8.8-rc1"

/**
 * First server version whose `isDocumentSupportedProvider` lower-cases both sides. An rc-granular
 * threshold on purpose: `"0.8.8"` would exclude every rc, and the change landed in rc3 — at rc2
 * `schemas.ts` still reads `documentSupportedProviders.has(provider ?? '')`, case-sensitively.
 */
private const val CASE_INSENSITIVE_PROVIDER_MIN_VERSION = "0.8.8-rc3"

/**
 * `.xlsm`/`.xlsb` in both casings upstream's `macro[Ee]nabled` matches. A server without
 * [parsesMacroExcel] has no parser for them and reads the bytes as UTF-8 text instead.
 */
private val MACRO_EXCEL_MIME_TYPES: Set<String> = setOf(
    "application/vnd.ms-excel.sheet.macroEnabled.12",
    "application/vnd.ms-excel.sheet.macroenabled.12",
    "application/vnd.ms-excel.sheet.binary.macroEnabled.12",
    "application/vnd.ms-excel.sheet.binary.macroenabled.12",
)

/** First server version whose document parser extracts [MACRO_EXCEL_MIME_TYPES]. */
private const val MACRO_EXCEL_MIN_VERSION = "0.9.0-rc1"

/**
 * The day after `.xlsb` (8d1f4c59c) landed, the later of the two parser commits: a same-day dev
 * build must read as lacking the parser, or it would be sent the workbook's bytes as text.
 */
private const val MACRO_EXCEL_LANDED = "2026-12-04"

/** Whether [detected]'s document parser extracts `.xlsm`/`.xlsb`, for [isTextExtractable]. */
fun parsesMacroExcel(detected: DetectedBackend?): Boolean =
    BackendVersion.supportsFeature(detected, MACRO_EXCEL_MIN_VERSION, MACRO_EXCEL_LANDED)

/** `.pptx`; a server without [parsesPptx] has no parser for it and reads the ZIP's bytes as UTF-8 text. */
private const val PPTX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

/** First server version whose document parser extracts [PPTX_MIME_TYPE]. */
private const val PPTX_MIN_VERSION = "0.9.0-rc1"

/** The day after the parser (33b85311b) landed, for the reason [MACRO_EXCEL_LANDED] gives. */
private const val PPTX_LANDED = "2026-12-23"

/** Whether [detected]'s document parser extracts `.pptx`, for [isTextExtractable]. */
fun parsesPptx(detected: DetectedBackend?): Boolean =
    BackendVersion.supportsFeature(detected, PPTX_MIN_VERSION, PPTX_LANDED)

/**
 * The excel MIME variants upstream matches with `excelMimeTypes`, which is one leg of
 * `documentParserMimeTypes`.
 */
private val EXCEL_MIME_TYPES: Set<String> = MACRO_EXCEL_MIME_TYPES + setOf(
    "application/vnd.ms-excel",
    "application/msexcel",
    "application/x-msexcel",
    "application/x-ms-excel",
    "application/x-excel",
    "application/x-dos_ms_excel",
    "application/xls",
    "application/x-xls",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
)

/**
 * `documentParserMimeTypes` upstream — the types the built-in parser can turn into text without
 * any OCR service configured.
 *
 * Deliberately *not* gated on whether OCR is configured: that lives in server-side `appConfig` and
 * is exposed by no endpoint. It doesn't need to be, because upstream's own guard is
 * `shouldUseDocumentParser = !shouldUseConfiguredOCR && documentParserMimeTypes.some(...)`
 * (`api/server/services/Files/process.js`) — the parser is precisely the no-OCR fallback, so these
 * types extract either way.
 */
private val DOCUMENT_PARSER_MIME_TYPES: Set<String> = EXCEL_MIME_TYPES + setOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.text",
)

/**
 * Types outside the `text` tree whose bytes really are text, so upstream's `parseText` fallback — a raw UTF-8
 * `readFile` with no binary sniff — produces something a model can read.
 *
 * Everything absent from this set and from [DOCUMENT_PARSER_MIME_TYPES] stays on
 * [UploadRoute.PROVIDER] *even though upstream's `defaultTextMimeTypes` would accept it*: that
 * pattern is the single regex `^[\w.-]+/[\w.-]+$`, which matches every well-formed MIME type. A
 * zip or an mp4 routed to text is decoded as UTF-8, stored, token-counted and injected into every
 * turn — silent garbage, where the provider would have returned a visible error.
 */
private val TEXTUAL_APPLICATION_MIME_TYPES: Set<String> = setOf(
    "application/json",
    "application/xml",
    "application/yaml",
    "application/sql",
    "application/csv",
    "application/typescript",
    "application/x-sh",
    "application/vnd.coffeescript",
)

/**
 * Endpoints that name a *container* rather than a provider. On these, [resolveUploadRoute] can say
 * nothing until the real provider is resolved (for agents, by fetching the agent), so an
 * unresolved one must behave exactly as mobile does today: everything to the provider.
 */
private val OPAQUE_ENDPOINTS: Set<String> = setOf(
    EndpointConstants.AGENTS,
    "assistants",
    "azureAssistants",
)

/**
 * Strips MIME parameters (`text/plain; charset=utf-8`) and applies upstream's alias table.
 *
 * Runs [PLATFORM_MIME_NORMALIZATION] first, then upstream's table.
 *
 * @param serverVersion the detected backend version, gating the aliases that only newer servers
 *   normalise ([SHELL_SCRIPT_MIME_ALIASES]). Null means unknown and fails toward NOT aliasing.
 */
private fun normalizeMimeType(mimeType: String?, serverVersion: String? = null): String? {
    val reported = mimeType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // Platform spellings first, so the router decides against the same canonical name the upload
    // will actually carry ([uploadMimeType]).
    val bare = PLATFORM_MIME_NORMALIZATION[reported] ?: reported
    if (bare in SHELL_SCRIPT_MIME_ALIASES &&
        (serverVersion == null || !BackendVersion.isCompatibleOrNewer(serverVersion, SHELL_SCRIPT_ALIAS_MIN_VERSION))
    ) {
        return bare
    }
    return MIME_TYPE_ALIASES[bare] ?: bare
}

/**
 * Upstream lower-cases exactly one provider name before comparing
 * (`isProviderAttachType`, `client/src/utils/files.ts`). Copied narrowly rather than blanket-lowered:
 * the literal comparisons downstream ([isProviderCapable]) are still case-SENSITIVE upstream, so
 * normalising here would diverge from them. Only the document-support test is case-insensitive —
 * see [isDocumentSupported].
 */
private fun canonicalProvider(name: String?): String? {
    val trimmed = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (trimmed.lowercase() == "openrouter") "openrouter" else trimmed
}

/**
 * The provider identity the route is decided against, mirroring upstream's `provider || endpoint`.
 *
 * Returns null when it cannot be known — no endpoint at all, or an [OPAQUE_ENDPOINTS] entry whose
 * real provider hasn't been resolved. `agents` is the default endpoint on mobile
 * (`ModelSelectionState.selectedEndpoint`), and the agent *list* response omits `provider`
 * entirely, so this null case is reached routinely rather than exceptionally.
 */
private fun effectiveProvider(endpoint: String?, agentProvider: String?): String? {
    canonicalProvider(agentProvider)?.let { return it }
    val ep = endpoint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (OPAQUE_ENDPOINTS.any { it.equals(ep, ignoreCase = true) }) return null
    return canonicalProvider(ep)
}

/**
 * True when nothing in the current selection identifies the provider that will receive the file —
 * no endpoint at all, or an [OPAQUE_ENDPOINTS] entry whose agent provider has not resolved.
 *
 * [resolveUploadRoute] answers PROVIDER here, which is what mobile has always done. A *prompt*
 * cannot reuse that answer: "unknown" is not "the provider takes it natively and nothing else",
 * and presenting it as a settled single-mode file both states something this side cannot know and
 * withholds the choice the user asked to be given.
 */
fun isProviderUnknown(
    endpoint: String?,
    endpointType: String? = null,
    agentProvider: String? = null,
): Boolean = effectiveProvider(endpoint, agentProvider) == null &&
    canonicalProvider(endpointType) == null

/**
 * Mirrors `isDocumentSupportedProvider`, which upstream made case-insensitive in v0.8.8-rc3 — it
 * lower-cases BOTH sides, which is why the set keeps its `openAI` spelling rather than being
 * normalised at rest.
 *
 * Version-gated, because this predicate is not the client's alone: the server's own document,
 * audio and video encoders run it too (`packages/api/src/files/encode/document.ts` returns an
 * EMPTY document list when it is false), so an rc2-or-older server still comparing
 * case-sensitively drops the file out of the LLM payload with no error and no text fallback.
 *
 * Fails CLOSED on an unknown version — the opposite of the memory-key gate, and for the reason
 * that decides every such gate: guessing case-sensitive costs a mixed-case provider server-side
 * text extraction, which is visible and recoverable, while guessing case-insensitive costs the
 * document entirely and says nothing.
 */
private fun isDocumentSupported(name: String?, serverVersion: String? = null): Boolean {
    val provider = name ?: return false
    val caseInsensitive = serverVersion != null &&
        BackendVersion.isCompatibleOrNewer(serverVersion, CASE_INSENSITIVE_PROVIDER_MIN_VERSION)
    return if (caseInsensitive) isDocumentSupportedProvider(provider) else provider in DOCUMENT_SUPPORTED_PROVIDERS
}

/**
 * Whether the provider can take [mimeType] natively, mirroring `isProviderDocSupported` in
 * upstream's `client/src/components/Chat/Input/Files/DragDropModal.tsx`.
 *
 * The `supportsImageDocVideoAudio` test below is this file's own, and is `google || openrouter`.
 * rc3 introduced upstream's equivalent — `isMediaSupportedProvider`, over a `mediaSupportedProviders`
 * set of google, vertexai and openrouter, matched case-insensitively — which ADDS vertexai, so from
 * rc3 this no longer mirrors upstream.
 *
 * Deliberately not ported. Video and audio never route to text under this router anyway (see
 * [TEXTUAL_APPLICATION_MIME_TYPES]), so routing is unaffected; the one surface that can see the
 * difference is the manual picker's capability probe, which withholds a native video/audio attach
 * for vertexai that an rc3 server would accept.
 */
fun isProviderCapable(
    mimeType: String?,
    endpoint: String?,
    endpointType: String? = null,
    agentProvider: String? = null,
    serverVersion: String? = null,
): Boolean {
    val mime = normalizeMimeType(mimeType, serverVersion) ?: return false
    val provider = effectiveProvider(endpoint, agentProvider)
    val type = canonicalProvider(endpointType)

    if (!isDocumentSupported(provider, serverVersion) && !isDocumentSupported(type, serverVersion)) {
        // Non-document providers still take images natively, and nothing else.
        return mime.startsWith("image/")
    }

    val supportsImageDocVideoAudio = provider == "google" || provider == "openrouter"
    if (supportsImageDocVideoAudio) {
        return mime.startsWith("image/") ||
            mime.startsWith("video/") ||
            mime.startsWith("audio/") ||
            mime == "application/pdf"
    }

    val isBedrock = provider == "bedrock" || type == "bedrock"
    if (isBedrock) {
        return mime.startsWith("image/") || mime in BEDROCK_DOCUMENT_MIME_TYPES
    }

    return mime.startsWith("image/") || mime == "application/pdf"
}

/**
 * Whether the server can demonstrably turn [mimeType] into text — the built-in document parser's
 * types plus genuinely textual ones. Public because the manual picker has to know whether text is
 * a real second option for a file, not just whether the router happened to choose it.
 *
 * This is a hardcoded mirror and will be wrong for an admin who narrowed
 * `fileConfig.text.supportedMimeTypes`: `GET /api/files/config` returns their raw block, the
 * built-in defaults are `RegExp` arrays that cannot cross JSON, and `mergeFileConfig` only ever
 * runs server-side. Such a file routes to text and comes back as a generic 500.
 */
fun isTextExtractable(
    mimeType: String?,
    serverVersion: String? = null,
    macroExcelParsed: Boolean = false,
    pptxParsed: Boolean = false,
): Boolean {
    val mime = normalizeMimeType(mimeType, serverVersion) ?: return false
    if (mime in MACRO_EXCEL_MIME_TYPES && !macroExcelParsed) return false
    if (mime == PPTX_MIME_TYPE) return pptxParsed
    return mime.startsWith("text/") ||
        mime in DOCUMENT_PARSER_MIME_TYPES ||
        mime in TEXTUAL_APPLICATION_MIME_TYPES
}

/**
 * Picks the delivery mode for one attachment.
 *
 * The rule in one line: **text only where the provider can't take the file natively and the server
 * can demonstrably extract it.** Everything else — unknown provider, unknown type, zip,
 * epub, video, audio, a type only a newer server parses — stays on [UploadRoute.PROVIDER], which is byte-for-byte what mobile does
 * today. That makes this change a strict superset of current behaviour: the only files whose
 * treatment changes are ones the provider would have rejected or silently dropped.
 *
 * @param endpointType the `type` of a custom endpoint (`"custom"`), where [endpoint] is only the
 *   admin's display label ("Groq", "LiteLLM") and carries no provider meaning.
 * @param agentProvider the selected agent's `provider`, which must come from `GET /api/agents/:id`
 *   — the list response omits the field.
 */
fun resolveUploadRoute(
    mimeType: String?,
    endpoint: String?,
    endpointType: String? = null,
    agentProvider: String? = null,
    serverVersion: String? = null,
    macroExcelParsed: Boolean = false,
    pptxParsed: Boolean = false,
): UploadRoute {
    val mime = normalizeMimeType(mimeType, serverVersion) ?: return UploadRoute.PROVIDER

    // An unresolvable provider means we'd be guessing; today's behaviour is the safe guess.
    if (isProviderUnknown(endpoint, endpointType, agentProvider)) return UploadRoute.PROVIDER

    if (isProviderCapable(mime, endpoint, endpointType, agentProvider, serverVersion)) return UploadRoute.PROVIDER
    return if (isTextExtractable(mime, serverVersion, macroExcelParsed, pptxParsed)) {
        UploadRoute.TEXT
    } else {
        UploadRoute.PROVIDER
    }
}

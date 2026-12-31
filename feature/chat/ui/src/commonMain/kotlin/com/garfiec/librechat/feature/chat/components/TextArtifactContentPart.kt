package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactButton
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactSegment
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactType
import com.garfiec.librechat.feature.chat.components.artifact.IncompleteArtifact
import com.garfiec.librechat.feature.chat.components.artifact.InlineArtifactStrategy
import com.garfiec.librechat.feature.chat.components.artifact.InlineMarkdownArtifact
import com.garfiec.librechat.feature.chat.components.artifact.InlineSvgArtifact
import com.garfiec.librechat.feature.chat.components.artifact.InlineSvgSurface
import com.garfiec.librechat.feature.chat.components.artifact.LocalAddArtifactToHomeScreen
import com.garfiec.librechat.feature.chat.components.artifact.LocalInlineArtifactPrefs
import com.garfiec.librechat.feature.chat.components.artifact.LocalMermaidRenderCache
import com.garfiec.librechat.feature.chat.components.artifact.LocalMessageArtifacts
import com.garfiec.librechat.feature.chat.components.artifact.LocalOpenArtifact
import com.garfiec.librechat.feature.chat.components.artifact.MessageArtifacts
import com.garfiec.librechat.feature.chat.components.artifact.detectArtifacts
import com.garfiec.librechat.feature.chat.components.artifact.groupArtifactVersions
import com.garfiec.librechat.feature.chat.components.artifact.isCacheableMermaid
import com.garfiec.librechat.feature.chat.components.artifact.mermaidCacheKey
import com.garfiec.librechat.feature.chat.components.artifact.selectInlineArtifactStrategy
import com.garfiec.librechat.feature.chat.components.artifact.shouldRenderInlineArtifact
import com.garfiec.librechat.feature.chat.components.artifact.usesWebGl
import com.garfiec.librechat.feature.chat.util.withoutTrailingPartialUiMarker

// ─── TextContentPart ────────────────────────────────────────────────

@Composable
internal fun TextContentPart(
    text: String,
    modifier: Modifier = Modifier,
    fontSizeMultiplier: Float = 1.0f,
    useKatex: Boolean = false,
    searchQuery: String? = null,
    searchFocusedOccurrence: Int = -1,
    onFocusedOccurrencePosition: ((LayoutCoordinates, Rect) -> Unit)? = null,
    // True while rendering the live reply bubble. Must reach every MarkdownContent below (or the
    // per-delta Loading flash and LRU pollution documented in CachedMarkdown return) and gates
    // inline artifact previews to buttons (see shouldRenderInlineArtifact).
    streaming: Boolean = false,
    // Renders the live streaming cursor after this part's content — see StreamingCursor.kt. Exactly
    // one cursor is emitted: the trailing text segment places it inline or falls back to a block
    // cursor itself, so it is only drawn here when the tail is an artifact card.
    trailingCursor: Boolean = false,
) {
    if (text.isBlank()) return

    // A marker still being written (`\ui{ab`) would flash as text until its brace arrives.
    val shown = if (streaming) withoutTrailingPartialUiMarker(text) else text
    val places = LocalMessageArtifacts.current.takeUnless { streaming }
    val segments = remember(shown, places) {
        val found = detectArtifacts(shown)
        if (places == null) found else found.map { it.placedBy(places) }
    }
    val hasArtifacts = remember(segments) { segments.any { it is ArtifactSegment.ArtifactReference } }

    if (!hasArtifacts) {
        UiMarkedMarkdownContent(
            text = shown,
            fontSizeMultiplier = fontSizeMultiplier,
            useKatex = useKatex,
            searchQuery = searchQuery,
            searchFocusedOccurrence = searchFocusedOccurrence,
            onFocusedOccurrencePosition = onFocusedOccurrencePosition,
            streaming = streaming,
            trailingCursor = trailingCursor,
            modifier = modifier,
        )
    } else {
        val versionMap = remember(segments) { groupArtifactVersions(segments) }
        val inlinePrefs = LocalInlineArtifactPrefs.current
        val openArtifact = LocalOpenArtifact.current
        val addToHomeScreen = LocalAddArtifactToHomeScreen.current
        // Per-segment occurrence base offsets. Complete artifacts contribute none; incomplete ones
        // contribute their source's occurrences, since they always render it — see the
        // SearchMatchEnumeration render-order contract, whose countArtifactOccurrences is shared
        // with the ViewModel-side walk so the two can never disagree.
        // Computed once per (segments, query): the per-segment countMarkdownOccurrences re-parses
        // markdown, so keeping it off recomposition matters.
        val textOffsets = remember(segments, searchQuery) {
            IntArray(segments.size).also { offsets ->
                if (!searchQuery.isNullOrBlank()) {
                    var acc = 0
                    segments.forEachIndexed { i, segment ->
                        offsets[i] = acc
                        acc += when (segment) {
                            is ArtifactSegment.Text -> countUiMarkedOccurrences(segment.text, searchQuery)
                            is ArtifactSegment.ArtifactReference ->
                                countArtifactOccurrences(segment.artifact, searchQuery)
                        }
                    }
                }
            }
        }
        val tailIsText = segments.lastOrNull() is ArtifactSegment.Text
        // An artifact's own fences aren't reply code blocks (web renders the artifact, not them).
        val runBases = rememberCodeRunBases(segments) { segments.map { (it as? ArtifactSegment.Text)?.text } }
        Column(modifier = modifier) {
            segments.forEachIndexed { index, segment ->
                when (segment) {
                    is ArtifactSegment.Text -> ProvideCodeRunBase(runBases, index) {
                        UiMarkedMarkdownContent(
                            text = segment.text,
                            fontSizeMultiplier = fontSizeMultiplier,
                            useKatex = useKatex,
                            searchQuery = searchQuery,
                            searchFocusedOccurrence = searchFocusedOccurrence - textOffsets[index],
                            onFocusedOccurrencePosition = onFocusedOccurrencePosition,
                            streaming = streaming,
                            trailingCursor = trailingCursor && index == segments.lastIndex,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is ArtifactSegment.ArtifactReference -> {
                        // An artifact's own fences are not reply code blocks: no Run, no index.
                        ProvideCodeRunPart(part = null) {
                            val versions = versionMap[segment.artifact.identifier] ?: listOf(segment.artifact)
                            Spacer(modifier = Modifier.height(8.dp))
                            if (!segment.artifact.isComplete) {
                                // Truncated or still streaming: show source, never a collapsed button and
                                // never a WebView. See IncompleteArtifact's KDoc for why this outranks
                                // the inline preference. That source is message text like any other
                                // fenced block, so it stays selectable.
                                IncompleteArtifact(
                                    artifact = segment.artifact,
                                    onTap = { openArtifact?.invoke(segment.artifact, versions) },
                                    modifier = Modifier.fillMaxWidth(),
                                    searchQuery = searchQuery,
                                    searchFocusedOccurrence = searchFocusedOccurrence - textOffsets[index],
                                    onFocusedOccurrencePosition = onFocusedOccurrencePosition,
                                    streaming = streaming,
                                )
                            } else {
                                // A finished artifact renders as a tap-to-open card, not message prose,
                                // so it is chrome — unlike the incomplete branch above.
                                DisableSelection {
                                    val content = segment.artifact.content
                                    val inlineView = LocalChatContentRenderers.current.inlineArtifact
                                    val drawsWebGl = inlineView?.drawsWebGl ?: false
                                    val drawable = drawsWebGl || !remember(content) { usesWebGl(content) }
                                    val artifactCard: @Composable (Shape) -> Unit = { shape ->
                                        ArtifactButton(
                                            artifact = segment.artifact,
                                            onClick = { openArtifact?.invoke(segment.artifact, versions) },
                                            versionCount = versions.size,
                                            onAddToHomeScreen = addToHomeScreen?.let { add -> { add(segment.artifact) } },
                                            shape = shape,
                                        )
                                    }
                                    val previewHeader: @Composable () -> Unit = { artifactCard(RectangleShape) }
                                    if (drawable && shouldRenderInlineArtifact(inlinePrefs, segment.artifact.type, streaming)) {
                                        val type = ArtifactType.from(segment.artifact.type)
                                        val cachedSvg = rememberCachedMermaidSvg(segment.artifact.content, type)
                                        val strategy =
                                            selectInlineArtifactStrategy(type, segment.artifact.content, cachedSvg)
                                        when (strategy) {
                                            is InlineArtifactStrategy.CachedMermaidSvg -> InlineSvgSurface(
                                                svg = strategy.svg,
                                                onTap = { openArtifact?.invoke(segment.artifact, versions) },
                                                modifier = Modifier.fillMaxWidth(),
                                                contentPadding = 4.dp,
                                                escapedTwice = true,
                                                header = previewHeader,
                                            )
                                            InlineArtifactStrategy.NativeMarkdown -> InlineMarkdownArtifact(
                                                artifact = segment.artifact,
                                                onTap = { openArtifact?.invoke(segment.artifact, versions) },
                                                modifier = Modifier.fillMaxWidth(),
                                                fontSizeMultiplier = fontSizeMultiplier,
                                                searchQuery = searchQuery,
                                            )
                                            InlineArtifactStrategy.IntrinsicSvg -> InlineSvgArtifact(
                                                artifact = segment.artifact,
                                                onTap = { openArtifact?.invoke(segment.artifact, versions) },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            InlineArtifactStrategy.WebViewSlot -> if (inlineView != null) {
                                                ChatArtifactLibraryGate(
                                                    content = segment.artifact.content,
                                                    type = segment.artifact.type,
                                                    modifier = Modifier.fillMaxWidth(),
                                                    onOpen = { openArtifact?.invoke(segment.artifact, versions) },
                                                ) { allowed, previewModifier ->
                                                    inlineView.content(
                                                        segment.artifact,
                                                        { openArtifact?.invoke(segment.artifact, versions) },
                                                        previewModifier,
                                                        false,
                                                        // The web view takes its own taps, so the card is what opens it.
                                                        previewHeader,
                                                        allowed,
                                                    )
                                                }
                                            } else {
                                                artifactCard(RoundedCornerShape(12.dp))
                                            }
                                        }
                                    } else {
                                        artifactCard(RoundedCornerShape(12.dp))
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }

            if (trailingCursor && !tailIsText) {
                StandaloneStreamingCursor(fontSizeMultiplier = fontSizeMultiplier)
            }
        }
    }
}

private fun ArtifactSegment.placedBy(places: MessageArtifacts): ArtifactSegment =
    if (this is ArtifactSegment.ArtifactReference) copy(artifact = artifact.copy(place = places.placeOf(artifact))) else this

/**
 * Reads the [LocalMermaidRenderCache] for the given artifact content and theme,
 * returning the cached SVG when present. Returns `null` for non-mermaid types
 * or non-cacheable mermaid sources so callers don't need to gate themselves.
 */
@Composable
private fun rememberCachedMermaidSvg(content: String, type: ArtifactType): String? {
    if (type != ArtifactType.MERMAID || !isCacheableMermaid(content)) return null
    val cache = LocalMermaidRenderCache.current
    val isDark = isSurfaceDark()
    val key = remember(content, isDark) { mermaidCacheKey(content, isDark) }
    return cache[key]
}

package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** The formats the diagram's page can draw itself as (`MermaidWebContent`). */
enum class DiagramFormat(val extension: String) { PNG("png"), SVG("svg") }

/** Lets the viewer's menu save the diagram its preview has drawn, in a file with the given title. */
@Stable
class DiagramExport {
    private var drawn: ((format: DiagramFormat, title: String) -> Unit)? by mutableStateOf(null)

    /** The page is making a file, which takes a while for a large diagram. */
    var isSaving by mutableStateOf(false)

    /** Null until the page on screen has drawn its diagram, and while it is making a file of it. */
    var save: ((format: DiagramFormat, title: String) -> Unit)?
        get() = drawn.takeUnless { isSaving }
        set(value) {
            drawn = value
            isSaving = false
        }
}

/** Null where a drawn diagram can't be saved. */
val LocalDiagramExport = staticCompositionLocalOf<DiagramExport?> { null }

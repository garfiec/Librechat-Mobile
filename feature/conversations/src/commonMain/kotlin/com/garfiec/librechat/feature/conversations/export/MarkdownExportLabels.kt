package com.garfiec.librechat.feature.conversations.export

import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.export_md_error_mark
import com.garfiec.librechat.feature.conversations.resources.export_md_file_search
import com.garfiec.librechat.feature.conversations.resources.export_md_image
import com.garfiec.librechat.feature.conversations.resources.export_md_retrieval
import com.garfiec.librechat.feature.conversations.resources.export_md_run_code
import com.garfiec.librechat.feature.conversations.resources.export_md_tool
import com.garfiec.librechat.feature.conversations.resources.export_md_unfinished_mark
import org.jetbrains.compose.resources.getString

/** The localized words a Markdown export labels non-text parts and marked messages with. */
data class MarkdownExportLabels(
    val tool: String,
    val runCode: String,
    val retrieval: String,
    val fileSearch: String,
    val image: String,
    val errorMark: String,
    val unfinishedMark: String,
)

suspend fun loadMarkdownExportLabels(): MarkdownExportLabels = MarkdownExportLabels(
    tool = getString(Res.string.export_md_tool),
    runCode = getString(Res.string.export_md_run_code),
    retrieval = getString(Res.string.export_md_retrieval),
    fileSearch = getString(Res.string.export_md_file_search),
    image = getString(Res.string.export_md_image),
    errorMark = getString(Res.string.export_md_error_mark),
    unfinishedMark = getString(Res.string.export_md_unfinished_mark),
)

package com.garfiec.librechat.feature.chat.components.artifact

internal fun artifactFileName(artifact: Artifact): String =
    sanitizeFileName(artifact.title) + extensionForArtifact(artifact)

private fun extensionForArtifact(artifact: Artifact): String {
    artifact.language?.let { lang ->
        LANGUAGE_EXTENSIONS[lang.lowercase()]?.let { return it }
    }
    return when {
        artifact.type.contains("mermaid") -> ".mmd"
        artifact.type.contains("html") || artifact.type.contains("code-html") -> ".html"
        artifact.type.contains("react") -> ".jsx"
        artifact.type.contains("svg") -> ".svg"
        artifact.type.contains("css") -> ".css"
        artifact.type.contains("json") -> ".json"
        artifact.type.contains("xml") -> ".xml"
        artifact.type.contains("markdown") || artifact.type == "text/md" -> ".md"
        else -> ".txt"
    }
}

internal fun artifactFileMime(fileName: String): String {
    return when ("." + fileName.substringAfterLast('.')) {
        ".html" -> "text/html"
        ".svg" -> "image/svg+xml"
        ".mmd" -> "text/plain"
        ".css" -> "text/css"
        ".json" -> "application/json"
        ".xml" -> "application/xml"
        ".md" -> "text/markdown"
        ".py" -> "text/x-python"
        ".js", ".ts", ".tsx", ".jsx" -> "text/javascript"
        ".kt", ".kts" -> "text/x-kotlin"
        ".java" -> "text/x-java-source"
        ".sh" -> "text/x-shellscript"
        else -> "text/plain"
    }
}

private fun sanitizeFileName(name: String): String {
    return name.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").take(100)
}

private val LANGUAGE_EXTENSIONS = mapOf(
    "python" to ".py",
    "javascript" to ".js",
    "typescript" to ".ts",
    "tsx" to ".tsx",
    "jsx" to ".jsx",
    "kotlin" to ".kt",
    "java" to ".java",
    "html" to ".html",
    "css" to ".css",
    "json" to ".json",
    "xml" to ".xml",
    "markdown" to ".md",
    "shell" to ".sh",
    "bash" to ".sh",
    "sql" to ".sql",
    "rust" to ".rs",
    "go" to ".go",
    "ruby" to ".rb",
    "swift" to ".swift",
    "c" to ".c",
    "cpp" to ".cpp",
    "csharp" to ".cs",
    "yaml" to ".yaml",
    "toml" to ".toml",
    "svg" to ".svg",
)

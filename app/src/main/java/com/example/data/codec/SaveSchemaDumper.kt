package com.example.data.codec

import com.example.data.storage.RawProfileEntry

/**
 * Produces a compact, human-readable Deep Save Schema dump of every file and JSON key
 * inside the active H3VR2 profile so users can inspect or share exact H3VR2 file names
 * and internal unlock IDs (Fashion Meat, Freeplay levels, UPGRADR keys, etc.).
 */
object SaveSchemaDumper {

    private const val MAX_REPORT_CHARS = 48_000
    private const val MAX_ARRAY_ITEMS_SHOWN = 30
    private const val MAX_DEPTH = 6

    fun buildReport(
        profileTitle: String,
        allEntries: List<RawProfileEntry>,
        loadedFiles: List<LoadedSaveFile>,
        parseWarnings: List<String>
    ): String {
        val sb = StringBuilder(4096)
        sb.appendLine("=== VendOS Editor • Deep H3VR2 Save Schema ===")
        sb.appendLine("Profile: ${profileTitle.ifBlank { "Unknown" }}")
        sb.appendLine("Total files discovered: ${allEntries.size} | Decoded JSON files: ${loadedFiles.size}")
        sb.appendLine()
        sb.appendLine("--- ALL FILES ---")
        for (entry in allEntries) {
            val loaded = loadedFiles.firstOrNull { it.relativePath == entry.relativePath }
            val tag = when {
                loaded == null -> "[NON-JSON/SKIPPED]"
                H3vrSaveInspector.isSettingsOrConfigFile(loaded.relativePath) -> "[PROTECTED SETTINGS]"
                loaded.isGzipped -> "[GZIP JSON]"
                else -> "[JSON]"
            }
            sb.appendLine("  ${entry.relativePath} (${entry.sizeBytes} B) $tag")
        }

        if (parseWarnings.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("--- PARSE WARNINGS ---")
            parseWarnings.take(20).forEach { sb.appendLine("  ! $it") }
        }

        sb.appendLine()
        sb.appendLine("--- JSON STRUCTURE ---")
        for (file in loadedFiles) {
            if (sb.length >= MAX_REPORT_CHARS) {
                sb.appendLine("... [report truncated at $MAX_REPORT_CHARS chars]")
                break
            }
            val isSettings = H3vrSaveInspector.isSettingsOrConfigFile(file.relativePath)
            sb.appendLine()
            sb.appendLine("### ${file.relativePath} (${file.decodedTextSize} B decoded${if (isSettings) ", PROTECTED" else ""})")
            dumpNode(file.root, indent = 1, depth = 0, sb = sb)
        }
        return sb.toString()
    }

    private fun dumpNode(node: JsonNode, indent: Int, depth: Int, sb: StringBuilder) {
        if (sb.length >= MAX_REPORT_CHARS) return
        val pad = "  ".repeat(indent)
        if (depth >= MAX_DEPTH) {
            sb.appendLine("$pad<nested ${nodeSummary(node)}>")
            return
        }
        when (node) {
            is JsonNode.Obj -> {
                if (node.entries.isEmpty()) {
                    sb.appendLine("$pad{}")
                    return
                }
                var shown = 0
                for ((k, v) in node.entries) {
                    if (sb.length >= MAX_REPORT_CHARS) return
                    if (shown >= 80) {
                        sb.appendLine("$pad... (+${node.entries.size - shown} more keys)")
                        break
                    }
                    shown++
                    when (v) {
                        is JsonNode.Num -> sb.appendLine("$pad$k: ${v.raw}")
                        is JsonNode.Bool -> sb.appendLine("$pad$k: ${v.value}")
                        is JsonNode.Null -> sb.appendLine("$pad$k: null")
                        is JsonNode.Str -> {
                            val clipped = if (v.value.length > 100) v.value.take(100) + "..." else v.value
                            sb.appendLine("$pad$k: \"${clipped.replace("\n", "\\n")}\"")
                        }
                        is JsonNode.Arr -> {
                            if (v.items.isEmpty()) {
                                sb.appendLine("$pad$k: []")
                            } else if (v.items.all { it is JsonNode.Str }) {
                                val strs = v.items.take(MAX_ARRAY_ITEMS_SHOWN).map { "\"${(it as JsonNode.Str).value}\"" }
                                val more = if (v.items.size > MAX_ARRAY_ITEMS_SHOWN) ", ... +${v.items.size - MAX_ARRAY_ITEMS_SHOWN}" else ""
                                sb.appendLine("$pad$k[${v.items.size}]: [${strs.joinToString(", ")}$more]")
                            } else if (v.items.all { it is JsonNode.Num || it is JsonNode.Bool }) {
                                val vals = v.items.take(20).map {
                                    when (it) {
                                        is JsonNode.Num -> it.raw
                                        is JsonNode.Bool -> it.value.toString()
                                        else -> ""
                                    }
                                }
                                val more = if (v.items.size > 20) ", ... +${v.items.size - 20}" else ""
                                sb.appendLine("$pad$k[${v.items.size}]: [${vals.joinToString(", ")}$more]")
                            } else {
                                sb.appendLine("$pad$k[${v.items.size}]: [")
                                val sampleLimit = minOf(v.items.size, 8)
                                for (i in 0 until sampleLimit) {
                                    sb.appendLine("$pad  [$i]:")
                                    dumpNode(v.items[i], indent + 2, depth + 1, sb)
                                }
                                if (v.items.size > sampleLimit) {
                                    sb.appendLine("$pad  ... (+${v.items.size - sampleLimit} more items)")
                                }
                                sb.appendLine("$pad]")
                            }
                        }
                        is JsonNode.Obj -> {
                            if (v.entries.isEmpty()) {
                                sb.appendLine("$pad$k: {}")
                            } else {
                                sb.appendLine("$pad$k (${v.entries.size} keys):")
                                dumpNode(v, indent + 1, depth + 1, sb)
                            }
                        }
                    }
                }
            }
            is JsonNode.Arr -> {
                sb.appendLine("$pad[array size=${node.items.size}]")
                val sampleLimit = minOf(node.items.size, 8)
                for (i in 0 until sampleLimit) {
                    dumpNode(node.items[i], indent + 1, depth + 1, sb)
                }
            }
            is JsonNode.Num -> sb.appendLine("$pad${node.raw}")
            is JsonNode.Bool -> sb.appendLine("$pad${node.value}")
            is JsonNode.Str -> sb.appendLine("$pad\"${node.value.take(100)}\"")
            is JsonNode.Null -> sb.appendLine("${pad}null")
        }
    }

    private fun nodeSummary(node: JsonNode): String = when (node) {
        is JsonNode.Obj -> "object(${node.entries.size} keys)"
        is JsonNode.Arr -> "array(${node.items.size} items)"
        is JsonNode.Str -> "string"
        is JsonNode.Num -> "number"
        is JsonNode.Bool -> "bool"
        is JsonNode.Null -> "null"
    }
}

package world.thearchive.wdl.storage.report

import com.google.gson.JsonElement
import com.google.gson.JsonObject

internal object SettingsDiff {
    data class DiffEntry(
        val path: String,
        val value: JsonElement,
    )

    /**
     * Returns a flat list of (dotted-path, leaf-value) for each leaf in
     * [snapshot] that differs from the corresponding leaf in [defaults]. If
     * [snapshot] contains a key absent from [defaults], every leaf below
     * that key is surfaced (treated as non-default). Order is insertion
     * order of the snapshot tree, depth-first.
     */
    fun diff(
        snapshot: JsonElement,
        defaults: JsonElement,
        prefix: String = "",
    ): List<DiffEntry> {
        if (snapshot is JsonObject && defaults is JsonObject) {
            val out = mutableListOf<DiffEntry>()
            for ((key, value) in snapshot.entrySet()) {
                val path = if (prefix.isEmpty()) key else "$prefix.$key"
                val defaultValue = defaults.get(key)
                if (defaultValue == null) {
                    // Snapshot key with no default: surface every leaf in
                    // this subtree as non-default.
                    out += surfaceAllLeaves(value, path)
                } else {
                    out += diff(value, defaultValue, path)
                }
            }
            return out
        }
        return if (snapshot == defaults) {
            emptyList()
        } else {
            listOf(DiffEntry(prefix, snapshot))
        }
    }

    private fun surfaceAllLeaves(
        element: JsonElement,
        prefix: String,
    ): List<DiffEntry> {
        if (element is JsonObject) {
            return element.entrySet().flatMap { (k, v) ->
                val path = if (prefix.isEmpty()) k else "$prefix.$k"
                surfaceAllLeaves(v, path)
            }
        }
        return listOf(DiffEntry(prefix, element))
    }
}

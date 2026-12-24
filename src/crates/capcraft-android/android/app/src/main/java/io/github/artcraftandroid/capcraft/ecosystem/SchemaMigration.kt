package io.github.artcraftandroid.capcraft.ecosystem

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import java.util.TreeMap

data class MigrationResult(
    val migratedJson: String,
    val fromVersion: Int,
    val toVersion: Int,
    val stepsApplied: List<String>,
)

/**
 * Deterministic JSON serializer & versioned schema migrator for CapCraft Pro templates/projects.
 *
 * Ensures legacy documents (e.g., v0 drafts using `"transition"` instead of `"transitionIn"`, or
 * missing `schema_version` / attribution fields) upgrade predictably across app updates.
 */
object SchemaMigration {
    const val CURRENT_TEMPLATE_SCHEMA = 1

    fun migrateTemplateDocument(rawJson: String): MigrationResult {
        val root = JsonCodec.parseObject(rawJson)
        val initialVersion = root.int("schema_version") ?: root.int("version") ?: 0
        val steps = mutableListOf<String>()
        var current = LinkedHashMap(root.entries)

        if (initialVersion < 1) {
            current["schema_version"] = JsonCodec.num(1)
            steps += "Set schema_version=1 (upgraded from legacy v$initialVersion)."
        }

        // Preserve & default attribution / license metadata for ecosystem portability.
        if (!current.containsKey("license")) {
            current["license"] = JsonCodec.str("user-unspecified")
            steps += "Added default license metadata placeholder."
        }
        if (!current.containsKey("attribution")) {
            current["attribution"] = JsonCodec.str("")
            steps += "Added empty attribution field."
        }

        // Normalize nested CapCraft engine `document` or top-level `clips` legacy `"transition"` → `"transitionIn"`.
        val docObj = current["document"] as? JsonValue.Obj
        if (docObj != null) {
            val (fixedDoc, fixedCount) = fixLegacyClipKeys(docObj)
            if (fixedCount > 0) {
                current["document"] = fixedDoc
                steps += "Migrated $fixedCount clip transition key(s) from 'transition' to 'transitionIn'."
            }
            val dMap = LinkedHashMap(fixedDoc.entries)
            if (!dMap.containsKey("concat")) {
                dMap["concat"] = JsonCodec.str("0.1.0")
                current["document"] = JsonValue.Obj(dMap)
                steps += "Added missing concat engine tag '0.1.0'."
            }
        } else {
            val (fixedRoot, fixedCount) = fixLegacyClipKeys(JsonValue.Obj(current))
            if (fixedCount > 0) {
                current = LinkedHashMap(fixedRoot.entries)
                steps += "Migrated $fixedCount clip transition key(s) from 'transition' to 'transitionIn'."
            }
        }

        val finalVersion = (current["schema_version"] as? JsonValue.Num)?.value?.toInt() ?: CURRENT_TEMPLATE_SCHEMA
        return MigrationResult(
            migratedJson = stringifyCanonical(JsonValue.Obj(current)),
            fromVersion = initialVersion,
            toVersion = finalVersion,
            stepsApplied = steps,
        )
    }

    /** Recursively sorts object keys alphabetically for reproducible/deterministic serialization & signing. */
    fun canonicalize(value: JsonValue): JsonValue = when (value) {
        is JsonValue.Obj -> {
            val sorted = TreeMap<String, JsonValue>()
            value.entries.forEach { (k, v) -> sorted[k] = canonicalize(v) }
            JsonValue.Obj(LinkedHashMap(sorted))
        }
        is JsonValue.Arr -> JsonValue.Arr(value.items.map(::canonicalize))
        else -> value
    }

    fun stringifyCanonical(value: JsonValue, pretty: Boolean = false): String =
        JsonCodec.stringify(canonicalize(value), pretty = pretty)

    private fun fixLegacyClipKeys(obj: JsonValue.Obj): Pair<JsonValue.Obj, Int> {
        val clips = obj.arr("clips")?.objList() ?: return obj to 0
        var count = 0
        val fixedClips = clips.map { c ->
            if (c["transitionIn"] == null && c["transition"] != null) {
                val m = LinkedHashMap(c.entries)
                m["transitionIn"] = m.remove("transition")!!
                count++
                JsonValue.Obj(m)
            } else {
                c
            }
        }
        if (count == 0) return obj to 0
        val map = LinkedHashMap(obj.entries)
        map["clips"] = JsonCodec.arrOf(fixedClips)
        return JsonValue.Obj(map) to count
    }
}

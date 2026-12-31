// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Reading that never throws: a field that is absent or of another kind is null.

internal fun JsonElement?.at(vararg path: String): JsonElement? =
    path.fold(this) { node, key -> (node as? JsonObject)?.get(key) }

internal fun JsonElement?.obj(vararg path: String) = at(*path) as? JsonObject

internal fun JsonElement?.list(vararg path: String): List<JsonElement> = (at(*path) as? JsonArray).orEmpty()

internal fun JsonElement?.text(vararg path: String): String? =
    (at(*path) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

internal fun JsonElement?.long(vararg path: String): Long? = text(*path)?.toLongOrNull()

/** A text of YouTube: `simpleText` or `runs`. */
internal fun JsonElement?.label(vararg path: String): String? {
    val node = at(*path)
    return node.text("simpleText")
        ?: node.list("runs").joinToString("") { it.text("text").orEmpty() }.takeIf { it.isNotEmpty() }
}

/** All objects under this one, this one included, in the order of the answer. */
internal fun JsonElement?.objects(): Sequence<JsonObject> = sequence {
    when (val node = this@objects) {
        is JsonObject -> {
            yield(node)
            node.values.forEach { yieldAll(it.objects()) }
        }
        is JsonArray -> node.forEach { yieldAll(it.objects()) }
        else -> {}
    }
}

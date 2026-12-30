package app.nama30.android.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

/** Tolerant reading of a server answer. The shape of 30nama's results varies by endpoint. */
class J(val element: JsonElement = JsonNull) {
    operator fun get(key: String): J = (element as? JsonObject)?.get(key)?.let(::J) ?: Null
    val isNull get() = element is JsonNull
    val array: List<J> get() = (element as? JsonArray)?.map(::J) ?: emptyList()
    val fields: Map<String, J> get() = (element as? JsonObject)?.mapValues { J(it.value) } ?: emptyMap()
    /** Text and numbers as text; everything else is empty. */
    val text: String
        get() {
            val value = element as? JsonPrimitive ?: return ""
            if (value is JsonNull) return ""
            if (value.isString) return value.content
            if (value.content == "true" || value.content == "false") return ""
            val number = value.content.toDoubleOrNull() ?: return value.content
            return if (value.content.any { it == '.' || it == 'e' || it == 'E' } && number == Math.rint(number) && Math.abs(number) < 1e15)
                number.toLong().toString() else value.content
        }
    val double: Double get() = text.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
    val int: Int get() = double.toInt()
    val truth: Boolean
        get() = (element as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true || text.lowercase() in setOf("1", "true", "yes")

    fun first(vararg keys: String): J = keys.firstNotNullOfOrNull { key ->
        get(key).takeIf { !it.isNull && it.text.isNotEmpty() || it.fields.isNotEmpty() || it.array.isNotEmpty() }
    } ?: Null

    val localized get() = Localized(get("english").text.ifEmpty { text }.unescaped, get("local").text.unescaped)
    val entries: List<J> get() = first("posts", "items", "list").let { if (it.isNull) array else it.array }
    val posts: List<Post> get() = entries.mapNotNull { Post.from(if (it["post"].isNull) it else it["post"]) }

    companion object {
        val Null = J()
        fun parse(text: String): J? = try { J(AppJson.parseToJsonElement(text)) } catch (_: Exception) { null }
    }
}

private val webCode = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
/** "England&#039;s" as "England's". */
val String.unescaped: String
    get() {
        if ('&' !in this) return this
        val text = webCode.replace(this) { match ->
            val code = match.groupValues[1].let { if (it[0] == 'x') it.drop(1).toIntOrNull(16) else it.toIntOrNull() }
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
        }
        return listOf("&nbsp;" to " ", "&quot;" to "\"", "&lt;" to "<", "&gt;" to ">", "&amp;" to "&").fold(text) { sum, (name, value) -> sum.replace(name, value) }
    }

/** For writing JSON from plain values. */
fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { it.first to json(it.second) })
fun json(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is J -> value.element
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Map<*, *> -> JsonObject(value.entries.associate { "${it.key}" to json(it.value) })
    is Iterable<*> -> JsonArray(value.map(::json))
    else -> JsonPrimitive("$value")
}

/** The address itself when it is a plain https link, otherwise nothing. */
val String.secureUrl: String?
    get() = try {
        val text = trim()
        val uri = URI(text.replace(" ", "%20").replace("|", "%7C").replace("[", "%5B").replace("]", "%5D"))
        uri.toString().takeIf { uri.scheme?.lowercase() == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null }
    } catch (_: Exception) { null }

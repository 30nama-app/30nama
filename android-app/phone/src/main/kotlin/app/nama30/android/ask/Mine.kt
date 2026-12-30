package app.nama30.android.ask

import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.obj
import app.nama30.android.core.secureUrl
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** The list behind "Picked by AI" on Home. One for each profile, and the newest one is shared with the TV. */
@Serializable
data class PickList(val date: Long, val about: String, val items: List<Item>, /** What was suggested lately, so that a new list brings something new. */ val past: List<String> = emptyList()) {
    @Serializable data class Item(val post: Post, val reason: String)
}

/**
 * What AI has for one profile, besides the picks. It stays on this device until it is asked for again, and is shared with the TV
 * (tizen-app/js/ai.js, A.mine). The key is never part of it.
 */
@Serializable
data class AIMine(
    val words: Words? = null, val portrait: Portrait? = null, val verdicts: Map<String, Verdict> = emptyMap(), val chat: Chat? = null, val taste: Choice? = null,
) {
    /** The viewer's own words: a hint beside what they rated and watched. */
    @Serializable data class Words(val text: String, val date: Long)
    /** What their choices say. Their own words have no part in it. */
    @Serializable data class Portrait(val date: Long, val headline: String, val summary: String, val likes: List<String>, val avoids: List<String>, val surprise: String)
    /** "Will I like it?" for one title. A score of 0 means that nothing is known about the viewer. */
    @Serializable data class Verdict(val date: Long, val score: Int, val why: String, val feel: String, val story: String, val world: String, val suits: String, val sure: Boolean, val sources: List<String>)
    @Serializable data class Turn(val question: String, val titles: List<String>)
    /** The last question and its answer. An empty question means that it was closed. */
    @Serializable data class Chat(val question: String, val items: List<PickList.Item>, val talk: List<Turn>, val date: Long)
    /** Whether this person's taste may be used. */
    @Serializable data class Choice(val on: Boolean, val date: Long)

    /** When something here last changed that the TV should have too. */
    val newest get() = (listOfNotNull(words?.date, portrait?.date, chat?.date, taste?.date) + verdicts.values.map { it.date }).maxOrNull() ?: 0
    fun trimmed() = if (verdicts.size <= 300) this else copy(verdicts = verdicts.entries.sortedByDescending { it.value.date }.take(300).associate { it.toPair() })

    fun wire(card: (Post) -> JsonObject) = obj(*listOfNotNull(
        words?.let { "w" to obj("s" to it.text, "t" to it.date) },
        portrait?.let { "k" to obj("t" to it.date, "head" to it.headline, "sum" to it.summary, "likes" to it.likes, "avoids" to it.avoids, "odd" to it.surprise) },
        "v" to verdicts.entries.sortedByDescending { it.value.date }.take(150).associate { (id, v) ->
            id to obj("t" to v.date, "s" to v.score, "why" to v.why, "feel" to v.feel, "story" to v.story, "world" to v.world, "suits" to v.suits, "sure" to v.sure, "src" to v.sources)
        },
        taste?.let { "o" to obj("v" to it.on, "t" to it.date) },
        chat?.let { chat -> "c" to obj("t" to chat.date, "q" to chat.question, "talk" to chat.talk.map { obj("q" to it.question, "a" to it.titles) },
            "items" to chat.items.map { obj("p" to card(it.post), "w" to it.reason) }) },
    ).toTypedArray())

    /** Takes over what is newer on the TV. `on` tells this device's time for one of the TV's. */
    fun take(value: J, on: (J) -> Long): AIMine {
        fun newer(item: J, own: Long?): Long? = if (item.isNull || item["t"].double <= 0) null else on(item["t"]).takeIf { it > (own ?: 0) + 1000 }
        val words = newer(value["w"], words?.date)?.let { Words(text(value["w"]["s"], 600), it) } ?: words
        val portrait = newer(value["k"], portrait?.date)?.let { portrait(value["k"], it, short = true) } ?: portrait
        val verdicts = verdicts + value["v"].fields.mapNotNull { (id, item) -> newer(item, verdicts[id]?.date)?.let { at -> verdict(item, at, short = true)?.let { id to it } } }
        val choice = value["o"]
        val taste = newer(choice, taste?.date)?.takeIf { !choice["v"].isNull }?.let { Choice(choice["v"].truth, it) } ?: taste
        val talk = value["c"]
        val chat = newer(talk, chat?.date)?.let { at ->
            Chat(text(talk["q"], 500), talk["items"].array.take(12).mapNotNull { item -> Post.from(item["p"])?.let { PickList.Item(it, text(item["w"], 240)) } },
                talk["talk"].array.takeLast(4).map { turn -> Turn(text(turn["q"], 500), turn["a"].array.take(12).map { it.text }) }, at)
        } ?: chat
        return AIMine(words, portrait, verdicts, chat, taste)
    }

    companion object {
        fun links(list: List<String>) = list.map { it.replace(Regex("[?&]utm_source=openai$"), "") }.filter { it.length < 300 && it.secureUrl != null }.distinct().take(3)
        private fun text(value: J, limit: Int) = value.text.trim().take(limit)
        private fun list(value: J, limit: Int) = value.array.map { text(it, 200) }.filter { it.isNotEmpty() }.take(limit)
        /** `short` are the names used between the phone and the TV. */
        fun portrait(value: J, date: Long, short: Boolean = false) = Portrait(date, text(value[if (short) "head" else "headline"], 120), text(value[if (short) "sum" else "summary"], 1200),
            list(value["likes"], 5), list(value["avoids"], 3), text(value[if (short) "odd" else "surprise"], 400)).takeIf { it.summary.isNotEmpty() }
        fun verdict(value: J, date: Long, short: Boolean = false, sources: List<String> = emptyList()) = Verdict(date, value[if (short) "s" else "score"].int.coerceIn(0, 10),
            text(value["why"], 900), text(value["feel"], 900), text(value["story"], 900), text(value["world"], 900), text(value["suits"], 900), value["sure"].truth,
            if (short) links(value["src"].array.map { it.text }) else sources).takeIf { it.feel.isNotEmpty() || it.story.isNotEmpty() }
    }
}

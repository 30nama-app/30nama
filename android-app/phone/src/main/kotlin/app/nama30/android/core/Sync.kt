package app.nama30.android.core

import app.nama30.android.ask.AIMine
import app.nama30.android.ask.PickList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/** What a sync with the TV sends and takes over, as plain functions so that they can run beside the screen. The same rules as tizen-app/js/sync.js. */
object Sync {
    /** Turns the TV's times into this device's. One of the two clocks may be wrong. */
    fun clock(value: J): (J) -> Long {
        val now = System.currentTimeMillis()
        val apart = now - value["now"].double.toLong()
        val shift = if (abs(apart) < 60_000) 0 else apart
        return { min(now, it.double.toLong() + shift) }
    }
    /** Searches saved by an earlier version have no time of their own, and count as older than any other. */
    private fun searches(data: AccountData) = data.recentSearches.mapIndexed { index, term -> term to (data.searchedOn[term.lowercase()] ?: (20L - min(index, 19))) }

    fun out(data: AccountData, taste: TasteData, picks: PickList?, mine: AIMine): Map<String, kotlinx.serialization.json.JsonElement> {
        // Older history kept only the names of genres. The TV learns from their identifiers, which newer titles tell.
        val slugs = mutableMapOf<String, String>()
        for (post in data.history.values.map { it.post } + taste.marks.values.map { it.post }) if (post.genreSlugs.size == post.genres.size) slugs += post.genres.zip(post.genreSlugs)
        fun card(post: Post) = post.card(slugs)
        // Newest first: the TV takes the first 900.
        val ids = (data.history.keys + taste.marks.keys).sortedByDescending { max(data.history[it]?.updated ?: 0, taste.marks[it]?.date ?: 0) }.take(900)
        val items = ids.mapNotNull { id ->
            val record = data.history[id]
            val mark = taste.marks[id]
            val place = record?.takeIf { id !in data.dismissed }?.let { obj("f" to it.fileID, "s" to it.season, "e" to it.episode, "t" to it.time, "d" to it.duration, "at" to it.updated) }
            val said = mark?.let {
                obj("r" to it.rating.sign, "w" to (if (it.watched) 1 else 0), "f" to (if (it.favorite) 1 else 0), "l" to (if (it.watchlist) 1 else 0), "t" to it.date,
                    "to" to it.times.opinion, "tw" to it.times.watched, "tl" to it.times.watchlist)
            }
            if (place == null && said == null) null
            else obj(*listOfNotNull("id" to id, "p" to card((record?.post ?: mark?.post)!!), place?.let { "r" to it }, said?.let { "m" to it }).toTypedArray())
        }
        return obj("eps" to data.episodes.mapValues { title -> title.value.mapValues { (_, it) -> listOf(it.time, it.duration, it.updated, if (it.watched) 1 else 0, it.said) } }, "ai" to picks?.let { list -> obj("t" to list.date, "about" to list.about, "past" to list.past, "items" to list.items.map { obj("p" to card(it.post), "w" to it.reason) }) },
            "me" to mine.wire(::card), "find" to obj("on" to searches(data).map { obj("q" to it.first, "t" to it.second) }, "off" to data.clearedOn),
            "now" to System.currentTimeMillis(), "items" to items, "gone" to data.dismissedOn, "off" to taste.off,
            "hide" to taste.hide.mapValues { obj("n" to it.value.name, "t" to it.value.date) }, "asked" to taste.asked,
            "titles" to taste.titles.values.sortedByDescending { it.date }.take(300).map { obj("p" to card(it.post), "t" to it.date) })
    }

    /** `hearts`: titles whose place in 30nama's Favorites may have to change. `changed`: how many titles are different now. */
    class Merged(val data: AccountData, val taste: TasteData, val picks: PickList?, val mine: AIMine, val hearts: List<Post>, val changed: Int)

    /** `kept`: a profile that 30nama does not know, whose lists follow its marks. */
    fun merge(value: J, data: AccountData, taste: TasteData, picks: PickList?, mine: AIMine, kept: Boolean): Merged {
        val now = System.currentTimeMillis()
        val on = clock(value)
        val changed = mutableSetOf<String>()
        val hearts = mutableMapOf<String, Post>()
        val history = data.history.toMutableMap()
        val server = data.serverProgress.toMutableMap()
        val dismissed = data.dismissed.toMutableSet()
        val dismissedAt = data.dismissedAt.toMutableMap()
        val dismissedOn = data.dismissedOn.toMutableMap()
        val pending = data.pendingDismissals.toMutableSet()
        val marks = taste.marks.toMutableMap()
        val hide = taste.hide.toMutableMap()
        val titles = taste.titles.toMutableMap()
        val off = taste.off.toMutableMap()
        val episodes = data.episodes.toMutableMap()
        for ((id, theirs) in value["eps"].fields) for ((key, wire) in theirs.fields) {
            val item = wire.array
            if (item.size != 5 || 'x' !in key || key.length >= 30) continue
            // The place and the mark each have their own newest.
            val old = episodes[id]?.get(key) ?: EpisodeMark()
            val at = if (item[2].double > 0) on(item[2]) else 0
            val said = if (item[4].double > 0) on(item[4]) else 0
            var new = old
            if (at > old.updated + 1000) new = new.copy(time = item[0].double, duration = item[1].double, updated = at)
            if (said > old.said + 1000) new = new.copy(watched = item[3].truth, said = said)
            if (new == old) continue
            episodes[id] = episodes[id].orEmpty() + (key to new)
            changed += id
        }

        for (item in value["items"].array) {
            val post = Post.from(item["p"]) ?: continue
            val id = post.id
            val place = item["r"]
            val mark = item["m"]
            if (!place.isNull && place["d"].double > 0) {
                val at = on(place["at"])
                val removed = if (id in dismissed) dismissedOn[id] ?: now else 0
                if (at > (history[id]?.updated ?: 0) + 1000 && at > removed) {
                    history[id] = ProgressRecord(history[id]?.post ?: post, place["f"].text, place["s"].text, place["e"].text, place["t"].double, place["d"].double, at)
                    dismissed -= id; dismissedAt -= id; dismissedOn -= id; pending -= id
                    changed += id
                }
            }
            if (mark.isNull) continue
            // The newest of each part: the opinion, watched, and the watchlist.
            fun said(key: String, says: Boolean) = if (mark[key].isNull) { if (says) on(mark["t"]) else 0 } else if (mark[key].double > 0) on(mark[key]) else 0
            val own = marks[id]
            val times = own?.times ?: (off[id] ?: 0).let { TasteMark.Times(it, it, it) }
            val rating = mark["r"].int.sign
            val love = mark["f"].truth
            val opinion = said("to", rating != 0 || love)
            val watched = said("tw", mark["w"].truth)
            val listed = said("tl", mark["l"].truth)
            var new = (own ?: TasteMark(post)).copy(rated = times.opinion, watchedOn = times.watched, listedOn = times.watchlist)
            var took = false
            if (opinion > times.opinion + 2) { new = new.copy(rating = rating, favorite = love, rated = opinion); took = true }
            if (watched > times.watched + 2) { new = new.copy(watched = mark["w"].truth, watchedOn = watched); took = true }
            if (listed > times.watchlist + 2) { new = new.copy(watchlist = mark["l"].truth, listedOn = listed); took = true }
            if (took) {
                new = new.copy(date = maxOf(new.times.opinion, new.times.watched, new.times.watchlist))
                if (!new.says(own)) changed += id
                if (new.empty) { marks -= id; off[id] = new.date } else { marks[id] = new; off -= id }
            }
            // 30nama's Favorites hold the loved titles, and may still have what the older of the two answers put there.
            val loved = marks[id]?.opinion == Opinion.LOVE
            if (loved != (own?.opinion == Opinion.LOVE) || !took && loved != (rating >= 0 && love) || kept && took) hearts[id] = own?.post ?: post
        }
        for ((id, date) in value["gone"].fields) {
            val at = on(date)
            if (id in dismissed || (history[id]?.updated ?: 0) >= at) continue
            val last = listOfNotNull(server[id], history[id]).maxByOrNull { it.updated }
            dismissed += id
            dismissedOn[id] = at
            if (last != null) { dismissedAt[id] = DismissedPosition(last.fileID, last.time); changed += id }
            if (history[id]?.finished != true || marks[id]?.watched != true) history -= id
            server -= id
        }
        for ((slug, genre) in value["hide"].fields) {
            val at = on(genre["t"])
            if (at <= (hide[slug]?.date ?: 0) + 2 || at <= (off["g:$slug"] ?: 0)) continue
            hide[slug] = HiddenGenre(genre["n"].text, at)
            off -= "g:$slug"
        }
        for (item in value["titles"].array.take(400)) {
            val post = Post.from(item["p"]) ?: continue
            val at = on(item["t"])
            val own = titles[post.id]
            if (item["t"].double <= 0 || at <= (own?.date ?: 0) + 2 || at <= (off["t:" + post.id] ?: 0)) continue
            titles[post.id] = HiddenTitle(own?.post ?: post, at)
            off -= "t:" + post.id
            if (own == null) changed += post.id
        }
        for ((key, date) in value["off"].fields) {
            val at = on(date)
            if (at <= (off[key] ?: 0)) continue
            if (key.startsWith("t:")) {
                val id = key.drop(2)
                if (at <= (titles[id]?.date ?: 0)) continue
                if (titles.remove(id) != null) changed += id
            } else if (key.startsWith("g:")) {
                if (at <= (hide[key.drop(2)]?.date ?: 0)) continue
                hide -= key.drop(2)
            } else marks[key]?.let { own ->
                // What was said after it was taken back stays.
                val times = own.times
                var new = own.copy(rated = max(times.opinion, at), watchedOn = max(times.watched, at), listedOn = max(times.watchlist, at))
                if (times.opinion <= at) new = new.copy(rating = 0, favorite = false)
                if (times.watched <= at) new = new.copy(watched = false)
                if (times.watchlist <= at) new = new.copy(watchlist = false)
                if (!new.says(own)) changed += key
                if (own.opinion == Opinion.LOVE && new.opinion != Opinion.LOVE || kept) hearts[key] = own.post
                if (new.empty) marks -= key else marks[key] = new
            }
            if (key in marks) continue
            off[key] = at
        }

        var list = picks
        val ai = value["ai"]
        if (!ai.isNull && on(ai["t"]) > (picks?.date ?: 0) + 1000) {
            val items = ai["items"].array.mapNotNull { item -> Post.from(item["p"])?.let { PickList.Item(it, item["w"].text) } }
            if (items.isNotEmpty()) list = PickList(on(ai["t"]), ai["about"].text, items, ai["past"].array.map { it.text })
        }
        val find = value["find"]
        var searched = data
        if (!find.isNull) {
            val terms = searches(data).reversed().associateBy { it.first.lowercase() }.toMutableMap()
            val cleared = data.clearedOn.toMutableMap()
            for (item in find["on"].array.take(50)) {
                val term = item["q"].text.trim().take(100)
                val key = term.lowercase()
                val at = on(item["t"])
                if (term.isEmpty() || item["t"].double <= 0 || at <= (cleared[key] ?: 0) || at <= (terms[key]?.second ?: 0) + 1000) continue
                terms[key] = term to at
                cleared -= key
            }
            for ((key, date) in find["off"].fields) {
                val at = on(date)
                if (at <= (cleared[key] ?: 0) || at <= (terms[key]?.second ?: 0)) continue
                terms -= key
                cleared[key] = at
            }
            val latest = terms.values.sortedByDescending { it.second }.take(20)
            searched = data.copy(recentSearches = latest.map { it.first }, searchedOn = latest.associate { it.first.lowercase() to it.second },
                clearedOn = cleared.entries.sortedByDescending { it.value }.take(100).associate { it.toPair() })
        }
        for (old in history.values.sortedByDescending { it.updated }.drop(300)) history -= old.id
        var result = searched.copy(history = history, serverProgress = server, dismissed = dismissed, dismissedAt = dismissedAt, dismissedOn = dismissedOn, pendingDismissals = pending, episodes = AccountData.trimmed(episodes))
        if (kept) for (post in hearts.values) result = result.follow(marks[post.id], post)
        // Titles were picked there, so they are not asked for here again.
        return Merged(result, taste.copy(marks = marks, hide = hide, titles = titles, off = off, asked = taste.asked || value["asked"].truth), list,
            if (value["me"].isNull) mine else mine.take(value["me"], on), hearts.values.toList(), changed.size)
    }
}

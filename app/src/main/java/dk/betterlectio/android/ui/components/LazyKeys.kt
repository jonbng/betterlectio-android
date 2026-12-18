package dk.betterlectio.android.ui.components

/**
 * Stable, unique LazyColumn/LazyRow keys for items whose own id can repeat.
 *
 * Compose crashes when two items share a key. Lectio ids are not unique per
 * list: a multi-day activity or a repeated brick keeps the same id. The first
 * occurrence of an id keeps `prefix-id`; later ones get `prefix-id#2`, `#3`,
 * so keys stay stable as long as the list order does.
 */
fun <T> uniqueLazyKeys(items: List<T>, prefix: String, id: (T) -> String): List<String> {
    val seen = HashMap<String, Int>(items.size)
    return items.map { item ->
        val base = "$prefix-${id(item)}"
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        if (count == 1) base else "$base#$count"
    }
}

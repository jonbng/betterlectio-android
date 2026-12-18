package dk.betterlectio.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class LazyKeysTest {
    @Test
    fun uniqueIdsKeepPlainKeys() {
        assertEquals(listOf("re-a", "re-b"), uniqueLazyKeys(listOf("a", "b"), "re") { it })
    }

    @Test
    fun repeatedIdsGetDistinctKeys() {
        // Regression: room schedule crashed with `Key "re-PRH…" was already used`.
        val keys = uniqueLazyKeys(listOf("PRH1", "x", "PRH1", "PRH1"), "re-2026-12-14") { it }
        assertEquals(
            listOf("re-2026-12-14-PRH1", "re-2026-12-14-x", "re-2026-12-14-PRH1#2", "re-2026-12-14-PRH1#3"),
            keys,
        )
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun emptyList() {
        assertEquals(emptyList<String>(), uniqueLazyKeys(emptyList<String>(), "re") { it })
    }
}

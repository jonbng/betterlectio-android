package dk.betterlectio.android.feature.messages

/**
 * Test double for [MessageLocalStorage]. Building a new store on the same instance is how the
 * tests simulate a process death: memory is gone, "disk" (this map) is not.
 */
class InMemoryMessageStorage : MessageLocalStorage {
    val map = linkedMapOf<String, String>()
    var durableWrites = 0
        private set

    override fun get(key: String): String? = map[key]

    override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }

    override fun putDurably(key: String, value: String?) {
        durableWrites++
        put(key, value)
    }

    override fun keys(): Set<String> = map.keys.toSet()
}

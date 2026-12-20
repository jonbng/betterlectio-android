package dk.betterlectio.android.ui.components.bbcode

/**
 * Tells the editor's own echoes apart from real parent resets.
 *
 * The editor emits a BBCode string on every keystroke, but the parent only hands a value
 * back on the next recomposition. During a fast burst (IME, `adb shell input text`, paste)
 * several emits can land before that, so the parent can pass back a value the editor has
 * already moved past. Treating that stale echo as a reset rewrote the EditText, which
 * dropped the newer keystrokes and restarted the IME session.
 *
 * Pure Kotlin, no Android types, so it can be unit tested.
 */
class BbcodeEchoTracker(private val capacity: Int = DEFAULT_CAPACITY) {

    enum class Decision {
        /** Parent value matches what the editor shows. Nothing to do. */
        InSync,

        /** Parent value is one of our own earlier emits. Ignore it. */
        StaleEcho,

        /** Parent value came from elsewhere (draft open, clear after send, signature). Apply it. */
        Reset,
    }

    private val pending = ArrayDeque<String>()

    /** Last value sent to the parent or agreed with it; used to skip duplicate emits. */
    var lastEmitted: String? = null
        private set

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    /** Record a value the editor just sent to the parent. */
    fun emitted(bb: String) {
        pending.addLast(bb)
        while (pending.size > capacity) pending.removeFirst()
        lastEmitted = bb
    }

    /** Classify a value the parent passed in, given what the editor currently shows. */
    fun onParentValue(value: String, editorNow: String): Decision {
        if (value == editorNow) {
            pending.clear()
            lastEmitted = value
            return Decision.InSync
        }
        // Earliest match: the parent sees our emits in order, so later echoes can still follow.
        val idx = pending.indexOf(value)
        if (idx >= 0) {
            repeat(idx + 1) { pending.removeFirst() }
            return Decision.StaleEcho
        }
        pending.clear()
        lastEmitted = value
        return Decision.Reset
    }

    /** Number of emits not yet confirmed by the parent. Exposed for tests. */
    val pendingCount: Int get() = pending.size

    companion object {
        const val DEFAULT_CAPACITY = 64
    }
}

package io.github.ethanscottwalden.colpool.perf

/**
 * Timing and counting hook for the performance and Maps-usage checks (#50, #51; ADR 0020).
 * The debug build writes one Logcat line per event (tag `ColPoolPerf`); the release build does nothing.
 * Chosen by source set (`src/debug`, `src/release`), not by a flag, because minify is off.
 *
 * Privacy (POLICY, INTENT 6.3): an event carries a fixed name, whole-number fields (milliseconds, counts) and at most
 * one notification document id. Never an address, email, name, uid, query text or place id.
 */
interface PerfTrace {
    /** [id] is only ever a notification document id (it holds the series and rider ids, never a name). */
    fun event(name: String, id: String? = null, vararg fields: Pair<String, Long>)
}

/** The build's trace. */
object Perf {
    val trace: PerfTrace = PerfTraceFactory.create()
}

package io.github.ethanscottwalden.colpool.perf

internal object PerfTraceFactory {
    fun create(): PerfTrace = NoOpPerfTrace
}

/** Release builds: tracing does nothing. */
internal object NoOpPerfTrace : PerfTrace {
    override fun event(name: String, id: String?, vararg fields: Pair<String, Long>) = Unit
}

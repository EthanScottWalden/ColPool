package io.github.ethanscottwalden.colpool.perf

import android.util.Log

internal object PerfTraceFactory {
    fun create(): PerfTrace = LogcatPerfTrace()
}

/** Debug builds: `ColPoolPerf <name> [id=<doc id>] key=value ...` at info level. */
internal class LogcatPerfTrace : PerfTrace {
    override fun event(name: String, id: String?, vararg fields: Pair<String, Long>) {
        val line = buildString {
            append(name)
            if (id != null) append(" id=").append(id)
            for ((k, v) in fields) append(' ').append(k).append('=').append(v)
        }
        // Plain JVM unit tests have no Logcat; tracing must never break the app or a test.
        runCatching { Log.i(TAG, line) }
    }

    companion object {
        const val TAG = "ColPoolPerf"
    }
}

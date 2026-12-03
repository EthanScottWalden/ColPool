package io.github.ethanscottwalden.colpool.ui.export

import io.github.ethanscottwalden.colpool.data.export.ExportBackend
import io.github.ethanscottwalden.colpool.data.export.ExportFile
import io.github.ethanscottwalden.colpool.data.export.ExportFiles
import io.github.ethanscottwalden.colpool.data.export.ExportOutcome
import io.github.ethanscottwalden.colpool.data.export.ExportSummary
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred

/** Made-up data only. */
object ExportTestData {
    fun clockAt(iso: String): Clock = Clock.fixed(Instant.parse(iso), ZoneOffset.UTC)

    /** Nov 24, 2026, noon Pacific. */
    val NOON = clockAt("2026-11-24T20:00:00Z")

    fun file(rows: Int = 14, students: Int = 9, riderTrips: Int = 31, passenger: Double = 212.4, vehicle: Double = 163.9, name: String = "colpool_export_2026-10-05_2026-10-30.csv") =
        ExportFile("﻿\"notice\"\r\n", name, ExportSummary(rows, students, riderTrips, passenger, vehicle))
}

class FakeExportBackend : ExportBackend {
    var email: String? = "staff.demo@calbaptist.edu"
    var outcome: ExportOutcome = ExportOutcome.Success(ExportTestData.file())
    val calls = mutableListOf<Pair<String, String>>()
    /** When set, [export] suspends until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun export(from: String, to: String): ExportOutcome {
        calls += from to to
        gate?.await()
        return outcome
    }

    override fun accountEmail(): String? = email
}

class FakeExportFiles : ExportFiles {
    val saved = mutableListOf<Pair<String, String>>()
    var clears = 0
    var failSave = false

    override fun save(fileName: String, csv: String): String {
        if (failSave) throw java.io.IOException("disk full")
        saved += fileName to csv
        return "content://test.exports/exports/$fileName"
    }

    override fun clear() { clears++ }
}

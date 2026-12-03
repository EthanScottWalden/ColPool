package io.github.ethanscottwalden.colpool.ui.export

import io.github.ethanscottwalden.colpool.data.export.ExportFailure
import io.github.ethanscottwalden.colpool.data.export.FirebaseExportBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FirebaseExportBackendTest {
    private val ok = mapOf(
        "csv" to "﻿a\r\n", "fileName" to "colpool_export_2026-10-05_2026-10-30.csv",
        // The callable returns JSON numbers: whole numbers may arrive as Int, Long or Double.
        "summary" to mapOf("rows" to 14, "students" to 9L, "riderTrips" to 31.0, "passengerMiles" to 212.4, "vehicleMiles" to 164),
    )

    @Test fun parsesTheCallableResult() {
        val f = FirebaseExportBackend.parse(ok)!!
        assertEquals("﻿a\r\n", f.csv)
        assertEquals("colpool_export_2026-10-05_2026-10-30.csv", f.fileName)
        assertEquals(14, f.summary.rows)
        assertEquals(9, f.summary.students)
        assertEquals(31, f.summary.riderTrips)
        assertEquals(212.4, f.summary.passengerMiles, 0.0)
        assertEquals(164.0, f.summary.vehicleMiles, 0.0)
    }

    @Test fun malformedResultsAreRejected() {
        assertNull(FirebaseExportBackend.parse(null))
        assertNull(FirebaseExportBackend.parse(ok - "csv"))
        assertNull(FirebaseExportBackend.parse(ok - "fileName"))
        assertNull(FirebaseExportBackend.parse(ok + ("summary" to mapOf("rows" to 1))))
        assertNull(FirebaseExportBackend.parse(ok + ("summary" to "x")))
        assertNotNull(FirebaseExportBackend.parse(ok))
    }

    private fun invalid(reason: String?) = FirebaseExportBackend.mapFailure("INVALID_ARGUMENT", reason?.let { mapOf("reason" to it) })

    @Test fun mapsEachReason() {
        assertEquals(ExportFailure.DateInvalid, invalid("date-invalid"))
        assertEquals(ExportFailure.RangeStartAfterEnd, invalid("range-start-after-end"))
        assertEquals(ExportFailure.RangeEndAfterToday, invalid("range-end-after-today"))
        assertEquals(ExportFailure.Unknown, invalid("something-new"))
        assertEquals(ExportFailure.Unknown, invalid(null))
        assertEquals(ExportFailure.InstitutionOnly, FirebaseExportBackend.mapFailure("PERMISSION_DENIED", mapOf("reason" to "institution-only")))
        assertEquals(ExportFailure.Unknown, FirebaseExportBackend.mapFailure("PERMISSION_DENIED", null))
    }

    @Test fun mapsNetworkAndOtherCodes() {
        assertEquals(ExportFailure.Network, FirebaseExportBackend.mapFailure("UNAVAILABLE", null))
        assertEquals(ExportFailure.Network, FirebaseExportBackend.mapFailure("DEADLINE_EXCEEDED", null))
        assertEquals(ExportFailure.Unknown, FirebaseExportBackend.mapFailure("UNAUTHENTICATED", null))
        assertEquals(ExportFailure.Unknown, FirebaseExportBackend.mapFailure("INTERNAL", null))
    }
}

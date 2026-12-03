package io.github.ethanscottwalden.colpool.ui.export

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.ethanscottwalden.colpool.data.export.AndroidExportFiles
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidExportFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val files = AndroidExportFiles(context)
    private val dir = File(context.cacheDir, "exports")

    // FileProvider caches its folder roots per authority in a static map; Robolectric gives every test a new cache folder.
    @Before fun forgetCachedRoots() {
        val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        f.isAccessible = true
        (f.get(null) as MutableMap<*, *>).clear()
    }

    @Test fun writesTheCsvExactlyAsGivenWithOneBomAndCrlf() {
        val csv = "﻿\"notice\"\r\n\"Zoë\",\"a@b.c\"\r\n"
        files.save("colpool_export_2026-10-05_2026-10-30.csv", csv)
        val bytes = File(dir, "colpool_export_2026-10-05_2026-10-30.csv").readBytes()
        assertArrayEquals(csv.toByteArray(Charsets.UTF_8), bytes)
        assertEquals(listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), '"'.code.toByte()), bytes.take(4))
    }

    @Test fun savingDeletesPreviousExportsAndReturnsAContentUri() {
        files.save("one.csv", "a")
        val uri = files.save("two.csv", "b")
        assertEquals(listOf("two.csv"), dir.list()!!.toList())
        assertTrue(uri.startsWith("content://${context.packageName}.exports/"))
    }

    @Test fun clearDeletesEveryFile() {
        files.save("one.csv", "a")
        files.clear()
        assertFalse(dir.listFiles()!!.isNotEmpty())
    }

    @Test fun fileNamesCantEscapeTheFolder() {
        assertEquals("colpool_export_2026-10-05_2026-10-30.csv", AndroidExportFiles.safeName("colpool_export_2026-10-05_2026-10-30.csv"))
        assertEquals("_.._x.csv", AndroidExportFiles.safeName("../../x.csv"))
        assertFalse(AndroidExportFiles.safeName("../../x.csv").contains("/"))
        assertEquals("colpool_export.csv", AndroidExportFiles.safeName("..."))
    }
}

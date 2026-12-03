package io.github.ethanscottwalden.colpool.data.export

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File

/** Keeps the export in `cacheDir/exports/` only, exposed through the app's FileProvider (`res/xml/export_paths.xml`). */
class AndroidExportFiles(private val context: Context) : ExportFiles {
    private val dir get() = File(context.cacheDir, DIR)

    override fun save(fileName: String, csv: String): String {
        clear()
        dir.mkdirs()
        val file = File(dir, safeName(fileName))
        // The text already starts with the BOM: write the bytes as they are.
        file.writeBytes(csv.toByteArray(Charsets.UTF_8))
        return FileProvider.getUriForFile(context, "${context.packageName}.exports", file).toString()
    }

    override fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val DIR = "exports"

        /** Keeps the backend's name (`colpool_export_<from>_<to>.csv`) but never lets it carry a path or odd characters. */
        fun safeName(name: String): String {
            val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.')
            return if (cleaned.isEmpty()) "colpool_export.csv" else cleaned
        }
    }
}

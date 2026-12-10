package io.github.ethanscottwalden.colpool.perf

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #51 / RC-28: the app's only Maps dependency is the Places SDK, used for address entry and nowhere else.
 * Scans the committed sources, so a change that adds a map, location or a second Maps library fails CI.
 */
class MapsBoundaryTest {
    private val appDir = File(System.getProperty("user.dir") ?: ".")
    private val main = File(appDir, "src/main")
    private val toml = File(appDir, "../../gradle/libs.versions.toml")

    private fun sources(): List<File> =
        main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }.toList()

    private fun rel(f: File) = f.relativeTo(main).path.replace('\\', '/')

    @Test fun sourcesAreFound() {
        assertTrue("src/main not found from ${appDir.path}", sources().size > 50)
        assertTrue("libs.versions.toml not found at ${toml.path}", toml.isFile)
    }

    @Test fun placesIsUsedOnlyByTheAddressDataLayerAndTheContainer() {
        val users = sources().filter { "com.google.android.libraries.places" in it.readText() }.map(::rel)
        assertTrue("Places SDK used outside data/places and di/AppContainer.kt: $users", users.all { "/data/places/" in "/$it" || it.endsWith("/di/AppContainer.kt") })
        assertTrue("expected the Places SDK to be used", users.isNotEmpty())
    }

    @Test fun noMapDisplayOrLocationApis() {
        val banned = listOf(
            "com.google.android.gms.maps", "com.google.maps", "com.google.android.libraries.maps",
            "com.google.android.gms.location", "android.location", "com.google.maps.android",
        )
        val hits = sources().flatMap { f -> f.readLines().filter { l -> banned.any { it in l } }.map { rel(f) } }
        assertEquals("Map or location API referenced: $hits", emptyList<String>(), hits)
    }

    @Test fun noLocationPermissionOrMapsKeyInTheManifest() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue("location permission requested", "ACCESS_FINE_LOCATION" !in manifest && "ACCESS_COARSE_LOCATION" !in manifest)
        assertTrue("Maps SDK API key meta-data present", "com.google.android.geo.API_KEY" !in manifest)
    }

    @Test fun theOnlyMapsArtifactInTheVersionCatalogIsPlaces() {
        val coordinates = Regex("""module\s*=\s*"([^"]+)"""").findAll(toml.readText()).map { it.groupValues[1] }.toList()
        val maps = coordinates.filter { it.startsWith("com.google.android.gms") && ("maps" in it || "location" in it) || it.startsWith("com.google.android.libraries") || it.startsWith("com.google.maps") }
        assertEquals(listOf("com.google.android.libraries.places:places"), maps)
    }
}

/* Argentroom — bundled film-profile metadata equivalence, GPL-3.0-only. */
package com.argentroom.app

import com.argentroom.app.look.FilmProfileMetadata
import com.argentroom.app.look.SharedFilmProfileMetadata
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FilmProfileMetadataTest {
    @Test fun metadataIsExactlyTheHistoricalExtractionForAllBundledProfiles() {
        val candidates = listOf(
            File("../engine/spektra-core/src/main/assets/spektra/profiles"),
            File("engine/spektra-core/src/main/assets/spektra/profiles"),
        )
        val folder = candidates.firstOrNull { it.isDirectory }
        assertNotNull("Run from app module or repository root", folder)
        val profiles = folder!!.listFiles()!!.filter { it.extension == "json" }
        assertTrue("At least the legacy 34 profiles must be exercised", profiles.size >= 34)
        for (file in profiles) {
            val raw = file.readText()
            val info = JSONObject(raw).optJSONObject("info")
            val actual = SharedFilmProfileMetadata.parse(raw)
            assertEquals(file.name, info?.optString("reference_illuminant","").orEmpty(), actual.referenceIlluminant)
            assertEquals(file.name, info?.optString("use").orEmpty(), actual.use)
            assertEquals(file.name, info?.optString("antihalation").orEmpty(), actual.antihalation)
        }
    }

    @Test fun missingMetadataRetainsEmptyAndHistoricalDefaults() {
        assertEquals(FilmProfileMetadata(), SharedFilmProfileMetadata.parse("{}"))
        assertEquals(FilmProfileMetadata(), SharedFilmProfileMetadata.parse("""{"info":{}}"""))
        assertEquals(FilmProfileMetadata("T","cine","no"),
            SharedFilmProfileMetadata.parse("""{"info":{"reference_illuminant":"T","use":"cine","antihalation":"no"}}"""))
    }
}

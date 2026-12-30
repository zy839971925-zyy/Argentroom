/* Argentroom for Android — the real welcome and library entry actions. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.argentroom.app.library.LibraryFabMenu
import com.argentroom.app.settings.WelcomeFlow
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp")
class GalleryEntrySemanticsUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun identifiedGuideDismissAndLibraryOpenPhotoStayDistinctFromOtherActions() {
        val welcome = mutableStateOf(true)
        var open = 0
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                Box(Modifier.fillMaxSize()) {
                    if (welcome.value) {
                        WelcomeFlow(onFinish = { welcome.value = false })
                    } else {
                        LibraryFabMenu(
                            onOpenPhoto = { open++ },
                            onOpenRaw = { error("RAW is a different choice") },
                            onImportPhotos = { error("Batch import is not single-photo open") },
                            onImportFiles = { error("File import is a different choice") },
                            onChooseFolder = { error("In-place browsing is a different choice") },
                            changingFolder = false,
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("ar_library_add").assertDoesNotExist()
        compose.onNodeWithTag("ar_welcome_dismiss").assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_library_open_photo").assertDoesNotExist()
        compose.onNodeWithTag("ar_library_add").assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_library_open_photo").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, open) }
        compose.onNodeWithTag("ar_library_open_photo").assertDoesNotExist()
    }
    @Test fun privateOriginalArchiveOpensWithoutAnyPickerOrCameraPermission() {
        var archive=0
        compose.setContent {
            SpektraTheme(dark=false,dynamicColor=false) {
                Box(Modifier.fillMaxSize()) {
                    LibraryFabMenu(
                        onOpenPhoto={error("photo picker not requested")},onOpenRaw={error("document picker not requested")},
                        onImportPhotos={error("import not requested")},onImportFiles={error("import not requested")},
                        onChooseFolder={error("folder picker not requested")},changingFolder=false,
                        onOpenArchive={archive++},
                    )
                }
            }
        }
        compose.onNodeWithTag("ar_library_add").assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_library_original_archive").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1,archive) }
        compose.onNodeWithTag("ar_library_original_archive").assertDoesNotExist()
    }
}

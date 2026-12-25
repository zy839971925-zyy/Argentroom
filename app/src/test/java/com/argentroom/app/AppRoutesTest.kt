package com.argentroom.app

import com.argentroom.app.settings.StartScreen
import kotlinx.serialization.ExperimentalSerializationApi
import org.junit.Assert.assertEquals
import org.junit.Test

class AppRoutesTest {
    @Test fun everyScreenHasExactlyOneRoute() {
        val routes = listOf(
            EditorRoute,
            SettingsRoute,
            DiagnosticsRoute,
            AboutRoute,
            HowToRoute,
            LibraryRoute,
            CameraRoute,
            FilmCurvesRoute("kodak_portra_400", "Portra 400"),
            PrintCurvesRoute("kodak_portra_endura", "Endura"),
        )
        assertEquals(Screen.entries.toSet(), routes.map { it.screen }.toSet())
        assertEquals(Screen.entries.size, routes.size)
    }

    /** rememberNavBackStack saves routes with their generated serializers. */
    @OptIn(ExperimentalSerializationApi::class)
    @Test fun routesWithArgumentsAreSerializable() {
        val film = FilmCurvesRoute.serializer().descriptor
        assertEquals(listOf("profileId", "displayName"), (0 until film.elementsCount).map(film::getElementName))
        val print = PrintCurvesRoute.serializer().descriptor
        assertEquals(listOf("profileId", "displayName"), (0 until print.elementsCount).map(print::getElementName))
        EditorRoute.serializer()
    }

    @Test fun resolveHomeScreenFallsBackToLibraryWithoutCameraHardware() {
        assertEquals(StartScreen.CAMERA, resolveHomeScreen(StartScreen.CAMERA, hasCamera = true))
        assertEquals(StartScreen.LIBRARY, resolveHomeScreen(StartScreen.CAMERA, hasCamera = false))
        assertEquals(StartScreen.LIBRARY, resolveHomeScreen(StartScreen.LIBRARY, hasCamera = true))
        assertEquals(StartScreen.LIBRARY, resolveHomeScreen(StartScreen.LIBRARY, hasCamera = false))
    }

    @Test fun initialHomeRoutesOpenCameraOnlyOnNormalStartWithHardware() {
        assertEquals(
            listOf(EditorRoute, LibraryRoute, CameraRoute),
            initialHomeRoutes(StartScreen.CAMERA, hasCamera = true, firstRun = false, hasPendingEntry = false).toList(),
        )
        assertEquals(
            listOf(EditorRoute, LibraryRoute),
            initialHomeRoutes(StartScreen.CAMERA, hasCamera = false, firstRun = false, hasPendingEntry = false).toList(),
        )
        assertEquals(
            listOf(EditorRoute, LibraryRoute),
            initialHomeRoutes(StartScreen.CAMERA, hasCamera = true, firstRun = true, hasPendingEntry = false).toList(),
        )
        assertEquals(
            listOf(EditorRoute, LibraryRoute),
            initialHomeRoutes(StartScreen.CAMERA, hasCamera = true, firstRun = false, hasPendingEntry = true).toList(),
        )
        assertEquals(
            listOf(EditorRoute, LibraryRoute),
            initialHomeRoutes(StartScreen.LIBRARY, hasCamera = true, firstRun = false, hasPendingEntry = false).toList(),
        )
    }
}

/*
 * Argentroom for Android. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 *
 * Navigation 3 routes (#274). Each destination is a NavKey that carries its own arguments,
 * so the back stack alone says what is on screen and survives rotation
 * through rememberNavBackStack. The editor is always the root entry and is never popped.
 */
package com.argentroom.app

import androidx.navigation3.runtime.NavKey
import com.argentroom.app.settings.StartScreen
import kotlinx.serialization.Serializable

@Serializable internal data object EditorRoute : NavKey

@Serializable internal data object SettingsRoute : NavKey

@Serializable internal data object DiagnosticsRoute : NavKey

@Serializable internal data object AboutRoute : NavKey

@Serializable internal data object HowToRoute : NavKey

@Serializable internal data object LibraryRoute : NavKey

/** The film camera (拍摄直出), opened from the Library (C03; restored in C05). */
@Serializable internal data object CameraRoute : NavKey

@Serializable internal data class FilmCurvesRoute(val profileId: String, val displayName: String) : NavKey

@Serializable internal data class PrintCurvesRoute(val profileId: String, val displayName: String) : NavKey

/** The [Screen] name a route publishes to the test probe. */
internal val NavKey.screen: Screen
    get() = when (this) {
        EditorRoute -> Screen.EDITOR
        SettingsRoute -> Screen.SETTINGS
        DiagnosticsRoute -> Screen.DIAGNOSTICS
        AboutRoute -> Screen.ABOUT
        HowToRoute -> Screen.HOWTO
        LibraryRoute -> Screen.LIBRARY
        CameraRoute -> Screen.CAMERA
        is FilmCurvesRoute -> Screen.CURVES_FILM
        is PrintCurvesRoute -> Screen.CURVES_PRINT
        else -> error("unknown route $this")
    }

/** Only the actually visible camera may hide system bars. Do not inherit immersive mode from
 * a still-composed outgoing or predictive-back destination, setup, update or external entry. */
internal fun immersiveCameraRoute(
    route: NavKey?,
    coveredByModal: Boolean,
    externalEntryPending: Boolean,
): Boolean = route == CameraRoute && !coveredByModal && !externalEntryPending

/** Resolves the effective home destination for a normal launcher start (ACTION_MAIN). */
internal fun resolveHomeScreen(startScreen: StartScreen, hasCamera: Boolean): StartScreen =
    if (startScreen == StartScreen.CAMERA && hasCamera) StartScreen.CAMERA else StartScreen.LIBRARY

/** Initial Navigation 3 stack on a fresh process start. */
internal fun initialHomeRoutes(
    startScreen: StartScreen,
    hasCamera: Boolean,
    firstRun: Boolean,
    hasPendingEntry: Boolean,
): Array<NavKey> =
    if (!firstRun && !hasPendingEntry && resolveHomeScreen(startScreen, hasCamera) == StartScreen.CAMERA) {
        arrayOf(EditorRoute, LibraryRoute, CameraRoute)
    } else {
        arrayOf(EditorRoute, LibraryRoute)
    }

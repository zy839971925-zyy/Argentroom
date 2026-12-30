/*
 * Argentroom for Android — persisted app settings. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A thin Preferences DataStore store (#276; migrated from SharedPreferences on first use)
 * for app-level preferences that are NOT part of the per-image SpektraParams tree: the default output color space, preview resolution,
 * default film/print profiles, export format + quality, theme, and the onboarding
 * "seen" flag. ParamsState owns the render parameters; this owns the app's defaults and
 * chrome. Reads come from an in-memory snapshot; writes go to it at once and to disk in order
 * (see [SettingsDataStore]).
 *
 * applyDefaultsTo() seeds a fresh ParamsState with the user's saved defaults on launch.
 */
package com.argentroom.app.settings

import com.argentroom.app.R
import com.argentroom.app.camera.CameraShotSettings
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraParams
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** App theme preference. [display] is the stable English name (logs); the UI shows [labelRes]. */
enum class ThemeMode(val display: String, @StringRes val labelRes: Int) {
    SYSTEM("System default", R.string.theme_mode_system),
    LIGHT("Light", R.string.theme_mode_light),
    DARK("Dark", R.string.theme_mode_dark),
}

/** Destination opened on a normal launcher start. Incoming shares/VIEWs and explicit shortcuts still win. */
enum class StartScreen(val key: String, @StringRes val labelRes: Int) {
    LIBRARY("library", R.string.start_screen_library),
    CAMERA("camera", R.string.start_screen_camera),
    ;

    companion object {
        fun fromKey(key: String?): StartScreen =
            entries.firstOrNull { it.key == key } ?: LIBRARY
    }
}

/**
 * Persisted application settings. Construct lazily via [AppSettings.from] (which caches
 * a single instance per process). All setters write through to [SettingsDataStore].
 */
class AppSettings private constructor(
    private val store: SettingsDataStore,
    /** Only the dev-only big-cores switch and its legacy key; see [bigCores]. */
    private val experimentPrefs: SharedPreferences,
    private val appContext: Context,
) : SettingsStore {

    var seenOnboarding: Boolean
        get() = store[KEY_SEEN_ONBOARDING] ?: false
        set(v) { store.edit { it[KEY_SEEN_ONBOARDING] = v } }

    /**
     * Whether the app has already asked for POST_NOTIFICATIONS (in setup or at first export). It is
     * asked once; after that the system setting is the user's to change, and the app never
     * prompts again on its own.
     */
    var askedNotificationPermission: Boolean
        get() = store[KEY_ASKED_NOTIFICATIONS] ?: false
        set(v) { store.edit { it[KEY_ASKED_NOTIFICATIONS] = v } }

    /** Local UI density. Null distinguishes an unchosen default from an explicit Pro selection. */
    var simpleEditor: Boolean?
        get() = store[KEY_SIMPLE_EDITOR]
        set(v) {
            store.edit { prefs ->
                if (v == null) prefs.remove(KEY_SIMPLE_EDITOR) else prefs[KEY_SIMPLE_EDITOR] = v
            }
        }

    /** Pre-workspace installs: only read as a migration hint; no auto-open on entry. */
    var seenEditorCoach: Boolean
        get() = store[KEY_SEEN_EDITOR_COACH] ?: false
        set(v) { store.edit { it[KEY_SEEN_EDITOR_COACH] = v } }

    /**
     * GPU LUT preview (default OFF — opt-in). When on, the FIT view renders the current
     * look instantly by GPU-sampling the engine's baked 3D LUT instead of a ~1s CPU render
     * per edit. This loupe is a separate approximation from the Vulkan engine route (how the
     * app renders and exports since 294d3dc); it never affects export.
     *
     * DEFAULT OFF: the current GLSurfaceView-based surface churns (continuous buffer
     * re-allocation / dropped frames) when the editor's preview area resizes during panel
     * animations, and can grow over the bottom controls — observed on SM-S948W as a frame
     * hang plus a hidden export button. Being reimplemented on a resize-friendly surface
     * (TextureView) before it can be safe to default on. Enable here to try it meanwhile.
     */
    //
    // NOT part of "the app runs on the GPU". This switches the preview SURFACE
    // (LutGpuPreview's GLSurfaceView), not any compute: the spectral engine's
    // GPU route is gpuEngine / gpuExportEngine above. It stays OFF and its
    // toggle was removed with theirs, because defaulting it on would ship the
    // documented frame hang AND the hidden export button below -- which would
    // reach users as "I cannot export", the very report this release is meant
    // to answer. Restore the toggle when the TextureView rewrite lands.
    var gpuPreview: Boolean
        get() = false
        set(v) { store.edit { it[KEY_GPU_PREVIEW] = v } }

    /**
     * Pin the render pool to the device's performance cores.
     *
     * MEASURED A REGRESSION ON A WHOLE RENDER. Kept as a pref-only experiment
     * switch; there is deliberately no Settings UI for it.
     *
     * The microbenchmark said 1.51x (SM-S948W, halation path, 1024x768: 71.86 ms
     * unpinned vs 47.58 ms pinned), and capping the pool without pinning did NOT
     * reproduce it, so core placement really was the mechanism THERE. It did not
     * survive the end-to-end pipeline. A 12.5 MP export on the same device:
     *
     * ```
     *   OFF  median 14476 ms          ON  median 20458 ms      1.41x SLOWER
     *   grain          3620 -> 8612 ms  (2.38x) = 83% of the regression
     *   filming_expose  177 ->  391 ms  (2.20x)
     *   dir_couplers   1349 -> 1466 ms  (1.09x) — essentially immune
     *   halation       2055 -> 2159 ms  (1.05x) — essentially immune
     * ```
     *
     * Why: pinning also caps the pool to the big-core count (parallel.cpp), so ON is
     * 2 workers on 2 prime cores against OFF's 8 workers across all 8 — 9.48 GHz of
     * aggregate clock against 31.26 GHz. A 1.31x per-core clock edge cannot cover a
     * 3.3x compute deficit. The microbenchmark was one spatial filter on a small
     * fixture, where thread-spawn overhead dominates and 2 workers legitimately beat
     * 8; a full-resolution render is nothing like that.
     *
     * Output is unaffected either way — affinity moves only WHERE a chunk runs, and
     * every worker count is byte-identical under the parity gate's thread-invariance
     * contract. That half held up. Default OFF, and it should stay off.
     */
    var bigCores: Boolean
        get() = experimentPrefs.getBoolean(KEY_BIG_CORES, false)
        set(v) { experimentPrefs.edit().putBoolean(KEY_BIG_CORES, v).apply() }

    /**
     * One-time cleanup of the ORIGINAL `big_cores` key.
     *
     * When the Settings row was removed, nothing wrote that key any more but
     * EngineHolder still read and honoured it — so anyone who had ever flipped the
     * switch was left permanently 1.41x slow, with no UI to discover it and no way
     * to turn it off. The key above is deliberately a NEW name, so a stale value can
     * never be honoured again; this drops the old one so it does not linger.
     */
    fun clearLegacyBigCores() {
        if (experimentPrefs.contains(LEGACY_KEY_BIG_CORES)) {
            experimentPrefs.edit().remove(LEGACY_KEY_BIG_CORES).apply()
            Diag.i("cleared legacy big_cores pref (feature was measured 1.41x slower)")
        }
    }

    /**
     * GPU ENGINE (Vulkan, GPU M1 #146) — distinct from [gpuPreview] (the GLES LUT
     * loupe overlay above): the film simulation itself runs on the GPU for
     * interactive previews (~2e-6 from the CPU chain, tighter than the preview's
     * 3D LUT at ~5e-5 — see PR #145). ON for every render since 294d3dc and the
     * user-facing toggle is gone. The route is gated by a one-time on-device
     * self-check and falls back to the CPU engine automatically, so "GPU" means
     * "GPU where this device proves it agrees with the CPU", not "GPU
     * unconditionally". The pref key is kept and written so an existing install
     * that had it OFF is not stuck there; the getter ignores it.
     */
    var gpuEngine: Boolean
        get() = true
        set(v) { store.edit { it[KEY_GPU_ENGINE] = v } }

    /** Validated Vulkan stages are used for full-resolution app exports. */
    var gpuExportEngine: Boolean
        get() = true
        set(v) { store.edit { it[KEY_GPU_EXPORT] = v } }

    override var fastExportNoise: Boolean
        get() = store[KEY_FAST_EXPORT_NOISE] ?: true // C06: export speed target (50 MP <= 5 s) needs the GPU grain sampler; same distributions, different realisation
        set(v) { store.edit { it[KEY_FAST_EXPORT_NOISE] = v } }

    /**
     * Settings > "Exact export" (R6). OFF by default, for new AND existing installs: the key
     * is new in 1.2.0, so no install has a stored value and everyone starts on the Fast
     * render route (spk_params.fast_render). ON switches full-resolution exports (and the
     * idle export pre-render) to the reference path. The interactive editor preview still
     * uses Fast. Changing render algorithms can change output on either path.
     */
    override var exactExport: Boolean
        get() = exactExportOrDefault(store[KEY_EXACT_EXPORT])
        set(v) { store.edit { it[KEY_EXACT_EXPORT] = v } }

    /** Whether renders take the Fast route ([exactExport] off). */
    val fastRender: Boolean get() = !exactExport

    /**
     * PROGRESSIVE LADDER rung (perf lab). Longest edge of the live DRAFT render that
     * runs while a slider is being dragged, before the crisp settle pass lands.
     *
     * Was the fixed constant [DRAFT_RENDER_MAX_PX]; made a setting so the coarse/fine
     * trade can be swept on a real device instead of guessed. Lower tracks the finger
     * more closely; higher makes the live frame a better preview of the settle result.
     * Clamped to a band where the step-down is still meaningful — below 128 the frame
     * is too coarse to judge a colour edit by, and above 512 the draft costs enough
     * that it stops being a draft.
     *
     * Defaults to [DRAFT_RENDER_MAX_PX], so an untouched install renders as before.
     */
    override var draftRenderMaxPx: Int
        get() = (store[KEY_DRAFT_MAX_PX] ?: DRAFT_RENDER_MAX_PX).coerceIn(128, 512)
        set(v) { store.edit { it[KEY_DRAFT_MAX_PX] = v.coerceIn(128, 512) } }

    /**
     * Auto draft size (#299): start from the device tier and let [DraftEdgeCalibrator]
     * move it from measured draft times. Defaults ON for installs that never chose a
     * draft size; an install that already set one keeps it (auto off) until the user
     * turns Auto on.
     */
    override var draftRenderAuto: Boolean
        get() = store[KEY_DRAFT_AUTO] ?: (KEY_DRAFT_MAX_PX !in store)
        set(v) { store.edit { it[KEY_DRAFT_AUTO] = v } }

    /** Draft edge to render at right now: calibrated when Auto, else the manual value. */
    fun effectiveDraftEdge(): Int =
        if (draftRenderAuto) AdaptivePreview.calibrator(appContext).edge else draftRenderMaxPx

    /** Feed a completed draft's timing to the calibrator (no-op when Auto is off). */
    fun recordDraftTiming(edge: Int, elapsedMs: Long) {
        Diag.i("render mode=draft edge=$edge ${elapsedMs}ms auto=$draftRenderAuto")
        if (!draftRenderAuto) return
        val before = AdaptivePreview.calibrator(appContext).edge
        val after = AdaptivePreview.calibrator(appContext).record(edge, elapsedMs)
        if (after != before) Diag.i("auto draft edge $before -> $after (draft ${elapsedMs}ms at $edge)")
    }

    /**
     * The folder the Library shows (an OpenDocumentTree URI), or null when none was chosen.
     * Its persisted read grant is kept by [SourceAccessCoordinator]'s reconciliation.
     */
    var libraryTreeUri: String?
        get() = store[KEY_LIBRARY_TREE]
        set(v) {
            store.edit { if (v == null) it.remove(KEY_LIBRARY_TREE) else it[KEY_LIBRARY_TREE] = v }
        }

    /** The Library's sort and filter, as [LibraryQuery.encode]; null = newest first, all frames. */
    var libraryQuery: String?
        get() = store[KEY_LIBRARY_QUERY]
        set(v) {
            store.edit { if (v == null) it.remove(KEY_LIBRARY_QUERY) else it[KEY_LIBRARY_QUERY] = v }
        }

    override var exportPreparation: ExportPreparationMode
        get() = ExportPreparationMode.fromPersisted(store[KEY_EXPORT_PREPARATION])
        set(v) { store.edit { it[KEY_EXPORT_PREPARATION] = v.name } }

    override var darkroomAnimation: Boolean
        get() = store[KEY_DARKROOM_ANIMATION] ?: true
        set(v) { store.edit { it[KEY_DARKROOM_ANIMATION] = v } }

    override var studioStyle: StudioStyle
        get() = StudioStyle.fromKey(store[KEY_STUDIO_STYLE])
        set(v) { store.edit { it[KEY_STUDIO_STYLE] = v.key } }

    override var reduceMotion: Boolean
        get() = store[KEY_REDUCE_MOTION] ?: false
        set(v) { store.edit { it[KEY_REDUCE_MOTION] = v } }

    override var hapticsEnabled: Boolean
        get() = store[KEY_HAPTICS_ENABLED] ?: true
        set(v) { store.edit { it[KEY_HAPTICS_ENABLED] = v } }

    override var reduceTransparency: Boolean
        get() = store[KEY_REDUCE_TRANSPARENCY] ?: false
        set(v) { store.edit { it[KEY_REDUCE_TRANSPARENCY] = v } }

    override var theme: ThemeMode
        get() = runCatching { ThemeMode.valueOf(store[KEY_THEME] ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
        set(v) { store.edit { it[KEY_THEME] = v.name } }

    override var startScreen: StartScreen
        get() = StartScreen.fromKey(store[KEY_START_SCREEN])
        set(v) { store.edit { it[KEY_START_SCREEN] = v.key } }

    /**
     * Material You: derive the palette from the user's wallpaper (API 31+). Defaults ON, which is
     * the platform's own default behaviour; the stored value is still honoured on devices that
     * cannot do it, so toggling it on an older phone is remembered rather than silently discarded.
     */
    override var dynamicColor: Boolean
        get() = store[KEY_DYNAMIC_COLOR] ?: true
        set(v) { store.edit { it[KEY_DYNAMIC_COLOR] = v } }

    /**
     * Legacy preference retained for old settings documents. Route-owned camera-only system
     * bars no longer use this setting or expose it as an editor toggle.
     */
    override var fullScreenEditing: Boolean
        get() = store[KEY_FULL_SCREEN] ?: true
        set(v) { store.edit { it[KEY_FULL_SCREEN] = v } }

    /** Opt-in baseline for new edits only. Missing keys keep the classic scanner. */
    override var defaultColourIntent: ColourIntent
        get() = ColourIntent.forNewEdit(store[KEY_COLOUR_INTENT])
        set(v) { store.edit { it[KEY_COLOUR_INTENT] = ColourIntent.forNewEdit(v.name).name } }

    override var defaultOutputColorSpace: ColorSpace
        get() = runCatching { ColorSpace.valueOf(store[KEY_OUTPUT_CS] ?: ColorSpace.SRGB.name) }
            .getOrDefault(ColorSpace.SRGB)
        set(v) { store.edit { it[KEY_OUTPUT_CS] = v.name } }

    override var previewMaxSize: Int
        get() = store[KEY_PREVIEW_MAX] ?: 640
        set(v) { store.edit { it[KEY_PREVIEW_MAX] = v } }

    /**
     * Auto preview size (#299): pick the settle-preview edge from device RAM, CPU and
     * screen ([autoPreviewEdges]). Defaults ON for installs that never chose a size; an
     * install that already set one keeps it (auto off) until the user turns Auto on.
     */
    override var previewMaxSizeAuto: Boolean
        get() = store[KEY_PREVIEW_AUTO] ?: (KEY_PREVIEW_MAX !in store)
        set(v) { store.edit { it[KEY_PREVIEW_AUTO] = v } }

    /** The device's auto edges (cached per process). */
    internal fun autoPreviewEdges(): AutoPreviewEdges = AdaptivePreview.edges(appContext)

    /** True area RAW anti-aliasing in the editor; never changes the export. */
    var rawAreaPreview: Boolean
        get() = store[KEY_RAW_AREA_PREVIEW] ?: false
        set(v) { store.edit { it[KEY_RAW_AREA_PREVIEW] = v } }

    /** Preview edge a new editor session starts with. */
    fun effectivePreviewMaxSize(): Int =
        if (previewMaxSizeAuto) autoPreviewEdges().previewEdge else previewMaxSize

    override var defaultFilmProfile: String
        get() = store[KEY_FILM]?.takeIf { it.isNotBlank() } ?: NEW_PHOTO_DEFAULT_FILM
        set(v) { store.edit { it[KEY_FILM] = v } }

    override var defaultPrintProfile: String
        get() = store[KEY_PRINT] ?: ""
        set(v) { store.edit { it[KEY_PRINT] = v } }

    override var exportFormat: ExportFormat
        get() = runCatching { ExportFormat.valueOf(store[KEY_EXPORT_FMT] ?: ExportFormat.PNG.name) }
            .getOrDefault(ExportFormat.PNG)
        set(v) { store.edit { it[KEY_EXPORT_FMT] = v.name } }

    override var exportQuality: Int
        get() = (store[KEY_EXPORT_Q] ?: 95).coerceIn(1, 100)
        set(v) { store.edit { it[KEY_EXPORT_Q] = v.coerceIn(1, 100) } }

    /**
     * Whether to preserve GPS/location EXIF tags when copying source metadata into
     * exported images. Defaults to FALSE (strip location) — the privacy-safe default
     * for a shareable photo app (security review F3). All other EXIF (camera/lens/
     * exposure/date) is always copied; this toggle only governs the GPS block.
     */
    override var exportKeepGps: Boolean
        get() = store[KEY_EXPORT_KEEP_GPS] ?: false
        set(v) { store.edit { it[KEY_EXPORT_KEEP_GPS] = v } }

    override var exportBorder: FilmBorder
        get() = FilmBorder.parse(store[KEY_EXPORT_BORDER])
        set(v) { store.edit { it[KEY_EXPORT_BORDER] = v.name } }

    override var exportFrame: FrameLook
        get() = runCatching { FrameLook.fromJson(store[KEY_EXPORT_FRAME]?.let(::JSONObject)) }
            .getOrDefault(FrameLook())
        set(v) { store.edit { it[KEY_EXPORT_FRAME] = v.toJson().toString() } }

    override var exportFrameSpec: FrameSpec
        get() = FrameSpec(exportBorder, exportFrame)
        set(value) {
            store.edit { prefs ->
                prefs[KEY_EXPORT_BORDER] = value.style.name
                prefs[KEY_EXPORT_FRAME] = value.look.toJson().toString()
            }
        }

    /** Whether saved settings have been read; see [SettingsDataStore.awaitLoaded]. */
    val isLoaded: Boolean get() = store.isLoaded

    /** Suspends until saved settings have been read (the splash screen waits on this). */
    suspend fun awaitLoaded() = store.awaitLoaded()

    internal val persistenceFailed get() = store.writeFailed
    internal fun retryPersistence() = store.retryPersistence()

    /** Waits up to [timeoutMs] for queued writes to reach disk; see [SettingsDataStore.flush]. */
    fun flush(timeoutMs: Long): Boolean = store.flush(timeoutMs)

    /** Read one immutable Preferences revision so a queued camera capture never gets half
     * of a later frame/colour change, or a more permissive location policy mid-development. */
    internal fun cameraShotSettings(): CameraShotSettings {
        val prefs = store.data.value
        return CameraShotSettings(
            defaultFilm = prefs[KEY_FILM]?.takeIf { it.isNotBlank() } ?: NEW_PHOTO_DEFAULT_FILM,
            defaultPrint = prefs[KEY_PRINT].orEmpty(),
            colourIntent = ColourIntent.forNewEdit(prefs[KEY_COLOUR_INTENT]),
            colorSpace = runCatching { ColorSpace.valueOf(prefs[KEY_OUTPUT_CS] ?: ColorSpace.SRGB.name) }
                .getOrDefault(ColorSpace.SRGB),
            quality = (prefs[KEY_EXPORT_Q] ?: 95).coerceIn(1, 100),
            frame = FrameSpec(
                FilmBorder.parse(prefs[KEY_EXPORT_BORDER]),
                runCatching { FrameLook.fromJson(prefs[KEY_EXPORT_FRAME]?.let(::JSONObject)) }
                    .getOrDefault(FrameLook()),
            ),
            keepGps = prefs[KEY_EXPORT_KEEP_GPS] ?: false,
            fastRender = !exactExportOrDefault(prefs[KEY_EXACT_EXPORT]),
            fastNoise = prefs[KEY_FAST_EXPORT_NOISE] ?: true,
        )
    }

    /**
     * Seed a freshly constructed [state] with the saved app defaults. Profile defaults
     * are only applied when they appear in [availableProfiles] (so a stale id can't make
     * the picker show a profile the engine doesn't know).
     */
    fun applyDefaultsTo(state: ParamsState, availableProfiles: List<String>) {
        defaultColourIntent.applyTo(state)
        state.outputColorSpace = defaultOutputColorSpace
        state.previewMaxSize = effectivePreviewMaxSize()
        state.rawAreaPreview = rawAreaPreview
        state.gpuEngine = gpuEngine
        state.gpuExport = gpuExportEngine
        // The interactive preview always takes the Fast route (ParamsState.fastRender
        // defaults ON); Exact export governs full-resolution exports only (forAppExport).
        state.fastRender = true
        freshFilmId(defaultFilmProfile, availableProfiles)?.let { film ->
            state.filmProfile = film
            // A reversal stock is normally viewed as a direct positive; the saved
            // print profile remains available if the photographer switches modes.
            state.scanFilm = film == NEW_PHOTO_DEFAULT_FILM ||
                com.argentroom.app.silverphase.SpCatalog.stock(appContext, film)?.isPositive == true
        }
        if (defaultPrintProfile.isNotBlank() && defaultPrintProfile in availableProfiles) {
            state.printProfile = defaultPrintProfile
        }
        // A black-and-white default film with a colour default paper would render orange.
        if (SilverPrint.isMismatched(state.filmProfile, state.printProfile) &&
            SilverPrint.MULTIGRADE in availableProfiles
        ) {
            state.printProfile = SilverPrint.MULTIGRADE
        }
    }

    companion object {
        private const val PREFS_NAME = "argentroom_settings"
        private val KEY_SEEN_ONBOARDING = booleanPreferencesKey("seen_onboarding")
        private val KEY_SIMPLE_EDITOR = booleanPreferencesKey("simple_editor")
        private val KEY_SEEN_EDITOR_COACH = booleanPreferencesKey("seen_editor_coach")
        private val KEY_GPU_PREVIEW = booleanPreferencesKey("gpu_preview")
        private val KEY_GPU_ENGINE = booleanPreferencesKey("gpu_engine_preview")
        private val KEY_GPU_EXPORT = booleanPreferencesKey("gpu_engine_export")
        private val KEY_FAST_EXPORT_NOISE = booleanPreferencesKey("export_fast_noise")
        // New in DataStore only (R6, 1.2.0): not in MIGRATED_KEYS.
        private val KEY_EXACT_EXPORT = booleanPreferencesKey("export_exact_route")
        private val KEY_DRAFT_MAX_PX = intPreferencesKey("draft_render_max_px")
        private val KEY_DRAFT_AUTO = booleanPreferencesKey("draft_render_auto")
        // Renamed from "big_cores". The old key must never be read again — see
        // clearLegacyBigCores(). This one exists only so an A/B can still be driven
        // from a shell without a UI; it is not a product setting. Both stay in the
        // SharedPreferences file (not migrated to DataStore) so a shell can still set it.
        private const val KEY_BIG_CORES = "big_cores_experiment"
        private const val LEGACY_KEY_BIG_CORES = "big_cores"
        // DataStore-only keys: there are no legacy SharedPreferences values to migrate.
        private val KEY_EXPORT_PREPARATION = stringPreferencesKey("export_preparation")
        private val KEY_DARKROOM_ANIMATION = booleanPreferencesKey("darkroom_animation")
        private val KEY_STUDIO_STYLE = stringPreferencesKey("studio_style")
        private val KEY_REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        private val KEY_HAPTICS_ENABLED = booleanPreferencesKey("studio_haptics")
        private val KEY_REDUCE_TRANSPARENCY = booleanPreferencesKey("reduce_transparency")
        private val KEY_THEME = stringPreferencesKey("theme")
        private val KEY_START_SCREEN = stringPreferencesKey("start_screen")
        private val KEY_LIBRARY_TREE = stringPreferencesKey("library_tree_uri")
        private val KEY_LIBRARY_QUERY = stringPreferencesKey("library_query")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val KEY_COLOUR_INTENT = stringPreferencesKey("default_colour_intent")
        private val KEY_OUTPUT_CS = stringPreferencesKey("output_color_space")
        private val KEY_PREVIEW_MAX = intPreferencesKey("preview_max_size")
        private val KEY_PREVIEW_AUTO = booleanPreferencesKey("preview_max_size_auto")
        private val KEY_RAW_AREA_PREVIEW = booleanPreferencesKey("raw_area_preview")
        private val KEY_FILM = stringPreferencesKey("default_film_profile")
        private val KEY_PRINT = stringPreferencesKey("default_print_profile")
        private val KEY_EXPORT_FMT = stringPreferencesKey("export_format")
        private val KEY_EXPORT_Q = intPreferencesKey("export_quality")
        private val KEY_EXPORT_KEEP_GPS = booleanPreferencesKey("export_keep_gps")
        // New in DataStore only; never lived in SharedPreferences, so not in MIGRATED_KEYS.
        private val KEY_EXPORT_BORDER = stringPreferencesKey("export_border")
        // New in DataStore only, like KEY_EXPORT_BORDER: not in MIGRATED_KEYS.
        private val KEY_EXPORT_FRAME = stringPreferencesKey("export_frame")
        private val KEY_FULL_SCREEN = booleanPreferencesKey("full_screen_editing")
        // New in DataStore only, like KEY_EXPORT_BORDER: not in MIGRATED_KEYS.
        private val KEY_ASKED_NOTIFICATIONS = booleanPreferencesKey("asked_notification_permission")

        /** Every key that moves from SharedPreferences to DataStore (all but big cores). */
        private val MIGRATED_KEYS: Set<String> = setOf(
            KEY_SEEN_ONBOARDING, KEY_SEEN_EDITOR_COACH, KEY_GPU_PREVIEW, KEY_GPU_ENGINE,
            KEY_GPU_EXPORT, KEY_DRAFT_MAX_PX, KEY_DRAFT_AUTO, KEY_THEME, KEY_DYNAMIC_COLOR,
            KEY_OUTPUT_CS, KEY_PREVIEW_MAX, KEY_PREVIEW_AUTO, KEY_FILM, KEY_PRINT,
            KEY_EXPORT_FMT, KEY_EXPORT_Q, KEY_EXPORT_KEEP_GPS,
        ).mapTo(HashSet()) { it.name }

        @Volatile private var instance: AppSettings? = null

        fun from(ctx: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(
                    SettingsDataStore.create(
                        ctx,
                        PREFS_NAME,
                        MIGRATED_KEYS,
                        CoroutineScope(SupervisorJob() + ProcessDispatchers.io),
                    ),
                    ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                    ctx.applicationContext,
                ).also { instance = it }
            }
    }
}


/** Exact export is opt-in: an absent key (every install before 1.2.0) means Fast. */
internal fun exactExportOrDefault(stored: Boolean?): Boolean = stored ?: false

/**
 * Applies export-only runtime settings without changing the photo's saved recipe.
 * [fastRender] picks the R6 render route (true = Fast, the app default; false = Exact).
 * It lands in SpektraParams.settings, so every cache key built from these params
 * (ExportCacheKey, RenderPayloads.key) differs between the two routes.
 */
internal fun SpektraParams.forAppExport(fastNoise: Boolean, fastRender: Boolean): SpektraParams = copy(
    settings = settings.copy(gpuExport = true, fastExportNoise = fastNoise, fastRender = fastRender),
)

/** [forAppExport] with both runtime choices read from [settings]. */
internal fun SpektraParams.forAppExport(settings: AppSettings, mode: ExportRenderMode = ExportRenderMode.DEFAULT): SpektraParams =
    forAppExport(settings.fastExportNoise, mode.fast(settings.fastRender))

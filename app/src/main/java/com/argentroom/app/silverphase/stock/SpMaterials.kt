/*
 * Silverphase Android port — materials: catalog and "当前胶片/当前相纸" module. GPLv3.
 * The adaptive contact sheet and list live in SpMaterialBrowser.kt.
 * MaterialChooser.swift (MobileMaterialFilter, MaterialChooser vertical branch,
 * PhoneMaterialModule) and StockCatalogCore.swift. Catalog data is Silverphase's own
 * StockCatalog.json (assets/silverphase/stock_catalog.json); existing WebP covers
 * use the Silverphase AI art set (CC BY-SA 4.0, license/ARTWORK.md). Unillustrated
 * films and Film Lab use separate original type and vector plates.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.editor.LocalEditorWorkspace

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.look.*
import com.argentroom.app.settings.HelpSpot
import com.argentroom.app.settings.LocalQuickHelp
import com.argentroom.app.settings.helpSpot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/** One Silverphase catalog stock (StockCatalogCore.Stock). */
internal data class SpStock(
    val id: String,
    val name: String,
    val isPaper: Boolean,
    val isPositive: Boolean,
    val isMonochrome: Boolean,
    val isExperimental: Boolean,
    val speedLabel: String?,
    val targetPrint: String?,
    val labGrade: String? = null,
) {
    val isFilm: Boolean get() = !isPaper
    /** packagingArtworkURL: Portra 800 pushes reuse the Portra 800 box. */
    val coverAsset: String
        get() = when {
            isExperimental && labGrade != null -> LAB_ART + id
            id == "kodak_portra_800_push1" || id == "kodak_portra_800_push2" ->
                "silverphase/covers/kodak_portra_800.webp"
            else -> spBoxArt(id) ?: "silverphase/covers/$id.webp"
        }
    val kindLabel: String
        get() = when {
            isMonochrome && isPositive -> spS(R.string.sp_kind_mono) + " · " + spS(R.string.sp_kind_positive)
            isMonochrome -> spS(R.string.sp_kind_mono)
            isPaper -> spS(R.string.sp_kind_paper)
            isPositive -> spS(R.string.sp_kind_positive)
            else -> spS(R.string.sp_kind_negative)
        }
    val subtitle: String get() = listOfNotNull(kindLabel, speedLabel).joinToString(" · ")
}

internal object SpCatalog {
    @Volatile private var cache: List<SpStock>? = null

    fun all(ctx: Context): List<SpStock> = cache ?: synchronized(this) {
        cache ?: load(ctx).also { cache = it }
    }

    private fun load(ctx: Context): List<SpStock> = runCatching {
        val root = JSONObject(ctx.assets.open("silverphase/stock_catalog.json").use { it.readBytes().decodeToString() })
        val arr = root.getJSONArray("stocks")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val speed = if (o.isNull("nominalSpeed")) null else o.optDouble("nominalSpeed").let { s ->
                val unit = o.optString("speedUnit", "ISO").ifBlank { "ISO" }
                stockSpeedLabel(o.getString("id"), s, unit)
            }
            SpStock(
                id = o.getString("id"),
                name = o.getString("name"),
                isPaper = o.optString("stage") == "printing",
                isPositive = o.optString("type") == "positive",
                isMonochrome = o.optString("channelModel") == "bw",
                isExperimental = o.optBoolean("experimental", false),
                labGrade = o.optString("labGrade").takeIf { it == "B" || it == "C" || it == "D" },
                speedLabel = speed,
                targetPrint = o.optString("targetPrint").takeIf { !o.isNull("targetPrint") && it.isNotBlank() },
            )
        }
    }.getOrDefault(emptyList())

    fun stock(ctx: Context, id: String): SpStock? = all(ctx).firstOrNull { it.id == id }
    fun films(ctx: Context): List<SpStock> = all(ctx).filter { it.isFilm && (!it.isExperimental || it.labGrade != null) }
    fun papers(ctx: Context): List<SpStock> = all(ctx).filter { it.isPaper }
}

/** Favourites and recents persist per device, like the iOS @State seeded per session. */
internal class SpMaterialMemory(private val ctx: Context) {
    companion object {
        private const val STORE = "silverphase_materials"
        /** Read-only snapshot for the camera. Favorites can include papers, retired IDs and LC. */
        fun favoriteIds(ctx: Context): List<String> = try {
            ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString("fav", "").orEmpty()
                .split(',').filter { it.isNotBlank() }.distinct()
        } catch (_: ClassCastException) {
            emptyList()
        }
        // A second picker may have changed a stock since this picker was mounted.
        // Mutate the current canonical list, not a stale UI snapshot or the camera's rolls.
        @Synchronized fun toggleStoredFavorite(ctx: Context, id: String): List<String> {
            val current = favoriteIds(ctx)
            val after = if(id in current) current - id else current + id
            ctx.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
                .putString("fav",after.joinToString(",")).apply()
            return after
        }
        fun watchFavorites(ctx: Context, change: (List<String>) -> Unit): () -> Unit {
            val store = ctx.getSharedPreferences(STORE,Context.MODE_PRIVATE)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if(key==null || key=="fav") change(favoriteIds(ctx))
            }
            store.registerOnSharedPreferenceChangeListener(listener)
            change(favoriteIds(ctx))
            return { store.unregisterOnSharedPreferenceChangeListener(listener) }
        }
    }

    private val prefs = ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    val favorites = mutableStateListOf<String>().apply { addAll(favoriteIds(ctx)) }
    val recent = mutableStateListOf<String>().apply { addAll(prefs.getString("recent", "")!!.split(',').filter { it.isNotBlank() }) }
    var contactSheet by mutableStateOf(prefs.getBoolean("contact_sheet", true))
        private set

    fun toggleView() {
        contactSheet = !contactSheet
        prefs.edit().putBoolean("contact_sheet", contactSheet).apply()
    }

    fun toggleFavorite(id: String) {
        refreshFavorites(toggleStoredFavorite(ctx,id))
    }
    private fun refreshFavorites(ids: List<String>) {
        if(favorites.toList()!=ids) androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            favorites.clear();favorites.addAll(ids)
        }
    }
    fun observeFavorites(): () -> Unit = watchFavorites(ctx,::refreshFavorites)
    fun touch(id: String) {
        if (recent.firstOrNull() == id) return
        recent.remove(id)
        recent.add(0, id)
        while (recent.size > 20) recent.removeAt(recent.lastIndex)
        prefs.edit().putString("recent", recent.joinToString(",")).apply()
    }
}

internal enum class SpMaterialFilter(@androidx.annotation.StringRes val titleRes: Int) {
    ALL(R.string.sp_filter_all), EXPERIMENTAL(R.string.lab_group),
    POSITIVE(R.string.sp_filter_positive), NEGATIVE(R.string.sp_filter_negative),
    MONOCHROME(R.string.sp_filter_mono), DAYLIGHT(R.string.sp_daylight), TUNGSTEN(R.string.sp_tungsten),
    FAVORITES(R.string.sp_filter_favorites), RECENT(R.string.sp_filter_recent);
    val title: String get() = spS(titleRes)

    fun includes(s: SpStock, fav: Collection<String>, recent: Collection<String>, balance: String?): Boolean = when (this) {
        ALL -> true
        POSITIVE -> s.isPositive && !s.isExperimental
        NEGATIVE -> s.isFilm && !s.isPositive && !s.isExperimental
        MONOCHROME -> s.isMonochrome
        DAYLIGHT -> s.isFilm && !s.isMonochrome && balance == "daylight"
        TUNGSTEN -> s.isFilm && !s.isMonochrome && balance == "tungsten"
        EXPERIMENTAL -> s.isExperimental
        FAVORITES -> s.id in fav
        RECENT -> s.id in recent
    }
}

/**
 * Visible covers only. Leave room for the actual photo: at most two decodes, no sweep of
 * the catalogue on open and no duplicate work for shared artwork (e.g. Portra pushes).
 * Charge the real Android allocation even if the decoder ignores our RGB_565 preference.
 */
internal object SpCovers {
    private val decoders = Dispatchers.IO.limitedParallelism(2)
    private val locks = Array(8) { Mutex() }
    private val cache = object : android.util.LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
    }

    fun cached(asset: String, reqWidthPx: Int): ImageBitmap? = cache.get(spCoverKey(asset, reqWidthPx))

    suspend fun load(ctx: Context, asset: String, reqWidthPx: Int): ImageBitmap? = withContext(decoders) {
        val key = spCoverKey(asset, reqWidthPx)
        locks[key.hashCode().and(locks.lastIndex)].withLock {
            cache.get(key)?.let { return@withLock it }
            val options = BitmapFactory.Options().apply {
                inSampleSize = spCoverSampleSize(reqWidthPx)
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            val image = try {
                ctx.assets.open(asset).use { BitmapFactory.decodeStream(it, null, options) }?.asImageBitmap()
            } catch (_: IOException) {
                null // Missing packaging art: the stock and its fallback remain usable.
            } ?: return@withLock null
            ensureActive()
            image.prepareToDraw()
            cache.put(key, image)
            image
        }
    }
}

@Composable
internal fun SpCover(asset: String?, fallback: SpGlyph, modifier: Modifier, reqWidth: androidx.compose.ui.unit.Dp = 112.dp) {
    val bitmapAsset = asset?.let(::spCoverBitmapAsset)
    val ctx = LocalContext.current.applicationContext
    val reqPx = with(androidx.compose.ui.platform.LocalDensity.current) { reqWidth.roundToPx() }
    val request = bitmapAsset?.let { spCoverKey(it, reqPx) }
    val bitmap = rememberSpLoadedValue(
        request,
        cached = { bitmapAsset?.let { SpCovers.cached(it, reqPx) } },
        load = { bitmapAsset?.let { SpCovers.load(ctx, it, reqPx) } },
        retainWhileLoading=::sameSpCoverAsset,
    )
    Box(modifier.background(SpStyle.well), contentAlignment = Alignment.Center) {
        if (bitmap == null) SpGlyphIcon(fallback, SpStyle.primary, Modifier.size(SpDesign.glyphSize))
        key(request) {
            SpArtworkReveal(bitmap, Modifier.fillMaxSize())
        }
    }
}

internal const val SCAN_ART = "silverphase/covers/workflow_film_scan.webp"
internal const val DI_ART = "silverphase/covers/workflow_digital_intermediate.webp"

/** The engine catalogue owns illuminant and print-medium tags. Do not infer them from a name. */
internal fun SpStock.balanceLabel(entry: StockEntry?): String? = when {
    isPaper || isMonochrome -> null
    entry?.balance == "tungsten" -> spS(R.string.sp_tungsten)
    entry?.balance == "daylight" -> spS(R.string.sp_daylight)
    else -> null
}

internal fun SpStock.mediumLabel(entry: StockEntry?): String =
    if (isPaper && entry?.kind == "print_film") spS(R.string.studio_print_film) else subtitle

internal fun SpStock.mediumAndSpeed(entry: StockEntry?): String {
    val medium = mediumLabel(entry)
    return evidence()?.let { "Film Lab · $it · $medium" } ?: medium
}

private data class SpMaterialCard(
    val name: String,
    val subtitle: String,
    val coverAsset: String?,
    val balance: String?,
)

/** What the phone panels need from the editor to read and change the materials. */
internal interface SpMaterialHost {
    /** Inspect the active stock, including its actual development time, without making an edit. */
    val showProfile: ((paper: Boolean) -> Unit)? get() = null
    val filmId: String
    val printId: String
    val scanFilm: Boolean
    /** Digital Intermediate in effect (requested and not overridden by scan_film). */
    val digitalIntermediate: Boolean get() = false
    /** The film can carry a DI (it is a negative). */
    val digitalIntermediateAvailable: Boolean get() = false
    fun setFilm(stock: SpStock)
    fun setPaper(stock: SpStock?)
    /** Choose the DI in place of a paper: scan_film off, DI on. */
    fun setDigitalIntermediate() {}
    fun clearDigitalIntermediate() {}
}

/** A single change action; the image, identity and balance always transition as one item. */
@Composable
internal fun SpPhoneMaterialModule(
    host: SpEditorHost, paper: Boolean, enabled: Boolean,
    onOrigin: (SpOrigin) -> Unit = {}, onChoose: () -> Unit,
) {
    val ctx = LocalContext.current
    val stock = SpCatalog.stock(ctx, if (paper) host.printId else host.filmId)
    val positive = SpCatalog.stock(ctx, host.filmId)?.isPositive == true
    val output = if (paper) stockOutput(positive, host.scanFilm, host.digitalIntermediate) else StockOutput.PRINT
    val entry = stock?.let { StockCatalog.entry(ctx, it.id) }
    val look = !paper && host.state.filmicLc
    val preset = look && LcPreset.selected(host.state)
    val name = if (preset) spS(R.string.camera_drive_lc) else when (output) {
        StockOutput.POSITIVE_SCAN -> spS(R.string.sp_positive_direct_scan)
        StockOutput.DIRECT_SCAN -> spS(R.string.sp_no_print_profile)
        StockOutput.DIGITAL_INTERMEDIATE -> spS(R.string.sp_digital_intermediate)
        StockOutput.PRINT -> stock?.name ?: spS(if (paper) R.string.sp_choose_paper else R.string.sp_choose_film)
    }
    val subtitle = when {
        look && !LcPreset.supported(host.state) -> spS(R.string.lab_filmic_inactive)
        preset -> spS(R.string.lab_lc_recipe)
        look -> spS(R.string.lab_filmic)
        output == StockOutput.DIGITAL_INTERMEDIATE -> "Cineon Log"
        output != StockOutput.PRINT -> spS(R.string.sp_scan_film_directly_sub)
        stock == null -> spS(if (paper) R.string.sp_print_material else R.string.sp_film_material)
        else -> stock.mediumAndSpeed(entry)
    }
    val asset = if (preset) LC_ART else when (output) {
        StockOutput.PRINT -> stock?.coverAsset
        StockOutput.DIGITAL_INTERMEDIATE -> DI_ART
        else -> SCAN_ART
    }
    val canChange = !(paper && positive)
    val reduce = LocalSpReduceMotion.current
    val card = SpMaterialCard(name, subtitle, asset, stock?.balanceLabel(entry))
    val description = buildString {
        append(spS(if (paper) R.string.sp_paper_desc else R.string.sp_film_desc, name))
        append(", ").append(card.subtitle)
        card.balance?.let { append(", ").append(it) }
        if (canChange) append(spS(R.string.sp_change_suffix))
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(top = 6.dp)
            .then(if (paper) Modifier else Modifier.helpSpot(LocalQuickHelp.current, HelpSpot.FILMS))
            .spOriginOf(onOrigin, radiusPx = with(LocalDensity.current) { 12.dp.toPx() })
            .spPressable(enabled = enabled && canChange, onClick = onChoose)
            .clip(RoundedCornerShape(12.dp)).background(SpStyle.well)
            // Leave room for the complete headroom rail in the default
            // 390dp desk. Keep artwork, type and touch dimensions intact.
            .padding(horizontal = 12.dp, vertical = if (LocalEditorWorkspace.current?.simple == true) 6.dp else 10.dp)
            .semantics { contentDescription = description },
    ) {
        // At 320dp/150% type the old side-by-side title was just two letters wide.
        // Keep the requested 96x54 artwork, but move the name above it at that breakpoint.
        val stack = maxWidth < 120.dp * LocalDensity.current.fontScale + 136.dp
        androidx.compose.animation.AnimatedContent(
            card, Modifier.fillMaxWidth().clearAndSetSemantics {},
            transitionSpec = spCardSwapTransition(reduce), label = "materialCard",
        ) { shown ->
            val cover: @Composable () -> Unit = {
                SpCover(
                    shown.coverAsset, if (paper) SpGlyph.PHOTO else SpGlyph.FILM,
                    Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(6.dp)),
                    reqWidth = 96.dp,
                )
            }
            val identity: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        shown.name, style = SpDesign.sectionTitle, modifier = Modifier.weight(1f),
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    if (canChange) SpGlyphIcon(SpGlyph.CHEVRON_RIGHT, SpStyle.accent, Modifier.size(16.dp))
                }
            }
            val details: @Composable () -> Unit = {
                Text(shown.subtitle, style = SpDesign.label, color = SpStyle.secondary)
                shown.balance?.let { Text(it, style = SpDesign.label, color = SpStyle.accent) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (stack) identity()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    cover()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (!stack) identity()
                        details()
                    }
                }
            }
        }
    }
    if (output == StockOutput.PRINT) stock?.modelNote()?.let { SpHelp(it) }
}

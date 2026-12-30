/* Argentroom — a local camera roll finder, only built when explicitly opened. GPL-3.0-or-later. */
package com.argentroom.app.camera

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpStock
import com.argentroom.app.silverphase.SpStockSearch
import kotlinx.coroutines.withContext

internal data class IndexedCameraRoll(val stock: SpStock, val search: SpStockSearch)

/** Same local metadata and normalized query vocabulary as the editor; no engine or camera reads. */
internal fun indexCameraRolls(ctx: Context, stocks: List<SpStock>): List<IndexedCameraRoll> {
    val catalog = StockCatalog.stocks(ctx)
    return stocks.map { stock ->
        val entry = catalog[stock.id]
        IndexedCameraRoll(stock, SpStockSearch(stock.id, stock.name, stock.speedLabel,
            stock.isPaper, stock.isPositive, stock.isMonochrome, entry?.balance,
            printFilm = entry?.kind == "print_film", motion = entry?.groupId == "motion_picture_negative"))
    }
}

internal fun matchesCameraLook(tokens: List<String>): Boolean {
    // Preset is not an emulsion, only explicit look-related terms match.
    val aliases = listOf("lc", "lcstandard", "leica", "leicalook", "徕卡", "莱卡", "仿色", "预设", "preset")
    return tokens.all { it.isNotEmpty() && aliases.any { alias -> it in alias } }
}

/** Inline, dedicated search state of the existing camera drawer. The regular
 * bank is not mounted behind it, so neither camera preview nor old cover
 * animations compete with IME/input. No live render on typing. */
@Composable
internal fun CameraRollSearchPanel(stocks: List<SpStock>, selectedId: String, offerLook: Boolean,
    favorites:List<String> = emptyList(), onlyStars:Boolean=false,
    onFilter:(()->Unit)?=null, onStar:((String)->Unit)?=null,
    onDismiss: () -> Unit, onPick: (SpStock) -> Unit, onLook: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current.applicationContext
    val index by produceState<List<IndexedCameraRoll>?>(null, context, stocks) {
        value = withContext(ProcessDispatchers.io) { indexCameraRolls(context, stocks) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val words = remember(query) { SpStockSearch.tokens(query) }
    val matches = remember(index, words, onlyStars, favorites) {
        if(words.isEmpty()) emptyList() else index.orEmpty().filter { (!onlyStars || it.stock.id in favorites) && it.search.matches(words) }.map { it.stock }
    }
    val showLook = words.isNotEmpty() && offerLook && onLook != null && (!onlyStars || com.argentroom.app.look.LcPreset.CARD in favorites) && matchesCameraLook(words)
    val resultCount=matches.size+if(showLook)1 else 0
    val focusManager=LocalFocusManager.current
    // First Back from the IME is handled by Android; once the keyboard is gone,
    // close just this inline finder instead of dismissing the camera.
    androidx.activity.compose.BackHandler { focusManager.clearFocus();onDismiss() }
    Column(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(query,{query=it.take(120)},singleLine=true,
                label={Text(stringResource(R.string.camera_roll_search_hint))},
                modifier=Modifier.weight(1f).testTag("camera.roll.query"),
                trailingIcon={
                    if(query.isNotEmpty()) SpChromeButton(stringResource(R.string.sp_clear_search),SpGlyph.CLOSE) {query=""}
                })
            if(onFilter!=null) FavoriteRollFilter(onlyStars,true,onFilter)
            SpChromeButton(stringResource(R.string.editor_cancel),SpGlyph.CLOSE) {focusManager.clearFocus();onDismiss()}
        }
        if(query.isBlank()) Text(stringResource(R.string.camera_roll_search_empty),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
        else if(index==null) Text(stringResource(R.string.camera_roll_search_loading),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
        else {
            Text(stringResource(R.string.studio_shown_count,resultCount),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
            if(resultCount==0) Text(stringResource(R.string.sp_no_materials_match),style=MaterialTheme.typography.bodySmall)
            else androidx.compose.runtime.key(words) {
                FilmBank(matches,selectedId,true,if(showLook)0 else -1,
                    onLook={focusManager.clearFocus();onLook?.invoke();onDismiss()},
                    onPick={stock->focusManager.clearFocus();onPick(stock);onDismiss()},favorites=favorites,onStar=onStar,bankKey=words)
            }
        }
    }
}

// Argentroom · editor profiling on an isolated, clean English phone. GPLv3.
package com.argentroom.baselineprofile

import android.graphics.Point
import android.view.ViewConfiguration
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

const val TARGET_PACKAGE = "com.argentroom.app"
private const val WAIT = 10_000L
private const val PREVIEW_WAIT = 30_000L
private const val PREVIEW = "Film preview."
private const val CONTROL = "ar_film_grain_strength"

private fun dp(value: Int) = (InstrumentationRegistry.getInstrumentation().context
    .resources.displayMetrics.density * value).toInt()

private fun MacrobenchmarkScope.requireObject(selector: BySelector, timeout: Long = WAIT): UiObject2 =
    checkNotNull(device.wait(Until.findObject(selector), timeout)) { "Missing $selector" }

/**
 * Measure the same image, not launcher restoration of an arbitrary library
 * or a stale preview. Reject a different fixture or a non-English device.
 */
fun MacrobenchmarkScope.awaitFirstPreview() {
    requireObject(By.descStartsWith(PREVIEW), PREVIEW_WAIT)
    requireObject(By.textContains(FRAME_STEM))
}

fun MacrobenchmarkScope.startEditor() {
    pressHome()
    startActivityAndWait(editorFixture())
    // No permissions, style or role handed to the benchmark app.
    device.wait(Until.findObject(By.text("Skip")), 1_000L)?.click()
    device.wait(Until.findObject(By.text("Got it")), 1_000L)?.click()
    device.waitForIdle()
    awaitFirstPreview()
}

private fun MacrobenchmarkScope.selectStage(title: String) {
    val stage = requireObject(By.desc(title).enabled(true))
    if (!stage.isSelected) stage.click() // tapping the current stage folds it
    requireObject(By.desc(title).selected(true))
    device.waitForIdle()
}

/** Extra gesture coverage for profile generation only. Deliberate long
 * presses must not be included in the frame timing measurement. */
private fun MacrobenchmarkScope.pullUp(cancel: Boolean) {
    val start = requireObject(By.desc("Camera").selected(true)).visibleCenter
    val dy = dp(34)
    check(dy > 0 && start.y > dy && device.currentPackageName == TARGET_PACKAGE)
    // UiDevice injects one step per vsync. Even a 240Hz panel gets a
    // stationary hold past the user's long-press timeout before moving.
    val holdSteps = ViewConfiguration.getLongPressTimeout() / 4 + 32
    val points = ArrayList<Point>()
    repeat(holdSteps / 8 + 2) { points.add(start) }
    points.add(Point(start.x, start.y - dy))
    if (cancel) points.add(start)
    check(device.swipe(points.toTypedArray(), 8))
    device.waitForIdle()
    requireObject(By.desc(if (cancel) "Camera" else "Film").selected(true))
}

/** Starting on Camera forces a fresh Film panel, even when the previous
 * launch persisted some other tool. Never accept a generic slider. */
private fun MacrobenchmarkScope.grainRuler(): UiObject2 {
    val ruler = requireObject(By.res(CONTROL).desc("Grain Strength · ×").enabled(true))
    check(device.findObjects(By.res(CONTROL)).size == 1) { "Ambiguous grain ruler" }
    check(ruler.visibleBounds.height() >= dp(28)) { "Clipped grain ruler" }
    return ruler
}

private fun MacrobenchmarkScope.grainValue(): Double =
    checkNotNull(requireObject(By.res(CONTROL + "_value")).text?.toDoubleOrNull()) {
        "No numeric Grain Strength value"
    }

private fun MacrobenchmarkScope.openGrain(exercisePull: Boolean) {
    device.findObject(By.desc("Switch to Pro"))?.click()
    requireObject(By.desc("Switch to Simple"))
    selectStage("Camera")
    if (exercisePull) {
        pullUp(cancel = true)
        pullUp(cancel = false)
    } else selectStage("Film")

    fun panel() = requireObject(By.res("ar_film_panel"))
    // Only the Film panel may scroll. Never swipe the photo or another tool.
    fun reveal(target: BySelector) {
        for (attempt in 1..8) {
            if (panel().hasObject(target)) return
            if (!panel().scroll(Direction.DOWN, .45f)) break
            device.waitForIdle()
        }
        check(panel().hasObject(target)) { "Film panel does not contain $target" }
    }
    val sections = By.res("ar_film_sections")
    reveal(sections)
    val grain = checkNotNull(requireObject(sections).findObject(By.text("Grain")))
    grain.click()
    device.waitForIdle()
    val enable = By.desc("Grain").checkable(true)
    reveal(enable)
    val toggle = requireObject(enable)
    if (!toggle.isChecked) toggle.click()
    requireObject(By.desc("Grain").checked(true))
    reveal(By.res(CONTROL))
    // The value and the ruler must be visible together; bring the ruler
    // off the clipping edge on short screens, without moving to the next tool.
    if (requireObject(By.res(CONTROL)).visibleBounds.height() < dp(28)) {
        panel().scroll(Direction.DOWN, .22f)
        device.waitForIdle()
    }
    grainRuler()
    check(grainValue() == 1.0) { "Start on a clean fixture with the default grain recipe" }
}

private fun MacrobenchmarkScope.drag(direction: Direction): Double {
    val ruler = grainRuler()
    val rect = ruler.visibleBounds
    val x = rect.width() / 10
    val y = rect.height() / 6
    ruler.setGestureMargins(x, y, x, y)
    ruler.swipe(direction, .35f)
    device.waitForIdle()
    return grainValue()
}

fun MacrobenchmarkScope.editJourney(exercisePull: Boolean = false) {
    openGrain(exercisePull)
    val afterRight = drag(Direction.RIGHT)
    check(afterRight < 1.0) { "Right drag did not reduce Grain Strength" }
    check(drag(Direction.LEFT) > afterRight) { "Left drag did not increase Grain Strength" }

    // Reset via the production double-tap gesture between iterations.
    val point = grainRuler().visibleCenter
    check(device.click(point.x, point.y) && device.click(point.x, point.y))
    device.waitForIdle()
    check(grainValue() == 1.0) { "Did not restore the reference strength" }

    requireObject(By.res("ar_editor_export").desc("Export").enabled(true)).click()
    val sheet = By.res("ar_export_sheet")
    requireObject(sheet)
    check(device.pressBack())
    check(device.wait(Until.gone(sheet), WAIT)) { "Export sheet did not close" }
    awaitFirstPreview()
}

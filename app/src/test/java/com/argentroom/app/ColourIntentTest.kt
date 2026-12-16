/* Argentroom · only the selected scanner pair changes. GPLv3. */
package com.argentroom.app

import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.ColourIntent
import com.argentroom.engine.InputGamutCompress
import com.argentroom.engine.OutputGamutCompress
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ColourIntentTest {
    @Test fun amberCoefficientsStayInSyncWithTheHostAblation() {
        assertArrayEquals(floatArrayOf(
            1.1833295f, .12052661f, -.10069674f,
            .027998324f, .8964471f, -.0065570525f,
            -.008738045f, .022887487f, .41851696f,
        ), com.argentroom.app.look.CreativeWhiteBalance.adaptD50ToCct(2856.0), 1e-6f)
    }

    @Test fun pairSurvivesSerializationAndNeverModifiesTheNegative() {
        val s = ParamsState().apply {
            filmProfile = "cinestill_800t"
            halationHeadroomEv = 2.25f
            balanceToFilmStock = true
            printExposure = 1.5f
        }
        val original = s.snapshot()
        assertEquals(ColourIntent.CLASSIC, ColourIntent.read(s))
        for (intent in ColourIntent.entries) {
            intent.applyTo(s)
            val io = s.toParams().io
            assertEquals(intent, ColourIntent.read(s))
            assertEquals(intent.input, io.inputGamutCompress)
            assertEquals(intent.output, io.outputGamutCompress)
            assertEquals(original.copy(output = original.output.copy(
                inputGamutCompress = intent.input, outputGamutCompress = intent.output,
            )), s.snapshot())
            val restored = ParamsState()
            Presets.decode(JSONObject(Presets.toJsonString(s)), restored)
            assertEquals(intent, ColourIntent.read(restored))
            assertEquals(2.25f, restored.halationHeadroomEv, 0f)
        }
        ColourIntent.CLASSIC.applyTo(s)
        assertEquals(original, s.snapshot())
    }

    @Test fun legacyProjectsStayClassicWhenNewEditsOptIn() {
        val live = ParamsState()
        val old = Presets.encode(live)
        val output = old.getJSONObject("output")
        output.remove("inputGamutCompress")
        output.remove("outputGamutCompress")
        ColourIntent.BALANCED.applyTo(live)
        Presets.decode(old, live)
        assertEquals(ColourIntent.CLASSIC, ColourIntent.read(live))

        output.put("outputGamutCompress", OutputGamutCompress.CAM16UCS.name)
        ColourIntent.BALANCED.applyTo(live)
        Presets.decode(old, live)
        assertEquals(InputGamutCompress.OFF, live.inputGamutCompress)
        assertEquals(OutputGamutCompress.CAM16UCS, live.outputGamutCompress)

        ColourIntent.STUDIO.applyTo(live)
        Presets.decode(JSONObject().put("output", JSONObject().put("scanFilm", true)), live)
        assertEquals(ColourIntent.STUDIO, ColourIntent.read(live))
        assertTrue(live.scanFilm)
    }

    @Test fun customPairsAndReservedNativeWireValue() {
        val s = ParamsState()
        for (i in InputGamutCompress.entries) {
            assertEquals(if (i.ordinal < 2) i.ordinal else i.ordinal + 1, i.wireId)
            for (o in OutputGamutCompress.entries) {
                s.setColourPair(i, o)
                val pair = ColourIntent.read(s)
                if (pair == null) {
                    val next = ParamsState()
                    Presets.decode(JSONObject(Presets.toJsonString(s)), next)
                    assertEquals(i, next.inputGamutCompress)
                    assertEquals(o, next.outputGamutCompress)
                    assertNull(ColourIntent.read(next))
                } else {
                    assertEquals(pair.input, i)
                    assertEquals(pair.output, o)
                }
            }
        }
    }
}

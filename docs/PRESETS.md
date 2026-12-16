# Argentroom built-in looks

There are **125** one-tap presets. [Film Lab](FILM_LAB.md#the-twelve-materials)
adds eight starting points under their own group; the development clocks open
at their centre settings. Of the original 117, the first six keep their
original recipes. The remaining 111 start with a neutral curve, the rated grain
scale from SpektraLab, and the profile’s native paper or direct slide scan.
Silver negatives use Multigrade at grade 2 unless otherwise noted. The mapping
from grain rating to RGB particle size is an Android interpretation.

See [the recipes](../engine/spektra-core/src/main/assets/spektra/presets.json)
and [the importer](../tools/upstream/import_spektralab.py). The two Ektachrome
variants 100D 7294 and 100 #2 have no calibrated colour print pack upstream.
Use their direct positive scan.

## Original six featured looks

No film manufacturer publishes sales by stock, so there is no single popularity figure. The
choice rests on four independent signals of different kinds, each with its own bias:

| Look | KEH sales rank, 35mm | Film Dating picks (2017) | Fuji X Weekly recipe views (2024) | Other |
| --- | --- | --- | --- | --- |
| Portra 400 | top 3 in 120 | #2 | #2, #3, #6, #7 | |
| Gold 200 | #6 | not ranked | named among the leaders | most-named film in a 2024 r/AnalogCommunity thread (hand count, approximate) |
| Ektar 100 | #2 | #3 | not in top 10 | |
| Tri-X 400 | #1 | #1 | #10 | the only black-and-white look of the original six |
| Kodachrome 64 | discontinued | slide films excluded | #1 | demand exists only as emulation |
| CineStill 800T | not ranked | not ranked | not ranked | #3 by rolls logged, Analog.Cafe 2025 Film Log report |

Sources:

- KEH Camera, "What Film Stocks Sell The Most? The KEH Tilt-Shift Report":
  <https://www.keh.com/blog/what-film-stocks-sell-the-most-the-keh-tilt-shift-report>. Three years
  of KEH's own sales; ranks only, no unit counts; the page is undated (it references 2021 events).
- PetaPixel, "The Top 10 Camera Films Preferred by Photographers" (2017):
  <https://petapixel.com/2017/07/22/top-10-camera-films-preferred-photographers>. Results of a
  "Film Dating" quiz used by about 38,000 people. Measures preference, not sales; slide films
  were excluded.
- Fuji X Weekly, "Top 25 Most Popular Film Simulation Recipes of 2024":
  <https://fujixweekly.com/2025/01/02/top-25-most-popular-film-simulation-recipes-of-2024/>, ranked
  by page views; and "Why Do Fujifilm Photographers Love Kodak Film Simulation Recipes So Much?"
  (October 2026): <https://fujixweekly.com/2026/10/08/why-do-fujifilm-photographers-love-kodak-film-simulation-recipes-so-much/>,
  which says Kodachrome, Portra, Gold and Tri-X recipes consistently dominate.
- Analog.Cafe, "Top 10 Film Stocks According to 293 Photographers" (December 2025):
  <https://www.analog.cafe/r/top-10-film-stocks-according-to-293-photographers-wlzp>. Rolls logged
  in the Film Log app. Ranks 1, 2 and 4 to 6 are behind a paywall, so only CineStill 800T at #3 is
  cited here.
- r/AnalogCommunity, "What is y'all's most used film?" (June 2024):
  <https://www.reddit.com/r/AnalogCommunity/comments/1d960ge/what_is_yalls_most_used_film/>.
  Counted by hand; treat as anecdotal.

Close runners-up were Ilford HP5 Plus (KEH #4), Portra 800 (KEH #3), Fujifilm Pro 400H (KEH #10,
Film Dating #5, discontinued) and UltraMax 400. They were left out so the six cover six different
jobs (portrait, everyday, landscape, night, slide, black and white) instead of several similar
400-speed colour negatives.

## How looks work

A built-in look is a sparse overlay: it changes only the fields authored in `presets.json`, and
`BuiltInPresets.apply` leaves every omitted field at its current editor value. The editor rewinds
to the look a browsing run started from before applying the next one, so tapping through the strip
never stacks looks. Every look authors `enlarger.yFilterShift` and `enlarger.mFilterShift`, so one
look's print colour cannot leak into the next.

Applying a look copies its settings into the photo's edit. Recipes, versions and user presets store
the full settings, never a look's id, so a photo edited with a look that was later removed keeps
rendering exactly as before.

Key knobs used here:

- **`camera.exposureCompensationEv`**: overall exposure. Negatives flatter slight overexposure.
- **`filmRender.densityCurveGamma`**: film contrast. Above 1 is snappier, below 1 softer.
- **`filmRender.grain.*`**: `blur` sets softness (higher is smoother); `agxParticleScale` (R, G, B)
  enlarges the grain when it should be visible.
- **`filmRender.halation.*`**: the glow bright lights scatter into the emulsion.
  `halationAmount` is a multiplier on the stock's own measured strength. A look cannot set
  `halationStrength` or `halationFirstSigmaUm`; the engine bakes both from each profile's
  anti-halation tags. `boostEv` reconstructs clipped highlights so the glow blooms harder.
- **`filmRender.dirCouplers.amount`**: interlayer coupler strength, for edge contrast and colour
  separation.
- **`io.scanFilm`**: scan the developed film directly and skip the print stage. Used for the slide
  film.
- **`enlarger.yFilterShift` / `mFilterShift`**: the enlarger's colour filtration, in CC units, on
  top of the neutral pack for that film and paper. A negative yellow shift warms the print.
- **`enlarger.paperGrade`**: the Multigrade contrast grade, read only on silver paper.
- **`scanner.unsharpMask`**: capture sharpening (sigma, amount).

---

## Portrait

### Portra 400  (`portra_400`)
**Kodak Portra 400 → Kodak Portra Endura.** The film most often meant by "the film look": warm,
forgiving skin and a low-contrast curve that holds highlights and shadows. These are the same
settings the former "Portra 400 — Wedding Warm" look used, which the export baseline corpus is
pinned to.
Tuning: `exposureCompensationEv 0.3` with centre-weighted auto-exposure, `densityCurveGamma 0.96`,
`grain.blur 0.7`, `halation 1.0`, DIR couplers on at `dirCouplers.amount 1.0`,
`scanner.unsharpMask [0.5, 0.7]`.

## Everyday

### Gold 200  (`gold_200`)
**Kodak Gold 200 → Kodak Ektacolor Edge.** Kodak's consumer film: sunny yellows, warm golds and a
friendly grain, on a consumer RA-4 paper.
Tuning: `exposureCompensationEv 0.3`, `densityCurveGamma 1.0`, `grain.blur 0.68` with
`agxParticleScale [0.96, 1.2, 2.3]` for a more visible consumer grain, `halation 1.0`,
`dirCouplers.amount 1.05`, a small yellow filtration shift (`yFilterShift` 2).

## Landscape

### Ektar 100  (`ektar_100`)
**Kodak Ektar 100 → Kodak Supra Endura.** The finest-grain colour negative, known for saturated
skies and foliage. Printed on Supra Endura rather than the contrastier Ultra Endura: in side-by-side
renders the Ultra pairing pushed reds and skin toward magenta.
Tuning: `exposureCompensationEv 0.0`, `densityCurveGamma 1.05`, `grain.blur 0.5` with fine
`agxParticleScale [0.6, 0.8, 1.6]`, `halation 0.7`, `dirCouplers.amount 1.1`,
`scanner.unsharpMask [0.7, 0.7]`.

## Night

### CineStill 800T  (`cinestill_800t`)
**CineStill 800T → Kodak 2383.** Kodak Vision3 500T with its rem-jet backing removed. Without the
backing, light reflects off the film base, so bright lights bloom into the red halos the stock is
known for; the profile's anti-halation tag already models that, and `boostEv 0.6` lets clipped
practicals and street lights drive it harder. It is tungsten-balanced, but the engine already
exposes it under its own reference illuminant and prints it through the per-stock neutral filters
(filters/neutral_print_filters.json), which is the lab correction; the look therefore keeps
`yFilterShift` 0 and `mFilterShift` 0. C06: the earlier −20 / −10 corrected a second time and
turned a grey card orange-brown (host render vs. upstream spektrafilm 3bb2c2d, see HANDOFF_C06.md).
Tuning: `exposureCompensationEv 0.3` (it is commonly rated slower than box speed),
`densityCurveGamma 1.0`, `grain.blur 0.68`, `halation 1.0`, `dirCouplers.amount 1.0`.

## Slide

### Kodachrome 64  (`kodachrome_64`)
**Kodak Kodachrome 64, scanned as a slide.** The K-14 reversal film: rich reds, deep blues and
punchy contrast. Kodak discontinued it in 2009 and processing ended in 2010, so emulation
is the only way to get the look. Reversal film is already a positive, so `io.scanFilm` skips the print.
Tuning: `exposureCompensationEv 0.0`, `densityCurveGamma 1.04`, `grain.blur 0.55`, `halation 0.6`,
`dirCouplers.amount 1.05`, `scanner.unsharpMask [0.8, 0.7]`.

## Black & white

### Tri-X 400  (`tri_x_400`)
**Kodak Tri-X 400 → Ilford Multigrade IV RC, grade 3.** The classic high-speed black-and-white
negative: gritty grain, deep blacks and bright midtones. It prints on Multigrade because a silver
film on colour paper renders orange (see `SilverPrint.kt`). Grade 3 is one step harder than the
neutral grade 2, for the punchy darkroom print Tri-X is associated with.
Tuning: `exposureCompensationEv 0.0`, `densityCurveGamma 1.0`, `grain.blur 0.6` with
`agxParticleScale [1.3, 1.3, 1.3]` (silver grain is the same in every channel), `halation 0.8`,
DIR couplers off, `scanner.unsharpMask [0.7, 0.8]`.

## Additional film presets

### Kodak Portra 160  (`stock_kodak_portra_160`)

Fine-grained, low-contrast portrait negative with soft, natural skin tones and gentle color.

### Kodak Portra 800  (`stock_kodak_portra_800`)

One of the last fast color negatives, holding Portra's natural palette into low light.

### Kodak Portra 800 (Push +1)  (`stock_kodak_portra_800_push1`)

Portra 800 rated at EI 1600 and pushed one stop for added speed, contrast, and grain.

### Kodak Portra 800 (Push +2)  (`stock_kodak_portra_800_push2`)

Portra 800 rated at EI 3200 and pushed two stops for available-light work, with bold grain and contrast.

### Kodak UltraMax 400  (`stock_kodak_ultramax_400`)

A punchy, versatile consumer 400 with vibrant color and a pleasing, gritty grain.

### Fujifilm Pro 400H  (`stock_fujifilm_pro_400h`)

A discontinued professional film famed for airy pastels, cool greens, and soft skin via its fourth color layer.

### Fujifilm C200  (`stock_fujifilm_c200`)

An economical everyday negative with crisp, slightly cool color and accurate skin tones.

### Fujifilm Superia X-TRA 400  (`stock_fujifilm_xtra_400`)

A versatile consumer 400 with a fourth color layer for cleaner tones under mixed light.

### Ilford HP5 Plus 400  (`stock_ilford_hp5_plus_400`)

A forgiving 400-speed black-and-white film with wide exposure latitude, modeled from Ilford's datasheet.

### Kodak T-Max 100  (`stock_kodak_tmax_100`)

A fine-grain tabular black-and-white film with crisp detail and smooth midtones, modeled from Kodak's datasheet in D-76.

### Fujifilm Neopan Acros 100 II  (`stock_fujifilm_neopan_acros_100_ii`)

Fuji's very fine-grained black-and-white film with clean, bright highlights, modeled from Fujifilm's datasheet.

### Kodak Ektachrome E100  (`stock_kodak_ektachrome_100`)

A revived E-6 slide with clean neutrals, fine grain, and a wide tonal range for a reversal film.

### Fujifilm Provia 100F  (`stock_fujifilm_provia_100f`)

The reference E-6 transparency: natural, accurate color with modest contrast and fine grain.

### Fujifilm Velvia 100  (`stock_fujifilm_velvia_100`)

High-contrast, ultra-saturated slide film beloved by landscape shooters for its punchy color.

### Kodak Vision3 50D (5203/7203)  (`stock_kodak_vision3_50d`)

The sharpest, finest-grained Vision3 stock, daylight-balanced for crisp bright-light cinematography.

### Kodak Vision3 250D (5207/7207)  (`stock_kodak_vision3_250d`)

A medium-speed daylight cine negative balancing fine grain with broad exposure latitude.

### Kodak Vision3 200T (5213/7213)  (`stock_kodak_vision3_200t`)

A tungsten-balanced cine negative offering low grain and rich color under artificial light.

### Kodak Vision3 500T (5219/7219)  (`stock_kodak_vision3_500t`)

The fast, tungsten-balanced workhorse of digital-era film, strong in low light with wide dynamic range.

### Kodak Verita 200D (5206/7206)  (`stock_kodak_verita_200d`)

A new daylight cine negative with bold saturation, warm skin, and a shorter, classically cinematic range.

### Fujifilm 200  (`stock_fujifilm_200`)

ISO 200 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm 400  (`stock_fujifilm_400`)

ISO 400 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm 64T Type II  (`stock_fujifilm_64t_type_ii`)

ISO 64 · tungsten slide. Direct positive scan.

### Fujifilm Astia 100F  (`stock_fujifilm_astia_100f`)

ISO 100 · daylight slide. Direct positive scan.

### Fujifilm Eterna 250  (`stock_fujifilm_eterna_250`)

ISO 250 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Eterna 250D  (`stock_fujifilm_eterna_250d`)

ISO 250 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Eterna 400  (`stock_fujifilm_eterna_400`)

ISO 400 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Eterna 500  (`stock_fujifilm_eterna_500`)

ISO 500 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Eterna Vivid 160  (`stock_fujifilm_eterna_vivid_160`)

ISO 160 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm F-64D  (`stock_fujifilm_f_64d`)

ISO 64 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Neopan 1600  (`stock_fujifilm_neopan_1600`)

ISO 1600 · daylight silver negative. Multigrade, grade 2.

### Fujifilm Neopan 400  (`stock_fujifilm_neopan_400`)

ISO 400 · daylight silver negative. Multigrade, grade 2.

### Fujifilm Nexia 400  (`stock_fujifilm_nexia_400`)

ISO 400 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Nexia 800  (`stock_fujifilm_nexia_800`)

ISO 800 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Nexia A200  (`stock_fujifilm_nexia_a200`)

ISO 200 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm NPL 160  (`stock_fujifilm_npl_160`)

ISO 160 · tungsten colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Pro 160C  (`stock_fujifilm_pro_160c`)

ISO 160 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Pro 160S  (`stock_fujifilm_pro_160s`)

ISO 160 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Pro 800Z  (`stock_fujifilm_pro_800z`)

ISO 800 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Provia 400F  (`stock_fujifilm_provia_400f`)

ISO 400 · daylight slide. Direct positive scan.

### Fujifilm Reala 500D  (`stock_fujifilm_reala_500d`)

ISO 500 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Fujifilm Sensia 100  (`stock_fujifilm_sensia_100`)

ISO 100 · daylight slide. Direct positive scan.

### Fujifilm Sensia 200  (`stock_fujifilm_sensia_200`)

ISO 200 · daylight slide. Direct positive scan.

### Fujifilm Sensia 400  (`stock_fujifilm_sensia_400`)

ISO 400 · daylight slide. Direct positive scan.

### Fujifilm Superia 100  (`stock_fujifilm_superia_100`)

ISO 100 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Superia 1600  (`stock_fujifilm_superia_1600`)

ISO 1600 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Superia 200  (`stock_fujifilm_superia_200`)

ISO 200 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Superia Reala  (`stock_fujifilm_superia_reala`)

ISO 100 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Superia X-TRA 800  (`stock_fujifilm_superia_xtra_800`)

ISO 800 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm True Definition 400  (`stock_fujifilm_true_definition_400`)

ISO 400 · daylight colour negative. Printed on Fujifilm Crystal Archive Type II.

### Fujifilm Velvia 100F  (`stock_fujifilm_velvia_100f`)

ISO 100 · daylight slide. Direct positive scan.

### Fujifilm Velvia 50  (`stock_fujifilm_velvia_50`)

ISO 50 · daylight slide. Direct positive scan.

### Ilford Delta 100  (`stock_ilford_delta_100`)

ISO 100 · daylight silver negative. Multigrade, grade 2.

### Ilford Delta 3200  (`stock_ilford_delta_3200`)

ISO 3200 · daylight silver negative. Multigrade, grade 2.

### Ilford Delta 400  (`stock_ilford_delta_400`)

ISO 400 · daylight silver negative. Multigrade, grade 2.

### Ilford FP4 Plus 125  (`stock_ilford_fp4_plus_125`)

ISO 125 · daylight silver negative. Multigrade, grade 2.

### Ilford Ortho Plus 80  (`stock_ilford_ortho_plus_80`)

ISO 80 · daylight silver negative. Multigrade, grade 2.

### Ilford Pan F Plus 50  (`stock_ilford_pan_f_plus_50`)

ISO 50 · daylight silver negative. Multigrade, grade 2.

### Ilford SFX 200  (`stock_ilford_sfx_200`)

ISO 200 · daylight silver negative. Multigrade, grade 2.

### Ilford XP2 Super 400  (`stock_ilford_xp2_super_400`)

ISO 400 · daylight silver negative. Multigrade, grade 2.

### Kodak Double-X 5222  (`stock_kodak_double_x_5222`)

EI 250 · daylight silver negative. Multigrade, grade 2.

### Kodak Ektachrome 100 Plus  (`stock_kodak_ektachrome_100_plus`)

ISO 100 · daylight slide. Direct positive scan.

### Kodak Ektachrome 100D 7294  (`stock_kodak_ektachrome_100d_7294`)

ISO 100 · daylight slide. Direct positive scan.

### Kodak Ektachrome 160T  (`stock_kodak_ektachrome_160t`)

ISO 160 · tungsten slide. Direct positive scan.

### Kodak Ektachrome 320T  (`stock_kodak_ektachrome_320t`)

ISO 320 · tungsten slide. Direct positive scan.

### Kodak Ektachrome 400X  (`stock_kodak_ektachrome_400x`)

ISO 400 · daylight slide. Direct positive scan.

### Kodak Ektachrome 64  (`stock_kodak_ektachrome_64`)

ISO 64 · daylight slide. Direct positive scan.

### Kodak Ektachrome 64T  (`stock_kodak_ektachrome_64t`)

ISO 64 · tungsten slide. Direct positive scan.

### Kodak Ektachrome 100 #2  (`stock_kodak_ektachrome_e100_2`)

ISO 100 · daylight slide. Direct positive scan.

### Kodak Ektachrome E100G  (`stock_kodak_ektachrome_e100g`)

ISO 100 · daylight slide. Direct positive scan.

### Kodak Ektachrome E100VS  (`stock_kodak_ektachrome_e100vs`)

ISO 100 · daylight slide. Direct positive scan.

### Kodak Ektachrome E200  (`stock_kodak_ektachrome_e200`)

ISO 200 · daylight slide. Direct positive scan.

### Kodak Ektachrome P1600  (`stock_kodak_ektachrome_p1600`)

ISO 1600 · daylight slide. Direct positive scan.

### Kodak Ektapress PJ100  (`stock_kodak_ektapress_pj100`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Ektapress PJ800  (`stock_kodak_ektapress_pj800`)

ISO 800 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Elite Chrome 400  (`stock_kodak_elite_chrome_400`)

ISO 400 · daylight slide. Direct positive scan.

### Kodak High Definition 400  (`stock_kodak_high_definition_400`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Kodachrome 200  (`stock_kodak_kodachrome_200`)

ISO 200 · daylight slide. Direct positive scan.

### Kodak Kodachrome 25  (`stock_kodak_kodachrome_25`)

ISO 25 · daylight slide. Direct positive scan.

### Kodak Plus-X 125  (`stock_kodak_plus_x_125`)

ISO 125 · daylight silver negative. Multigrade, grade 2.

### Kodak Portra 100T  (`stock_kodak_portra_100t`)

ISO 100 · tungsten colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Portra 160NC  (`stock_kodak_portra_160nc`)

ISO 160 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Portra 160VC  (`stock_kodak_portra_160vc`)

ISO 160 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Portra 400NC  (`stock_kodak_portra_400nc`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Portra 400VC  (`stock_kodak_portra_400vc`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Pro 100  (`stock_kodak_pro_100`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Pro 400 MC  (`stock_kodak_pro_400mc`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Pro Image 100  (`stock_kodak_pro_image_100`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Profoto 100  (`stock_kodak_profoto_100`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Royal Gold 100  (`stock_kodak_royal_gold_100`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Royal Gold 200  (`stock_kodak_royal_gold_200`)

ISO 200 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Royal Gold 400  (`stock_kodak_royal_gold_400`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Royal Supra 400  (`stock_kodak_royal_supra_400`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Supra 200  (`stock_kodak_supra_200`)

ISO 200 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Supra 400  (`stock_kodak_supra_400`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak T-Max 400  (`stock_kodak_tmax_400`)

ISO 400 · daylight silver negative. Multigrade, grade 2.

### Kodak T-Max P3200  (`stock_kodak_tmax_p3200`)

ISO 3200 · daylight silver negative. Multigrade, grade 2.

### Kodak Ultra Color 100UC  (`stock_kodak_ultra_color_100uc`)

ISO 100 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Ultra Color 400UC  (`stock_kodak_ultra_color_400uc`)

ISO 400 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Vericolor III  (`stock_kodak_vericolor_iii`)

ISO 160 · daylight colour negative. Printed on Kodak Professional Portra Endura.

### Kodak Vision2 100T  (`stock_kodak_vision2_100t`)

ISO 100 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision2 200T  (`stock_kodak_vision2_200t`)

ISO 200 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision2 250D  (`stock_kodak_vision2_250d`)

ISO 250 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision2 500T  (`stock_kodak_vision2_500t`)

ISO 500 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision2 50D  (`stock_kodak_vision2_50d`)

ISO 50 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision2 Expression 500T  (`stock_kodak_vision2_expression_500t`)

ISO 500 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 200T  (`stock_kodak_vision_200t`)

ISO 200 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 250D  (`stock_kodak_vision_250d`)

ISO 250 · daylight colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 320T  (`stock_kodak_vision_320t`)

ISO 320 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 500T  (`stock_kodak_vision_500t`)

ISO 500 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 500T (5263)  (`stock_kodak_vision_500t_5263`)

ISO 500 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

### Kodak Vision 800T  (`stock_kodak_vision_800t`)

ISO 800 · tungsten colour negative. Printed on Kodak Vision Color Print Film 2383.

## Film Lab · experimental

These grades describe the **evidence behind a model**, not the quality or intensity of the look. [What was measured and what was inferred](FILM_LAB.md).

### Altitude D  (`stock_lab_altitude_d`)

C · A clear-base daylight negative. Broad red response, little orange mask and a crisp midtone.

### Silver R  (`stock_lab_silver_r`)

C · Panchromatic silver transparency. Direct scan; no orange mask, paper or digital desaturation.

### Blue Hour  (`stock_lab_blue_hour`)

D · A blue-forward copy negative. Reds go dark at capture; green remains distinct from red.

### Nocturne T  (`stock_lab_nocturne_t`)

D · Partial silver retention in a tungsten negative. Additional density acts before printing.

### Double-X 5222  (`stock_lab_double_x`)

B · Silver cine negative. Five D-96 timings from four to twelve minutes change contrast and base fog.

### Tri-X 7266  (`stock_lab_tri_x_r`)

B · Silver reversal for direct projection. A single 60-second development, not the Tri-X 400 negative.

### Prism 64  (`stock_lab_prism_64`)

D · Colour slide study. Compare the same white wall with Kodachrome 64. Four violet dye-density bands are inferred, not measured.

### Quartz 25  (`stock_lab_quartz_25`)

D · Reversal study based on Kodachrome 25. Softer extreme highlights beyond the published chart. Compare clouds and specular reflections at +2 EV.

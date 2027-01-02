/*
 * Argentroom for Android — host test for per-stage render timings (#146/#152).
 * Copyright (C) 2026 Argentroom Android contributors. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Proves the diagnostic timing facility (a) populates a non-empty breakdown for
 * a real render, (b) names the stages that actually ran, and (c) is INERT — a
 * render with timing read is byte-identical to one without, so it cannot touch
 * the parity contract. Also checks the JSON consumed by the benchmarks. Build with the full
 * source set (no SPK_ENABLE_VULKAN needed).
 */
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <algorithm>
#include <string>
#include <vector>

#include "spektra.h"
#include "profiles/json_min.h"
#include "runtime/stage_timer.h"
#include "model/scene_latitude.h"

namespace {
int g_fail = 0;
void check(bool ok, const char* what) {
    std::printf("%s: %s\n", ok ? "ok" : "FAIL", what);
    if (!ok) g_fail = 1;
}
}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) { std::fprintf(stderr, "usage: %s <asset_dir>\n", argv[0]); return 2; }
    spk_engine* eng = nullptr;
    if (spk_engine_create(argv[1], &eng) != SPK_OK) {
        std::fprintf(stderr, "engine create failed\n"); return 2;
    }

    const int W = 48, H = 32;
    std::vector<float> in(static_cast<size_t>(W) * H * 3);
    for (size_t i = 0; i < in.size(); ++i) in[i] = 0.05f + 0.9f * ((i * 7) % 101) / 100.0f;
    spk_image img{in.data(), W, H, 0};

    spk_params p;
    p.film_profile = "kodak_portra_400";
    p.print_profile = "kodak_portra_endura";
    spk_default_params(&p);
    p.scan_film = 0;  // print route exercises the most stages

    // Render 1 — read timings.
    spk_image o1{};
    if (spk_simulate(eng, &img, &p, &o1) != SPK_OK) { std::printf("FAIL sim1\n"); return 1; }
    char tbuf[512];
    int n = spk_stage_timings(tbuf, sizeof(tbuf));
    std::printf("timings: [%s]\n", tbuf);
    check(n > 0, "timing breakdown is non-empty after a render");
    check(std::strstr(tbuf, "scan=") != nullptr, "scan stage timed");
    check(std::strstr(tbuf, "filming_expose=") != nullptr, "filming_expose stage timed");
    check(std::strstr(tbuf, "print_expose=") != nullptr, "print_expose stage timed (print route)");
    char json[2048];
    const int json_size = spk_stage_timings_json(json, sizeof(json));
    bool valid_json = false;
    if (json_size > 0) {
        try {
            const auto root = spk::json::parse(std::string(json, static_cast<size_t>(json_size)));
            valid_json = root->at("schema").as_string() == "spk.stage_timings.v1" &&
                         root->at("stages_ms").is_object();
        } catch (const std::exception& e) {
            std::printf("timing JSON parse error: %s\n", e.what());
        }
    }
    check(valid_json, "timing JSON parses as one complete object");
#if defined(__GLIBC__)
    // #300: per-stage live-heap line. glibc reports mallinfo2, so it must be
    // populated here; the peak can never be below the start or any stage exit.
    char hbuf[384];
    const int hn = spk::stage_heap_format(hbuf, sizeof(hbuf));
    std::printf("heap: [%s]\n", hbuf);
    check(hn > 0 && std::strstr(hbuf, "peak=") != nullptr, "heap line is non-empty after a render");
    check(std::strstr(hbuf, " scan=") != nullptr, "scan stage heap sampled");
    {
        const spk::StageTimingSnapshot& s = spk::stage_timing_snapshot();
        bool bounded = s.heap_peak_bytes >= s.heap_start_bytes;
        for (int i = 0; i < spk::STG_COUNT; ++i)
            bounded = bounded && s.heap_after_bytes[i] <= s.heap_peak_bytes;
        check(bounded, "heap peak bounds the start and every stage exit");
    }
#endif
    std::vector<float> r1(o1.data, o1.data + static_cast<size_t>(o1.width) * o1.height * 3);
    spk_image_free(&o1);

    // Render 2 — identical params, no timing read between. Output must be
    // byte-identical (the timers are pure observation).
    spk_image o2{};
    if (spk_simulate(eng, &img, &p, &o2) != SPK_OK) { std::printf("FAIL sim2\n"); return 1; }
    std::vector<float> r2(o2.data, o2.data + static_cast<size_t>(o2.width) * o2.height * 3);
    spk_image_free(&o2);
    check(r1.size() == r2.size() &&
              std::memcmp(r1.data(), r2.data(), r1.size() * sizeof(float)) == 0,
          "timing instrumentation is output-inert (byte-identical renders)");

    p.disable_buffer_memos = 1;
    p.overscan_active = p.fast_render = 1;
    p.overscan_format = "120_645";
    p.overscan_mode = "strip";
    spk_image edge{};
    if (spk_simulate(eng, &img, &p, &edge) != SPK_OK) return 1;
    char extended[1900]{};
    const int len = spk_stage_timings(extended, sizeof(extended));
    const auto& work = spk::stage_timing_snapshot().edge;
    check(len > 0 && len < int(sizeof(extended)) &&
              std::strstr(extended, "edge_rows=") && std::strstr(extended, "edge_pair_bytes="),
          "bounded export summary includes film-edge work");
    check(work.canvas == uint64_t(edge.height) && work.light == work.canvas &&
              work.print == work.canvas && work.scan == work.canvas && work.pair_bytes > 0,
          "whole render counts each edge row once");
    spk_image_free(&edge);
    p.overscan_active = 0;
    if (spk_simulate(eng, &img, &p, &edge) != SPK_OK) return 1;
    check(spk::stage_timing_snapshot().edge.canvas == 0, "work resets between exports");
    spk_image_free(&edge);
    // Camera receipt reads the exact applied meter from the successful
    // export, without a second scene scan or a guessed EV. Exercise each
    // preprocessing route through the same outer scope used by JNI.
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    p.halation_active = p.dir_couplers_active = 0;
    p.lens_blur_um = p.scanner_lens_blur = 0;
    p.scanner_unsharp[0] = p.scanner_unsharp[1] = 0;
    p.auto_exposure = 1;
    p.auto_exposure_method = "protect_shadows";
    p.crop = 0;
    p.upscale_factor = 1.0f;
    p.disable_buffer_memos = 1;
    uint64_t prior_id = 0;
    auto export_meter = [&](const spk_image& frame, const spk_params& settings, const char* name) {
        double expected = 0.0;
        if (settings.auto_exposure)
            check(spk_meter_exposure_ev(eng, &frame, &settings, &expected) == SPK_OK,
                  "reference meter succeeded");
        spk_image out{};
        uint64_t id;
        spk_status status;
        {
            spk::ScopedRenderTiming render(spk::RTK_EXPORT);
            id = render.render_id();
            status = render.finish(spk_simulate(eng, &frame, &settings, &out));
        }
        double observed = 0.0;
        const bool valid = spk::export_film_meter_ev(id, &observed);
        check(status == SPK_OK && (settings.auto_exposure ?
              valid && std::fabs(observed - expected) < 1e-12 : !valid), name);
        check(!spk::export_film_meter_ev(prior_id, &observed),
              "previous render ID is not reusable");
        prior_id = id;
        spk_image_free(&out);
    };
    export_meter(img, p, "whole-frame exact export records consumed EV");
    p.crop = 1;
    p.crop_center[0] = p.crop_center[1] = 0.5f;
    p.crop_size[0] = p.crop_size[1] = 0.5f;
    export_meter(img, p, "crop-only exact export records original pre-crop EV");
    p.upscale_factor = 1.2f;
    export_meter(img, p, "materialized crop and rescale record original pre-crop EV");
    p.crop = 0;
    p.upscale_factor = 1.0f;
    p.auto_exposure_method = "adaptive_matrix";
    p.auto_exposure_locked = 1;
    p.auto_exposure_lock_ev = -1.75f;
    export_meter(img, p, "locked matrix export preserves exact selected EV");
    p.auto_exposure_method = "spot_point";
    export_meter(img, p, "locked point export preserves exact selected EV");
    p.auto_exposure_locked = 0;
    p.auto_exposure_method = "center_weighted";
    std::vector<float> band_input(192u * 128u * 3u);
    for (size_t i = 0; i < band_input.size(); ++i)
        band_input[i] = 0.01f + 0.7f * ((i * 11u) % 761u) / 760.0f;
    spk_image band_image{band_input.data(), 192, 128, SPK_CS_PROPHOTO};
    const auto before_bands = spk_band_render_bands();
    spk_set_band_render_limits(1, 192 * 40);
    export_meter(band_image, p, "banded export records whole uncropped EV once");
    spk_set_band_render_limits(0, 0);
    check(spk_band_render_bands() > before_bands, "banded route really executed");
    // Cancellation must interrupt direct metering inside its native row
    // dispatch, not merely check a token before and after a full scene scan.
    {
        std::vector<float> large(1700u * 40u * 3u, 0.184f);
        spk_image meter_image{large.data(),1700,40,SPK_CS_PROPHOTO};
        p.auto_exposure_method = "protect_shadows";
        int polls = 0;
        double ev = -99.0;
        const auto cancelled = spk_meter_exposure_ev_cancellable(
            eng, &meter_image, &p, &ev, [](void* state) -> int {
                return ++*static_cast<int*>(state) >= 3;
            }, &polls);
        check(cancelled == SPK_ERR_CANCELLED && polls >= 3 && ev == 0.0,
              "direct meter cancellation discards any unfinished value");
        p.auto_exposure_method = "center_weighted";
    }
    p.auto_exposure = 0;
    export_meter(img, p, "meter OFF never reports prior export EV");
    // Neither an unfinished/failed render nor an unrelated preview may
    // give a subsequent camera receipt the old or a fabricated value.
    {
        spk::ScopedRenderTiming abandoned(spk::RTK_EXPORT);
        prior_id = abandoned.render_id();
        spk::note_applied_film_meter(4.0);
        abandoned.finish(SPK_ERR_CANCELLED);
    }
    double stale=0.0;
    check(!spk::export_film_meter_ev(prior_id, &stale), "failed export is not publishable evidence");
    p.auto_exposure = 1;
    spk_image preview{};
    check(spk_simulate_preview(eng, &img, &p, &preview) == SPK_OK &&
          !spk::export_film_meter_ev(spk::stage_timing_render_id(), &stale), "preview is not exact export evidence");
    spk_image_free(&preview);
    // Scientific observation uses the exact native Y/placement transform,
    // not the old power-norm histogram or a transform of bin centres.
    {
        spk_params scene;
        spk_default_params(&scene);
        scene.film_profile = "kodak_portra_400";
        scene.print_profile = "kodak_portra_endura";
        scene.scene_latitude_active = 0;
        std::vector<float> stripes(131072u * 3u, 0.f);
        for (size_t i = 0; i < stripes.size()/3; ++i)
            stripes[3*i+(i%2)] = 1.0f; // old fixed stride would see only one color
        spk_image field{stripes.data(),512,256,SPK_CS_PROPHOTO};
        double a[SPK_SCENE_LATITUDE_OBSERVATION_VALUES]{}, b[SPK_SCENE_LATITUDE_OBSERVATION_VALUES]{};
        check(spk_scene_latitude_observation(eng,&field,&scene,0,a,nullptr,nullptr)==SPK_OK &&
              a[128]==65536.0 && a[129]==0.0, "bounded whole-source observation");
        const int red=int((std::log2(0.2880402/0.184)+16)*4);
        const int green=int((std::log2(0.7118741/0.184)+16)*4);
        check(a[red]>.49 && a[red]<.51 && a[green]>.49 && a[green]<.51,
              "stratification avoids aliasing alternating saturated pixels");
        check(spk_scene_latitude_observation(eng,&field,&scene,0,b,nullptr,nullptr)==SPK_OK &&
              std::memcmp(a,b,sizeof(a))==0, "scene observation exactly repeatable");
        std::vector<float> samples={0,0,0,100,0,0,0,.1f,0,0,0,1,-.01f,.8f,.1f,
            .1f,.1f,.1f,std::numeric_limits<float>::quiet_NaN(),0,0};
        spk_image small{samples.data(),7,1,SPK_CS_PROPHOTO};
        scene.scene_latitude_active=1;
        scene.scene_latitude_highlight_knee=0;
        scene.scene_latitude_highlight_room=1;
        scene.scene_latitude_shadow_knee=-1;
        scene.scene_latitude_shadow_room=1;
        scene.scene_latitude_max_lift=2;
        check(spk_scene_latitude_observation(eng,&small,&scene,1,a,nullptr,nullptr)==SPK_OK &&
            a[128]==6.0 && a[129]==1.0 && a[0]>=1.0/6.0,
            "finite black is counted and nonfinite input is excluded");
        spk::SceneLatitudeParams sl;
        sl.active=true;sl.highlight_knee=0;sl.highlight_room=1;sl.shadow_knee=-1;sl.shadow_room=1;sl.max_lift=2;
        double expected[128]{};
        for (size_t i=0;i<6;++i) {
            double rgb[]{2*double(samples[i*3]),2*double(samples[i*3+1]),2*double(samples[i*3+2])};
            spk::scene_latitude_apply(sl,rgb);
            double y=.2880402*std::max(0.0,rgb[0])+.7118741*std::max(0.0,rgb[1])+
                .0000857*std::max(0.0,rgb[2]);
            int bin=y>0?std::clamp(int((std::log2(y/.184)+16)*4),0,127):0;
            expected[bin]+=1.0/6.0;
        }
        bool parity=true;
        for(int i=0;i<128;++i)parity=parity && std::fabs(expected[i]-a[i])<1e-12;
        check(parity, "observation reports actual per-sample native scene transform");
        scene.digital_intermediate=1;scene.scan_film=0;
        check(spk_scene_latitude_observation(eng,&small,&scene,1,a,nullptr,nullptr)==SPK_OK &&
            a[129]==0.0, "DI negative route does not invent placement");
        scene.scan_film=1;
        check(spk_scene_latitude_observation(eng,&small,&scene,1,a,nullptr,nullptr)==SPK_OK &&
            a[129]==1.0, "direct scan takes precedence over DI just as render does");
        int polls=0;
        std::fill(std::begin(b),std::end(b),-1.0);
        check(spk_scene_latitude_observation(eng,&field,&scene,0,b,
            [](void* state)->int{return ++*static_cast<int*>(state)>=3;},&polls)==SPK_ERR_CANCELLED &&
            std::all_of(std::begin(b),std::end(b),[](double v){return v==-1.0;}),
            "cancelled scene observation never publishes partial fractions");
    }
    spk_engine_destroy(eng);

    std::printf(g_fail ? "test_stage_timings: FAIL\n" : "test_stage_timings: ALL OK\n");
    return g_fail;
}

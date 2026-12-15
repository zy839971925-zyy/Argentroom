// Linux link-time fault injection. SPDX-License-Identifier: GPL-3.0-or-later
// The production objects are unchanged. No physical GPU is needed or claimed.
#include "spektra.h"
#include "model/grain.h"
#include "runtime/stage_timer.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

namespace {
int calls = 0, successes = 0;
bool available = true;
struct Output : spk_image {
    Output() : spk_image{} {}
    ~Output() { spk_image_free(this); }
};
void check(bool ok, const char* what) {
    if (!ok) { std::fprintf(stderr, "FAIL: %s\n", what); std::exit(1); }
}
} // namespace

extern "C" bool available_stub() asm("__wrap__ZN3spk3gpu9availableEv");
extern "C" bool available_stub() { return available; }
extern "C" bool grain_stub(const float*, int, int, const float*, const float*, int,
                           bool, const double*, double, const spk::GrainParams&, float*, float*)
    asm("__wrap__ZN3spk20try_gpu_grain_layersEPKfiiS1_S1_ibPKddRKNS_11GrainParamsEPfS7_");
extern "C" bool grain_stub(const float*, int w, int h, const float*, const float*, int,
                           bool, const double*, double, const spk::GrainParams&, float* tmp, float* out) {
    ++calls;
    // A declined submission may leave scratch dirty but never corrupt input.
    std::fill_n(tmp, size_t(w) * h * 3, NAN);
    if (calls > successes) return false;
    std::fill_n(out, size_t(w) * h * 3, .75f);  // make any leaked GPU prefix unmistakable
    return true;
}

int main(int argc, char** argv) {
    if (argc < 2) return 2;
    spk_engine* engine = nullptr;
    check(spk_engine_create(argv[1], &engine) == SPK_OK, "create");
    constexpr int w = 384, h = 512;
    std::vector<float> src(w * h * 3);
    for (size_t i = 0; i < src.size(); ++i) src[i] = .04f + .57f * float(i % 193) / 193.f;
    spk_image image{src.data(), w, h, SPK_CS_PROPHOTO};
    spk_params p{};
    p.film_profile = "kodak_portra_400";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.disable_buffer_memos = p.grain_active = p.fast_render = 1;
    p.halation_active = p.print_glare_active = 0;
    p.gpu_export = SPK_GPU_EXPORT_FAST_NOISE;

    auto run = [&](int succeed, Output& out) {
        successes = succeed;
        calls = 0;
        check(spk_simulate(engine, &image, &p, &out) == SPK_OK && out.data, "render");
        for (int i = 0; i < out.width * out.height * 3; ++i)
            check(std::isfinite(out.data[i]), "dirty private scratch never leaked");
        return spk::stage_timing_snapshot().edge;
    };
    {
        Output whole, unsupported, strict, off;
        auto st = run(0, whole);
        check(calls == 1 && st.grain_fallback == 1 && st.fast_grain == h,
              "supported whole-frame refusal reaches Fast grain");
        const float old = p.grain_micro_structure[1];
        p.grain_micro_structure[1] = 20000.f;
        st = run(0, unsupported);
        check(calls == 1 && !st.grain_fallback && !st.fast_grain, "unsupported model kept");
        p.grain_micro_structure[1] = old;
        p.fast_render = 0;
        st = run(0, strict);
        check(calls == 1 && !st.grain_fallback && !st.fast_grain, "Exact grain kept");
        p.fast_render = 1;
        available = false;
        st = run(0, off);
        check(!calls && !st.grain_fallback && st.fast_grain == h, "absent backend kept");
        available = true;
    }

    spk_set_band_render_limits(1, 64000);
    for (int scan : {0, 1}) for (float mix : {1.f, .42f}) {
        p.scan_film = scan;
        p.grain_amount = mix;
        Output first, late, gpu, interrupted, retry;
        const auto early = run(0, first);
        check(calls == 1 && early.grain_fallback == 1 && !early.grain_restart && early.fast_grain,
              "one refusal latches the CPU sampler");
        const auto second = run(1, late);
        check(calls == 2 && second.grain_fallback == 1 && second.grain_restart == 1 &&
              second.fast_grain == early.fast_grain, "late refusal restarts privately exactly once");
        const auto bytes = size_t(first.width) * first.height * 3 * sizeof(float);
        check(first.width == late.width && first.height == late.height &&
              !std::memcmp(first.data, late.data, bytes), "no mixed sampler seam");
        const auto all = run(1000, gpu);
        check(calls > 1 && !all.grain_fallback && !all.fast_grain &&
              std::memcmp(first.data, gpu.data, bytes), "successful GPU kept");
        calls = 0;
        successes = 1;
        int fired = 0;
        const auto rc = spk_simulate_cancellable(engine, &image, &p, &interrupted, [](void* data) {
            if (calls < 2) return 0;
            ++*static_cast<int*>(data);
            return 1;
        }, &fired);
        check(rc == SPK_ERR_CANCELLED && fired && calls == 2 && !interrupted.data &&
              !interrupted.width && !interrupted.height, "cancellation wins over a grain retry");
        run(0, retry);
        check(!std::memcmp(first.data, retry.data, bytes), "fresh render after cancellation");
    }
    // A working device is not always the lower-memory implementation.
    // Force the 800T export planner on a small portrait, including a short
    // final core. The successful stub writes conspicuous constant grain.
    p.scan_film = 0;
    p.film_profile = "cinestill_800t";
    p.grain_amount = 1.f;
    p.halation_active = p.extended_dynamic_range = 1;
    spk_set_band_render_limits(1, 70000);
    p.halation_headroom_ev = 4;
    p.halation_boost_ev = .6f;
    p.halation_boost_range = .35f;
    p.halation_protect_ev = 3.5f;
    p.halation_halation_spatial_scale = 1.25f;
    p.film_format_mm = 56;
    p.overscan_active = 1;
    p.overscan_format = "120_645";
    p.overscan_mode = "strip";
    for (int edge : {1, 0}) {
        p.overscan_active = edge;
        Output compact, reference, mixed, strict;
        const auto first = spk_band_render_bands();
        const auto passes = spk_band_boost_prepasses();
        const auto work = run(1000, compact);
        const auto bands = spk_band_render_bands() - first;
        check(!calls && bands >= 4 && work.shared == 1 && work.source == unsigned(h) &&
              spk_band_boost_prepasses() == passes &&
              work.fast_grain >= unsigned(compact.height) &&
              work.fast_grain < 2u * unsigned(compact.height) &&
              !work.grain_fallback && !work.grain_restart,
              "wide Fast bands avoid full GPU overlap before first submission");
        check(spk::film_routes().completed.fast_develop == bands,
              "windowed Fast development throughout");
        available = false;
        run(0, reference);
        check(compact.width == reference.width && compact.height == reference.height &&
              !std::memcmp(compact.data, reference.data,
                  size_t(compact.width) * compact.height * 3 * sizeof(float)),
              "wide Fast agrees with compact backend including tail and seams");
        available = true;
        p.grain_amount = .42f;
        const auto mix_work = run(1000, mixed);
        check(calls > 1 && !mix_work.fast_grain, "mixed grain retains the device path");
        p.grain_amount = 1.f;
        p.fast_render = 0;
        const auto exact_work = run(1000, strict);
        check(calls > 1 && !exact_work.fast_grain, "Exact retains the device path");
        p.fast_render = 1;
    }
    spk_set_band_render_limits(0, 0);
    spk_engine_destroy(engine);
    std::puts("test_grain_refusal: ALL OK");
}

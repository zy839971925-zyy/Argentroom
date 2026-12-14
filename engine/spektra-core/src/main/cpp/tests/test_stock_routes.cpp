// Argentroom — exercise every bundled film on its native print/slide route. GPLv3.
#include "profiles/profile.h"
#include "profiles/json_min.h"
#include "spektra.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>

int main(int argc, char** argv) {
    spk_engine* engine = nullptr;
    if (argc != 2 || spk_engine_create(argv[1], &engine) != SPK_OK) return 2;
    int stocks = 0, bad = 0;
    for (const auto& entry : std::filesystem::directory_iterator(std::string(argv[1]) + "/profiles")) {
        if (entry.path().extension() != ".json") continue;
        const std::string id = entry.path().stem().string();
        try {
            std::ifstream file(entry.path());
            std::string text((std::istreambuf_iterator<char>(file)), {});
            const auto root = spk::json::parse(text);
            if (root->at("info").at("stage").str != "filming") continue;
            const auto stock = spk::load_profile_string(text);
            ++stocks;
            spk_params p{};
            spk_default_params(&p);
            p.film_profile = id.c_str();
            p.print_profile = stock.is_positive() ? "kodak_2383" : stock.target_print.c_str();
            p.scan_film = stock.is_positive();
            p.fast_render = 1;
            p.auto_exposure = p.grain_active = p.halation_active = p.glare_active = p.print_glare_active = 0;
            p.scanner_unsharp[1] = p.scanner_lens_blur = 0;
            float pixels[27];
            for (int i = 0; i < 9; ++i)
                std::fill_n(pixels + i * 3, 3, std::ldexp(0.184f, i - 4));
            spk_image in{pixels, 9, 1, SPK_CS_LINEAR_SRGB}, out{};
            const auto status = spk_simulate(engine, &in, &p, &out);
            bool ok = status == SPK_OK && out.data && out.width == 9 && out.height == 1;
            if (ok) {
                float range = 0;
                for (int i = 0; i < 27; ++i) ok &= std::isfinite(out.data[i]);
                for (int i = 0; i < 3; ++i) range += out.data[24 + i] - out.data[i];
                ok &= range > 0.01f;
            }
            if (!ok) {
                std::fprintf(stderr, "%s: invalid grey ramp (%s) %s\n", id.c_str(),
                             spk_status_str(status), spk_last_error_message());
                ++bad;
            }
            spk_image_free(&out);
        } catch (const std::exception& e) {
            std::fprintf(stderr, "%s: %s\n", id.c_str(), e.what());
            ++bad;
        }
    }
    spk_engine_destroy(engine);
    std::printf("test_stock_routes: %d films, %d invalid\n", stocks, bad);
    return bad || stocks == 0;
}

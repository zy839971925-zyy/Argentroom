// SPDX-License-Identifier: GPL-3.0-only
// Diagnostic harness: run the shipping native export engine, not the preview API.
// RGBA8 sRGB on stdin, native per-pixel RGB and production 16-bit writers on disk.
// See tools/quality/export_edge_probe.md. No application defaults are changed.
#include "reference_input.h"
#include "spektra.h"
#include "kernels/pack_display.h"
#include "png_writer.h"
#include "tiff_writer.h"
#include <algorithm>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <vector>

int main(int argc, char** argv) {
    if (argc != 10 && argc != 11) {
        std::cerr << "assets width height cpu|gpu fast|exact plain|135 full|crop whole|band prefix [velvia-grain] < input.rgba\n";
        return 2;
    }
    const std::string route=argv[4], quality=argv[5], border=argv[6], geom=argv[7],
                      partition=argv[8], file=argv[9];
    const int w=std::stoi(argv[2]), h=std::stoi(argv[3]);
    if (w<1 || h<1 || int64_t(w)*h>64000000 || (route!="cpu" && route!="gpu") ||
        (quality!="fast" && quality!="exact") || (border!="135" && border!="plain") ||
        (geom!="crop" && geom!="full") || (partition!="whole" && partition!="band")) return 2;
    const bool grain=argc==11 && std::string(argv[10])=="velvia-grain";
    if(argc==11 && !grain) return 2;
    auto input=reference_input::target(std::cin,w,h,false);
    spk_engine* eng=nullptr;
    if (spk_engine_create(argv[1],&eng)!=SPK_OK) return 3;
    spk_params p; spk_default_params(&p);
    p.film_profile="kodak_portra_400"; p.print_profile="kodak_portra_endura";
    p.output_color_space=SPK_CS_SRGB; p.output_cctf_encoding=1;
    p.gpu_export=route=="gpu" ? SPK_GPU_EXPORT_CPU_NOISE : SPK_GPU_EXPORT_OFF;
    p.allow_gpu_scan=route=="gpu"; p.fast_render=quality=="fast"; p.disable_buffer_memos=1;
    // Remove intentionally stochastic variation: count new white points against a paired reference.
    p.grain_active=p.glare_active=p.print_glare_active=0;
    if (grain) {
        p.film_profile="fujifilm_velvia_100"; p.scan_film=1; p.grain_active=1;
        if (route=="gpu") p.gpu_export=SPK_GPU_EXPORT_FAST_NOISE;
    }
    p.overscan_active=border=="135"; p.overscan_format="135"; p.overscan_mode="strip";
    if (geom=="crop"){p.crop=1;p.crop_center[0]=.51;p.crop_center[1]=.49;p.crop_size[0]=.91;p.crop_size[1]=.83;}
    if (partition=="band"){spk_set_band_render_limits(1,int64_t(w)*128); spk_set_whole_frame_pixel_limit(int64_t(w)*h-1);}
    else spk_set_band_render_limits(int64_t(1)<<40,0);
    const auto scan0=spk_gpu_scan_frames(),print0=spk_gpu_print_frames(),halo0=spk_gpu_halation_frames(),bands0=spk_band_render_bands();
    spk_image in{input.data(),w,h,SPK_CS_PROPHOTO}, out{};
    if (spk_simulate(eng,&in,&p,&out)!=SPK_OK){spk_engine_destroy(eng);return 4;}
    const size_t stride=size_t(out.width)*4+13, n=size_t(out.width)*out.height;
    std::vector<uint8_t> packed(stride*out.height,0xA5);
    spk::pack_rgbf_to_rgba8(out.data,out.width,out.height,packed.data(),stride);
    bool ok=true;
    {
        std::ofstream rgba(file+".rgba",std::ios::binary), rgbf(file+".rgbf",std::ios::binary);
        rgbf.write(reinterpret_cast<const char*>(out.data),n*3*sizeof(float));
        for(int y=0;y<out.height;++y){
            auto* row=packed.data()+y*stride; rgba.write(reinterpret_cast<char*>(row),out.width*4);
            for(int x=0;x<out.width;++x) if(row[x*4+3]!=255) ok=false;
            for(size_t x=size_t(out.width)*4;x<stride;++x) if(row[x]!=0xA5) ok=false;
        }
        if(!rgba || !rgbf) ok=false;
    }
    auto png=argentroom::writePngFloatToFile(out.data,out.width,out.height,{},file+".png");
    auto tif=argentroom::writeTiffFloatToFile(out.data,out.width,out.height,{},argentroom::TiffCompression::None,file+".tif");
    std::cout << "{\"width\":" << out.width << ",\"height\":" << out.height
              << ",\"scan_frames\":" << spk_gpu_scan_frames()-scan0 << ",\"print_frames\":" << spk_gpu_print_frames()-print0
              << ",\"halo_frames\":" << spk_gpu_halation_frames()-halo0 << ",\"bands\":" << spk_band_render_bands()-bands0
              << ",\"opaque_stride_ok\":" << (ok?"true":"false") << "}\n";
    spk_image_free(&out);spk_engine_destroy(eng);
    return ok && png.ok && tif.ok ? 0 : 5;
}

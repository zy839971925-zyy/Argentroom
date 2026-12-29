// SPDX-License-Identifier: GPL-3.0-only
// Compare identical active Fast lens recipes with/without the split Fast LUT
// using two separately linked production-source builds.
#include "spektra.h"
#include <chrono>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>
int main(int argc,char**argv) {
    if(argc!=4)return 2;
    constexpr int w=768,h=1024;
    std::vector<float> f(size_t(w)*h*3);
    std::ifstream input(argv[2],std::ios::binary);
    if(!input.read(reinterpret_cast<char*>(f.data()),f.size()*sizeof(float)))return 3;
    spk_engine* e=nullptr;if(spk_engine_create(argv[1],&e)!=SPK_OK)return 4;
    spk_params p;spk_default_params(&p);
    p.film_profile="kodak_portra_400";p.print_profile="kodak_portra_endura";
    p.enlarger_lens_blur=20;p.fast_render=1;p.disable_buffer_memos=1;
    p.film_format_mm=16;p.auto_exposure=0;p.grain_active=p.halation_active=0;
    p.glare_active=p.print_glare_active=p.dir_couplers_active=0;
    p.scanner_unsharp[0]=p.scanner_unsharp[1]=0;p.extended_dynamic_range=0;
    p.gpu_export=SPK_GPU_EXPORT_OFF;p.allow_gpu_scan=0;
    spk_image in{f.data(),w,h,SPK_CS_PROPHOTO},out{};
    // Cold LUT and engine setup are not counted in the five warm A/B values.
    if(spk_simulate(e,&in,&p,&out)!=SPK_OK)return 5;spk_image_free(&out);
    auto start=std::chrono::steady_clock::now();
    if(spk_simulate(e,&in,&p,&out)!=SPK_OK)return 6;
    const double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();
    char buf[1800]{};spk_stage_timings(buf,sizeof buf);
    std::cout<<"WALL_MS "<<ms<<" "<<buf<<"\n";
    std::ofstream result(argv[3],std::ios::binary);
    result.write(reinterpret_cast<char*>(out.data),size_t(out.width)*out.height*3*sizeof(float));
    spk_image_free(&out);spk_engine_destroy(e);return result?0:7;
}

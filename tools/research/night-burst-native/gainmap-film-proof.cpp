// SPDX-License-Identifier: GPL-3.0-or-later
// Host only. The decoded geometry must come from actual LibRaw output.
#include "spektra.h"
#include "runtime/memory_budget.h"
#include <fstream>
#include <cstdio>
#include <memory>
#include <string>
#include <vector>
#include <cstring>
#include <stdexcept>
#include <cmath>
#include <limits>
#include <filesystem>
#define check(a) do { if(!(a)) { std::fprintf(stderr,"failed: %s at %d\n",#a,__LINE__); std::exit(2); } } while(0)
int main(int ac,char**av){
 if(ac!=5)return 2;
 spk::memory::process_memory_budget().set_limit_bytes(UINT64_MAX);
 spk_set_band_render_limits(INT64_MAX/4,4000000);spk_set_whole_frame_pixel_limit(0);
 spk_engine* e=nullptr;check(spk_engine_create(av[1],&e)==SPK_OK);
 const int fullw=std::stoi(av[3]),fullh=std::stoi(av[4]),w=1024,h=768,x=(fullw-w)/2,y=(fullh-h)/2;
 check(fullw>=w&&fullh>=h);std::printf("actual decoded source %dx%d; centre ROI (%d,%d) %dx%d\n",fullw,fullh,x,y,w,h);
 std::string d=av[2];
 double frozen_ev=0;
 std::vector<float> original;
 for(const auto* name:{"payload_N002","promoted-reference-native-code","fused-derivative-native-code"}){
  std::vector<float> source(size_t(w)*h*3);
  const auto pathname=d+"/"+name+".linear.f32";
  check(std::filesystem::file_size(pathname)==size_t(fullw)*fullh*3*sizeof(float));
  std::ifstream f(pathname,std::ios::binary);
  for(int j=0;j<h;++j){f.seekg((size_t(y+j)*fullw+x)*3u*4u);f.read(reinterpret_cast<char*>(source.data()+size_t(j)*w*3),size_t(w)*3*4);check(bool(f));}
  if(original.empty())original=source;
  if(std::string(name)=="promoted-reference-native-code")check(source==original);
  spk_image input{source.data(),w,h,SPK_CS_PROPHOTO};
  spk_params base{};spk_default_params(&base);base.auto_exposure_method="adaptive_matrix";base.auto_exposure=1;
  if(std::string(name)=="payload_N002")check(spk_meter_exposure_ev(e,&input,&base,&frozen_ev)==SPK_OK);
  for(const auto* film:{"fujifilm_velvia_100","kodak_portra_400"}){
   for(int grain:{0,1}){
    spk_params p=base;p.film_profile=film;p.scan_film=std::string(film)=="fujifilm_velvia_100";p.print_profile="kodak_portra_endura";
    p.auto_exposure_locked=1;p.auto_exposure_lock_ev=frozen_ev;
    p.grain_active=grain;p.grain_amount=.4f;
    p.halation_active=0;p.glare_active=0;p.print_glare_active=0;p.dir_diffusion_size_um=0;p.gpu_preview=0;p.gpu_export=0;p.disable_buffer_memos=1;
    spk_image out{};auto st=spk_simulate_cancellable(e,&input,&p,&out,nullptr,nullptr);if(st!=SPK_OK)std::fprintf(stderr,"status %d %s %s\n",int(st),spk_status_str(st),spk_last_error_message());check(st==SPK_OK);
    check(out.width==w&&out.height==h);
    const auto file=d+"/"+name+"-"+film+"-"+std::to_string(grain)+".f32";
    std::ofstream o(file,std::ios::binary);o.write(reinterpret_cast<char*>(out.data),size_t(w)*h*3*4);check(bool(o));
    printf("%s %s grain=%d %dx%d frozenEV %.8f\n",name,film,grain,w,h,frozen_ev);fflush(stdout);
    spk_image_free(&out);
   }
  }
 }
 spk_engine_destroy(e);
}

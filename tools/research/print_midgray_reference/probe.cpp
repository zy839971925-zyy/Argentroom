// SPDX-License-Identifier: GPL-3.0-only
// Same source is compiled against the independently pinned historical engine
// and the candidate; only the candidate header has the explicit model field.
#include "spektra.h"
#include "runtime/print_digest.h"
#include "runtime/stages/printing.h"
#include "runtime/stages/filming.h"
#include "runtime/color_reference.h"
#include "model/film_reference.h"
#include "profiles/profile.h"
#include "io/npy_lut.h"
#include "D55.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <stdexcept>
#include <vector>
#include <string>

extern uint64_t spk_test_print_density_cache_hits(spk_engine*);
extern uint64_t spk_test_print_density_cache_misses(spk_engine*);
static void require(bool ok,const char* err){if(!ok)throw std::runtime_error(err);}
static bool equal(const std::vector<float>&a,const std::vector<float>&b){
 return a.size()==b.size() && !std::memcmp(a.data(),b.data(),a.size()*sizeof(float));
}
static double maxdiff(const std::vector<float>&a,const std::vector<float>&b){
 require(a.size()==b.size(),"different output shape");double d=0;
 for(size_t i=0;i<a.size();++i){require(std::isfinite(a[i])&&std::isfinite(b[i]),"nonfinite pixel");d=std::max(d,std::abs(double(a[i])-b[i]));}return d;
}
static double luma(const std::vector<float>&a,int w=64,int y=4,int x=28){
 const auto i=(size_t(y)*w+x)*3;
 return .2126*a[i]+.7152*a[i+1]+.0722*a[i+2];
}
static std::vector<float> wedge(int w,int h){
 const std::array<float,8> tone{.012f,.035f,.09f,.184f,.32f,.5f,.75f,1.f};
 std::vector<float> data(size_t(w)*h*3);
 for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++)data[(size_t(y)*w+x)*3+c]=tone[x*8/w];
 return data;
}
static spk_params params(const std::array<const char*,2>& stock,float fg,float pg,float ev,int model=0){
 spk_params p;spk_default_params(&p);p.film_profile=stock[0];p.print_profile=stock[1];
 p.auto_exposure=0;p.exposure_compensation_ev=ev;p.grain_active=p.halation_active=p.glare_active=p.print_glare_active=0;
 p.dir_couplers_active=0;p.scanner_unsharp[0]=p.scanner_unsharp[1]=0;p.extended_dynamic_range=0;
 p.disable_buffer_memos=1;p.density_curve_gamma=fg;p.print_density_curve_gamma=pg;p.scan_film=0;
 p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;p.fast_render=0;p.gpu_export=SPK_GPU_EXPORT_OFF;
#ifndef LEGACY_PROBE
 p.print_midgray_reference_model=model;
#else
 require(model==0,"legacy cannot use new mode");
#endif
 return p;
}
static std::vector<float> render(spk_engine* e,const std::vector<float>&data,int w,int h,spk_params p,bool preview=false){
 spk_image in{const_cast<float*>(data.data()),w,h,SPK_CS_PROPHOTO},out{};
 const auto st=preview?spk_simulate_preview(e,&in,&p,&out):spk_simulate(e,&in,&p,&out);
 require(st==SPK_OK && out.data && out.width==w && out.height==h,"real engine render failed or changed geometry");
 std::vector<float> res(out.data,out.data+size_t(w)*h*3);spk_image_free(&out);
 for(float x:res)require(std::isfinite(x),"nonfinite result");return res;
}
int main(int argc,char**argv) try{
 if(argc!=3 && argc!=4)return 2;
 std::string root=argv[1];
 std::ofstream legacy(argv[2],std::ios::binary);require(legacy.good(),"legacy output unavailable");
 spk_engine* engine=nullptr;require(spk_engine_create(argv[1],&engine)==SPK_OK,"engine create");
 auto spectra=spk::load_npy(root+"/luts/spectral_upsampling/irradiance_xy_tc.npy");
 const auto data=wedge(64,8);
 int exact_cases=0,unity_cases=0,fast_cases=0;
 for(auto stock:{std::array<const char*,2>{"kodak_portra_400","kodak_portra_endura"},
                 std::array<const char*,2>{"cinestill_800t","kodak_2383"},
                 std::array<const char*,2>{"ilford_hp5_plus_400","ilford_multigrade_iv_rc"}}){
  auto film=spk::load_profile_file(root+"/profiles/"+stock[0]+".json");
  auto paper=spk::load_profile_file(root+"/profiles/"+stock[1]+".json");
  auto tc=spk::build_filming_tc_lut(film,spectra,spk::uses_tungsten_film_reference(film)?spk::kTungstenFilmIlluminant:kD55);
  double cc[3]={0,0,0};spk::resolve_neutral_cc(root+"/filters/neutral_print_filters.json",paper.stock,"TH-KG3",film.stock,cc);
  auto printing=spk::digest_printing_params(cc,spk::enlarger_illuminant("TH-KG3"),1.,1.f);
  auto factor=[&](float g,double ev){return spk::compute_midgray_exposure_factor(film,paper,tc,printing.filtered_illuminant,g,ev,true,true);};
  std::array<double,3> old_y{},new_y{};int evindex=0;
  for(auto ev:{-2.f,0.f,2.f}){
    for(auto g:{std::array<float,2>{1,1},{.7f,1},{1,.7f},{1.4f,1},{1,1.4f},{.7f,1.4f}}){
      auto p=params(stock,g[0],g[1],ev);
      const auto a=render(engine,data,64,8,p);
      legacy.write(reinterpret_cast<const char*>(a.data()),a.size()*sizeof(float));exact_cases++;
#ifndef LEGACY_PROBE
      p.print_midgray_reference_model=1;
      const auto b=render(engine,data,64,8,p);
      const double d=maxdiff(a,b);
      if(g[0]==g[1]){require(equal(a,b),"unity gamma default changed");unity_cases++;}
      if(g[0]==.7f && g[1]==1.4f){
        old_y[evindex]=luma(a);new_y[evindex]=luma(b);
        const auto m=(size_t(4)*64+28)*3;
        std::cout<<std::setprecision(9)<<stock[0]<<"/"<<stock[1]<<" ev="<<ev
          <<" independent_reference_factor="<<factor(g[0],ev)<<" legacy_factor="<<factor(g[1],ev)
          <<" old_rgb="<<a[m]<<","<<a[m+1]<<","<<a[m+2]<<" new_rgb="<<b[m]<<","<<b[m+1]<<","<<b[m+2]
          <<" whole_max="<<d<<"\n";
        if(ev!=0){
          p.fast_render=1;
          const auto fast=render(engine,data,64,8,p);
          const auto f=maxdiff(b,fast);
          std::cout<<"  FAST/EXACT max="<<f<<"\n";
          require(f<.005,"Fast/Exact materially diverged");
          fast_cases++;
          p.fast_render=0;
        }
      }
#endif
    }
    evindex++;
  }
#ifndef LEGACY_PROBE
  auto range=[](const auto& x){return *std::max_element(x.begin(),x.end())-*std::min_element(x.begin(),x.end());};
  std::cout<<stock[0]<<" compensated midgray Y range old="<<range(old_y)<<" corrected="<<range(new_y)<<"\n";
  require(range(new_y)<range(old_y)*.35,"corrected midgray not stabilized across -2/0/+2 EV");
  // No normalization and no compensation -> both factors exactly 1.
  auto p=params(stock,.7f,1.4f,2);p.print_exposure_compensation=0;p.normalize_print_exposure=0;
  const auto unnormalized=render(engine,data,64,8,p);
  p.print_midgray_reference_model=1;
  require(equal(unnormalized,render(engine,data,64,8,p)),"no-balance path changed");
  p=params(stock,.7f,1.4f,2);p.scan_film=1;
  const auto direct=render(engine,data,64,8,p);
  p.print_midgray_reference_model=1;
  require(equal(direct,render(engine,data,64,8,p)),"direct scan changed");
  p=params(stock,.7f,1.4f,2);p.digital_intermediate=1;
  const auto di=render(engine,data,64,8,p);
  p.print_midgray_reference_model=1;
  require(equal(di,render(engine,data,64,8,p)),"DI changed");
  // With one live engine, a model change must miss the exact print-density
  // memo despite identical developed film; immediately repeating must hit.
  p=params(stock,.7f,1.4f,2);p.disable_buffer_memos=0;
  const auto old=render(engine,data,64,8,p,true);
  auto hits=spk_test_print_density_cache_hits(engine),misses=spk_test_print_density_cache_misses(engine);
  require(equal(old,render(engine,data,64,8,p,true)),"old repeat changed");
  require(spk_test_print_density_cache_hits(engine)>hits,"old print memo not exercised");
  p.print_midgray_reference_model=1;
  const auto fix=render(engine,data,64,8,p,true);
  require(spk_test_print_density_cache_misses(engine)>misses,"new model aliases old print memo");
  require(maxdiff(old,fix)>.05,"memo test did not distinguish models");
  hits=spk_test_print_density_cache_hits(engine);
  require(equal(fix,render(engine,data,64,8,p,true)),"corrected repeat changed");
  require(spk_test_print_density_cache_hits(engine)>hits,"corrected print memo not exercised");
  p.print_midgray_reference_model=0;
  require(equal(old,render(engine,data,64,8,p,true)),"switch back did not restore old memo output");
  std::cout<<"  no-balance/direct/DI bit-identical; model transition and memo hits verified\n";
#endif
 }
#ifndef LEGACY_PROBE
 if(argc==4 && std::string(argv[3])=="gpu"){
   const auto large=wedge(161,513);
   auto p=params({"kodak_portra_400","kodak_portra_endura"},.7f,1.4f,2,1);
   const auto cpu=render(engine,large,161,513,p);
   const auto before=spk_gpu_print_frames();
   p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
   const auto gpu=render(engine,large,161,513,p);
   const auto count=spk_gpu_print_frames()-before;
   std::cout<<"GPU real print frames="<<count<<" exact max="<<maxdiff(cpu,gpu)<<"\n";
   require(count>0 && maxdiff(cpu,gpu)<.002,"actual corrected GPU print parity failed");
 }
#endif
 spk_engine_destroy(engine);
 require(legacy.good(),"legacy proof write failed");
 std::cout<<"legacy exact frames="<<exact_cases<<" unity byte-identical model cases="<<unity_cases<<" fast cases="<<fast_cases<<"\n";
 return 0;
}catch(const std::exception& ex){std::cerr<<"FAIL: "<<ex.what()<<"\n";return 1;}

// SPDX-License-Identifier: GPL-3.0-only
// Actual C++ engine, the same source linked independently against old/new.
#include "spektra.h"
#include "runtime/color_reference.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <limits>
#include <stdexcept>
#include <string>
#include <vector>

extern uint64_t spk_test_print_density_cache_hits(spk_engine*);
extern uint64_t spk_test_print_density_cache_misses(spk_engine*);
using Stock=std::array<const char*,2>;
static const Stock stocks[]={{"kodak_portra_400","kodak_portra_endura"},
    {"cinestill_800t","kodak_2383"},{"ilford_hp5_plus_400","ilford_multigrade_iv_rc"}};
static void require(bool y,const char* why){if(!y)throw std::runtime_error(why);}
static bool equal(const std::vector<float>&a,const std::vector<float>&b){return a.size()==b.size()&&!std::memcmp(a.data(),b.data(),a.size()*sizeof(float));}
static double diff(const std::vector<float>&a,const std::vector<float>&b){
 require(a.size()==b.size(),"shape");double m=0;for(size_t i=0;i<a.size();i++){m=std::max(m,std::abs(double(a[i])-b[i]));}return m;
}
static std::vector<float> wedge(int w,int h){
 const std::array<float,12> l{.001f,.007f,.012f,.035f,.09f,.184f,.32f,.5f,.75f,1.f,2.f,5.f};
 std::vector<float>a(size_t(w)*h*3);for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int k=0;k<3;k++)a[(size_t(y)*w+x)*3+k]=l[x*12/w];return a;
}
static std::array<double,12> levels(const std::vector<float>&a,int w=96,int h=8){
 std::array<double,12> out{};for(int j=0;j<12;j++){auto i=(size_t(h/2)*w+j*w/12+w/24)*3;out[j]=.2126*a[i]+.7152*a[i+1]+.0722*a[i+2];}return out;
}
static double range(const std::vector<float>& a,int w=96,int h=8){auto y=levels(a,w,h);return *std::max_element(y.begin(),y.end())-*std::min_element(y.begin(),y.end());}
static spk_params params(Stock stock){
 spk_params p;spk_default_params(&p);p.film_profile=stock[0];p.print_profile=stock[1];
 p.auto_exposure=0;p.exposure_compensation_ev=0;p.grain_active=p.halation_active=p.glare_active=p.print_glare_active=0;
 p.dir_couplers_active=0;p.scanner_unsharp[0]=p.scanner_unsharp[1]=0;p.extended_dynamic_range=0;
 p.disable_buffer_memos=1;p.scan_film=0;p.normalize_print_exposure=0;p.print_exposure_compensation=0;p.fast_render=0;
 p.gpu_export=SPK_GPU_EXPORT_OFF;p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;return p;
}
static std::vector<float> render(spk_engine*e,const std::vector<float>&a,int w,int h,spk_params p,const char*tap=nullptr,bool preview=false){
 spk_image in{const_cast<float*>(a.data()),w,h,SPK_CS_PROPHOTO},o{};
 const auto st=tap?spk_simulate_tap(e,&in,&p,tap,&o):preview?spk_simulate_preview(e,&in,&p,&o):spk_simulate(e,&in,&p,&o);
 require(st==SPK_OK && o.width==w && o.height==h && o.data,"actual native render");
 std::vector<float> result(o.data,o.data+size_t(w)*h*3);spk_image_free(&o);
 for(float v:result)require(std::isfinite(v),"nonfinite output");return result;
}
static void choose(spk_params& p,int b,int w,float bl,float wl){p.scanner_black_correction=b;p.scanner_white_correction=w;p.scanner_black_level=bl;p.scanner_white_level=wl;}
int main(int argc,char** argv)try{
 if(argc<3||argc>4)return 2;spk_engine*e=nullptr;require(spk_engine_create(argv[1],&e)==SPK_OK,"engine");
 std::ofstream old(argv[2],std::ios::binary);require(old.good(),"old frame file");int historical=0,extreme=0,fastcases=0;
 auto save=[&](const auto& buf){old.write(reinterpret_cast<const char*>(buf.data()),buf.size()*sizeof(float));historical++;};
 const int w=96,h=8;const auto a=wedge(w,h);
 for(auto stock:stocks){
  auto p=params(stock);
  // Reachable old levels, including all 4 toggle combinations, five gammas,
  // user-requested inverse mapping and an actual Fast historical endpoint.
  for(float pg:{.5f,.7f,1.f,1.4f,2.f})for(auto flags:{std::array<int,2>{0,0},{1,0},{0,1},{1,1}}){
   p.print_density_curve_gamma=pg;choose(p,flags[0],flags[1],.01f,.98f);save(render(e,a,w,h,p));
  }
  p.print_density_curve_gamma=1;choose(p,1,1,.95f,.05f);
  auto reversed=render(e,a,w,h,p);save(reversed);require(levels(reversed).front()>levels(reversed).back(),"intentional old inverse mapping was lost");
  p.fast_render=1;choose(p,1,1,.01f,.98f);save(render(e,a,w,h,p));p.fast_render=0;
  // Separate legacy exposure-normalization branch. Gamma is still the pinned
  // old behavior: this P0 does not adopt the nominal upstream reference.
  p.normalize_print_exposure=1;p.print_exposure_compensation=1;p.exposure_compensation_ev=1.5f;
  save(render(e,a,w,h,p));p=params(stock);
#ifndef LEGACY_PROBE
  choose(p,0,0,.01f,.98f);
  auto uncorrected=render(e,a,w,h,p);
  auto untapped=render(e,a,w,h,p,"print_density_cmy");
  // Impossible 18% anchors: two-side high/low/equal and one-sided high/low.
  for(auto t:{std::array<float,5>{1,1,.60f,.98f,.21f},{1,1,0,.10f,.06f},{1,1,.5f,.5f,0},
              {1,0,.6f,.98f,.15f},{0,1,.01f,.10f,.01f},{1,1,.8f,.98f,.10f},{1,1,0,0,0}}){
   choose(p,int(t[0]),int(t[1]),t[2],t[3]);
   auto corrected=render(e,a,w,h,p);
   require(equal(untapped,render(e,a,w,h,p,"print_density_cmy")),"unreachable scanner levels changed physical print density");
   auto span=range(corrected);
   std::cout<<std::setprecision(9)<<stock[0]<<" unreachable B"<<t[0]<<" "<<t[2]<<" W"<<t[1]<<" "<<t[3]<<" span="<<span<<" density=byte-identical\n";
   require(span>=t[4],"unreachable midgray destroyed legitimate contrast");
   if(t[4]>0) require(!equal(corrected,uncorrected),"user's scanner levels were discarded");
   if(t[0]==1&&t[1]==1&&t[4]>.05&&t[2]!=.8f){
      p.fast_render=1;auto f=render(e,a,w,h,p);p.fast_render=0;
      std::cout<<"  Fast/Exact max="<<diff(f,corrected)<<"\n";require(diff(f,corrected)<.005,"Fast/Exact");fastcases++;
   }
   extreme++;
  }
  // Invalid active nonfinite levels fail safe to the ordinary scan, never
  // partially alter the plate. An unused level cannot block the active one.
  float nan=std::numeric_limits<float>::quiet_NaN(),inf=std::numeric_limits<float>::infinity();
  for(auto x:{nan,inf,-inf}){
   choose(p,1,1,x,.98f);require(equal(uncorrected,render(e,a,w,h,p)),"nonfinite black");
   choose(p,1,1,.01f,x);require(equal(uncorrected,render(e,a,w,h,p)),"nonfinite white");
  }
  choose(p,1,0,.01f,.98f);auto valid=render(e,a,w,h,p);
  p.scanner_white_level=nan;require(equal(valid,render(e,a,w,h,p)),"inactive malformed white affects black");
  choose(p,0,1,.01f,.98f);valid=render(e,a,w,h,p);
  p.scanner_black_level=inf;require(equal(valid,render(e,a,w,h,p)),"inactive malformed black affects white");
  // Production exact memo is truly used; switching reachable/unreachable and
  // back must not return a stale physical density or lose a valid prior grade.
  p=params(stock);p.disable_buffer_memos=0;choose(p,1,1,.01f,.98f);
  auto prev=render(e,a,w,h,p,nullptr,true);
  auto hits=spk_test_print_density_cache_hits(e),misses=spk_test_print_density_cache_misses(e);
  require(equal(prev,render(e,a,w,h,p,nullptr,true))&&spk_test_print_density_cache_hits(e)>hits,"legacy memo was not exercised");
  choose(p,1,1,.60f,.98f);
  auto high=render(e,a,w,h,p,nullptr,true);
  require(range(high)>.21&&spk_test_print_density_cache_misses(e)>misses,"unreachable stale memo");
  hits=spk_test_print_density_cache_hits(e);
  require(equal(high,render(e,a,w,h,p,nullptr,true))&&spk_test_print_density_cache_hits(e)>hits,"unreachable memo did not hit");
  choose(p,1,1,.01f,.98f);require(equal(prev,render(e,a,w,h,p,nullptr,true)),"valid restoration after extreme levels");
#endif
 }
 // Direct slide correction also anchors exposure; ordinary negative scans
 // must ignore these positive-print/slide controls just as before.
 for(auto stock:{Stock{"fujifilm_velvia_100","kodak_2383"},Stock{"kodak_portra_400","kodak_2383"}}){
  auto p=params(stock);p.scan_film=1;
  for(auto flags:{std::array<int,2>{0,0},{1,0},{0,1},{1,1}}){choose(p,flags[0],flags[1],.01f,.98f);save(render(e,a,w,h,p));}
#ifndef LEGACY_PROBE
  choose(p,0,0,.01f,.98f);
  auto orig=render(e,a,w,h,p);auto t=render(e,a,w,h,p,"film_density_cmy");
  choose(p,1,1,.6f,.98f);
  const auto high=render(e,a,w,h,p);require(equal(t,render(e,a,w,h,p,"film_density_cmy")),"direct slide physical density altered without anchor");
  if(std::string(stock[0])=="fujifilm_velvia_100")require(range(high)>.10&&!equal(high,orig),"slide correction failed to retain grade");
  else require(equal(high,orig),"negative direct scan changed");
  std::cout<<stock[0]<<" direct route extreme span="<<range(high)<<" density=byte-identical\n";
#endif
 }
#ifndef LEGACY_PROBE
 // Invalid measured reference, singular/inverted target, and boundary anchor
 // on a controlled numerical input independent of the rendering implementation.
 auto bad=spk::build_color_correction(.5,.5,.01,.98,true,true);require(!bad.active,"equal measured reference");
 bad=spk::build_color_correction(.9,.1,.01,.98,true,true);require(!bad.active,"reverse measured optical reference");
 bad=spk::build_color_correction(NAN,.9,.01,.98,true,true);require(!bad.active,"nonfinite measured optical reference");
 auto rev=spk::build_color_correction(.01,.90,.95,.05,true,true);require(rev.active&&rev.midgray_anchor_available&&rev.m<0,"inverted valid user range");
 auto edge=spk::build_color_correction(.01,.90,.01,.184,true,true);require(edge.midgray_anchor_available,"reachable endpoint");
 // Force real output bands and actual GPU numerical parity, not UI claims.
 auto p=params(stocks[0]);choose(p,1,1,.60f,.98f);
 const auto big=wedge(161,513);auto whole=render(e,big,161,513,p);
 spk_set_band_render_limits(1,161LL*64);spk_set_whole_frame_pixel_limit(161LL*513-1);
 auto n=spk_band_render_bands();auto banded=render(e,big,161,513,p);
 spk_set_whole_frame_pixel_limit(0);spk_set_band_render_limits(0,0);
 auto bands=spk_band_render_bands()-n;require(bands>1,"actual output bands");
 std::cout<<"forced exact bands="<<bands<<" max="<<diff(whole,banded)<<"\n";require(diff(whole,banded)<.0001,"banded output mismatch");
 if(argc==4&&std::string(argv[3])=="gpu"){
   const auto pc=spk_gpu_print_frames(),sc=spk_gpu_scan_frames();p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
   auto gpu=render(e,big,161,513,p);auto prints=spk_gpu_print_frames()-pc,scans=spk_gpu_scan_frames()-sc;
   std::cout<<"actual GPU print="<<prints<<" scan="<<scans<<" max="<<diff(whole,gpu)<<"\n";
   // Existing scan gate intentionally executes the non-linear XYZ level
   // correction on CPU; the eligible spectral print still uses Vulkan.
   require(prints>0&&scans==0&&diff(whole,gpu)<.002,"GPU print / CPU corrected scan parity");
   // An invalid active NaN means no actual map; it must not disable the
   // eligible GPU scan or prevent the usual scene from rendering.
   p.gpu_export=SPK_GPU_EXPORT_OFF;choose(p,0,0,.01f,.98f);
   auto plain=render(e,big,161,513,p);
   choose(p,1,1,std::numeric_limits<float>::quiet_NaN(),.98f);
   p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
   const auto pc2=spk_gpu_print_frames(),sc2=spk_gpu_scan_frames();
   auto invalid=render(e,big,161,513,p);
   const auto prints2=spk_gpu_print_frames()-pc2,scans2=spk_gpu_scan_frames()-sc2;
   std::cout<<"nonfinite fallback actual GPU print="<<prints2<<" scan="<<scans2<<" max="<<diff(plain,invalid)<<"\n";
   require(prints2>0&&scans2>0&&diff(plain,invalid)<.002,"invalid correction fallback GPU parity");
   p.fast_render=1;choose(p,1,1,.6f,.98f);p.gpu_export=SPK_GPU_EXPORT_OFF;
   const auto fastcpu=render(e,big,161,513,p);
   p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
   auto fastrequested=render(e,big,161,513,p);
   std::cout<<"Fast GPU-requested / CPU max="<<diff(fastcpu,fastrequested)<<"\n";
   require(diff(fastcpu,fastrequested)<.005,"Fast requested GPU route parity");
 }
#endif
 require(old.good(),"legacy write");spk_engine_destroy(e);
 std::cout<<"Historical frames="<<historical<<" unreachable physical density tests="<<extreme<<" Fast/Exact="<<fastcases<<"\n";
 return 0;
}catch(const std::exception& e){std::cerr<<"FAIL: "<<e.what()<<"\n";return 1;}

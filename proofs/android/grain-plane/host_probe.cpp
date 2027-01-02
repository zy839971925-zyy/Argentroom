#include "model/grain.h"
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iostream>
#include <limits>
#include <memory>
#include <string>
#include <vector>
#include <sys/resource.h>
using namespace spk;
static uint64_t hash(const float* data,size_t count){
 uint64_t h=1469598103934665603ULL;
 auto* p=reinterpret_cast<const unsigned char*>(data);
 for(size_t i=0;i<count*sizeof(float);i++){h^=p[i];h*=1099511628211ULL;}
 return h;
}
static float density(size_t i){
 return float((i*37)%10007)*.00024f-.04f;
}
static void append(std::ofstream& out,const float* ptr,size_t size){
 out.write(reinterpret_cast<const char*>(ptr),size*sizeof(float));if(!out)std::abort();
}
int main(int argc,char**argv){
 if(argc<3)return 2;
 const std::string cmd=argv[1];
 if(cmd=="parity"){
  std::ofstream f(argv[2],std::ios::binary);
  int cases=0;
  for(bool fast:{false,true})for(int nsub:{1,2,4})for(int variant=0;variant<4;++variant){
   const int w=variant%2?257:65,h=variant%2?113:41,n=w*h;
   std::vector<float> in(size_t(n)*3),out(in.size());
   for(size_t i=0;i<in.size();++i)in[i]=density(i);
   GrainParams p{};p.active=true;p.n_sub_layers=nsub;p.fast_sampler=fast;
   p.seed_offset=variant*37;p.blur=variant<2?0.:.65;
   if(variant==3){p.agx_particle_area_um2=0.;in[0]=-0.0f;in[1]=std::numeric_limits<float>::quiet_NaN();}
   // Distinct and alias output use exactly the same incoming values.
   auto alias=in;
   apply_grain_to_density(in.data(),n,w,h,8.5,p,out.data());
   apply_grain_to_density(alias.data(),n,w,h,8.5,p,alias.data());
   if(std::memcmp(alias.data(),out.data(),out.size()*sizeof(float))!=0)return 10;
   append(f,out.data(),out.size());++cases;
  }
  for(bool fast:{false,true})for(int variant=0;variant<8;++variant){
   int w=variant%2?257:65,h=variant%2?113:41,n=w*h;
   std::vector<float> out(size_t(n)*3);
   std::unique_ptr<float[]> layers(new float[size_t(n)*9]);
   for(size_t i=0;i<size_t(n)*9;++i)layers[i]=.035f+float((i*31)%10007)*.000065f;
   double maxLayers[9]={.6,.7,.8,.5,.6,.65,.7,.5,.6};
   GrainParams p{};p.active=true;p.sublayers_active=true;p.fast_sampler=fast;
   p.seed_offset=variant*49;p.blur=(variant&2)?.65:0.;
   p.blur_dye_clouds_um=(variant&1)?1.:0.;
   const double pitch=(variant&4)?.7:8.5;
   if(variant&4){p.micro_structure[0]=.5;p.micro_structure[1]=90.;}
   if(variant==2||variant==3){p.need_row_begin=5;p.need_row_end=h-5;}
   apply_grain_to_density_layers(layers.get(),n,w,h,maxLayers,pitch,p,out.data(),&layers);
   if(layers)return 11;
   append(f,out.data(),out.size());++cases;
  }
  std::printf("cases=%d exact binary outputs\n",cases);return 0;
 }
 if(cmd=="bench"&&argc==6){
  std::string route=argv[2];int w=std::atoi(argv[3]),h=std::atoi(argv[4]),n=w*h,nsub=std::atoi(argv[5]);
  GrainParams p{};p.active=true;p.seed_offset=21;p.n_sub_layers=nsub;p.blur=.65;
  p.fast_sampler=false;p.blur_dye_clouds_um=1.;
  std::vector<float> image(size_t(n)*3);
  std::unique_ptr<float[]> layers;
  double maxLayers[9]={.6,.7,.8,.5,.6,.65,.7,.5,.6};
  if(route=="layered"){
   layers.reset(new float[size_t(n)*9]);
   for(size_t i=0;i<size_t(n)*9;++i)layers[i]=.035f+float((i*31)%10007)*.000065f;
  }else for(size_t i=0;i<image.size();++i)image[i]=density(i);
  rusage pre{};getrusage(RUSAGE_SELF,&pre);
  const auto before=std::chrono::steady_clock::now();
  if(route=="layered")apply_grain_to_density_layers(layers.get(),n,w,h,maxLayers,8.5,p,image.data(),&layers);
  else apply_grain_to_density(image.data(),n,w,h,8.5,p,image.data());
  const double ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-before).count();
  rusage usage{};getrusage(RUSAGE_SELF,&usage);
  auto cpu=[](const timeval& t){return t.tv_sec*1000.0+t.tv_usec/1000.0;};
  const double cpu_ms=cpu(usage.ru_utime)+cpu(usage.ru_stime)-cpu(pre.ru_utime)-cpu(pre.ru_stime);
  std::printf("%s %dx%d nsub=%d elapsed_ms=%.3f cpu_ms=%.3f peak_rss_kib=%ld hash=%016llx\n",
    route.c_str(),w,h,nsub,ms,cpu_ms,usage.ru_maxrss,(unsigned long long)hash(image.data(),image.size()));
  return 0;
 }
 return 3;
}

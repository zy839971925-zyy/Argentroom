#include "model/grain.h"
#include "model/density_curves.h"
#include "kernels/interp.h"
#include "profiles/profile.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <chrono>
#include <cstdlib>
#include <limits>
#include <memory>
#include <string>
#include <vector>
#include <sys/resource.h>
using namespace spk;
struct Curves {
 int n; bool positive; std::vector<float> axis,layer; double mx[9];
 explicit Curves(const std::string& path){
  Profile f=load_profile_file(path);n=f.n_density_pts;positive=f.is_positive();
  if(f.density_curves_layers.size()!=size_t(n)*9)std::abort();
  axis.resize(size_t(n)*3);normalize_density_curves(f.density_curves.data(),n,axis.data());
  layer=f.density_curves_layers;
  for(int j=0;j<9;++j){bool any=false;double max=-1.0;
   for(int i=0;i<n;++i){float v=layer[i*9+j];if(std::isnan(v))continue;
    if(!any||v>max){max=v;any=true;}
   }mx[j]=any?max:2.2;
  }
 }
};
static void fill_image(std::vector<float>& img,const Curves& c){
 for(size_t i=0;i<img.size();++i){
  const int ch=i%3;const int a=(i*37)%c.n,b=std::min(a+1,c.n-1);
  const float t=(i%11)*.1f;
  img[i]=c.axis[a*3+ch]+t*(c.axis[b*3+ch]-c.axis[a*3+ch]);
  if(i%101==0)img[i]=-.125f;
  if(i%103==0)img[i]=4.25f;
 }
}
static void staged(const Curves& c,const std::vector<float>& img,int w,int h,
                   double pitch,const GrainParams& p,float* out){
 int n=w*h,r0=0,r1=h;
 std::unique_ptr<float[]> layers(new float[size_t(n)*9]);
 if(grain_layers_sample_window(c.mx,w,h,pitch,p,&r0,&r1)){
  std::fill(layers.get(),layers.get()+size_t(r0)*w*9,0.0f);
  std::fill(layers.get()+size_t(r1)*w*9,layers.get()+size_t(h)*w*9,0.0f);
 }
 if(p.need_row_end>=0 && (r0>0||r1<h)){
  interp_density_cmy_layers(img.data()+size_t(r0)*w*3,(r1-r0)*w,c.axis.data(),c.layer.data(),c.n,c.positive,layers.get()+size_t(r0)*w*9);
 }else{
  interp_density_cmy_layers(img.data(),n,c.axis.data(),c.layer.data(),c.n,c.positive,layers.get());
 }
 apply_grain_to_density_layers(layers.get(),n,w,h,c.mx,pitch,p,out,&layers);
 if(layers)std::abort();
}
static bool exact(const std::vector<float>& a,const std::vector<float>& b){
 if(a.size()!=b.size())return false;
 if(std::memcmp(a.data(),b.data(),a.size()*sizeof(float))==0)return true;
 for(size_t i=0;i<a.size();++i)if(std::memcmp(a.data()+i,b.data()+i,4)){
  printf("first mismatch idx=%zu old=%a new=%a\n",i,(double)a[i],(double)b[i]);break;
 }return false;
}
static unsigned long long hash(const float* a,size_t n){
 unsigned long long h=1469598103934665603ULL;
 const auto* bytes=(const unsigned char*)a;
 for(size_t i=0;i<n*sizeof(float);++i){h^=bytes[i];h*=1099511628211ULL;}return h;
}
static int interp_cases(){
 int cases=0;
 for(int n:{0,1,2,5,34})for(int kind=0;kind<4;++kind){
  std::vector<float> a(n),p(n*3);
  for(int j=0;j<n;++j){a[j]=(kind==0?j:(kind==1?j/2:(kind==2?0:j*j)))*.1f;
    for(int c=0;c<3;++c)p[c*n+j]=float((j*37+c*201)%131)*.0092f-.2f;}
  std::vector<float> qs={-INFINITY,INFINITY,-0.0f,0.f,.01f,.1f,.15f,5.f,NAN};
  for(float v:a){qs.push_back(v);qs.push_back(std::nextafter(v,-INFINITY));qs.push_back(std::nextafter(v,INFINITY));}
  for(float x:qs){
   float got[3];interp1d_scalar_triplet(x,a.data(),p.data(),n,got);
   for(int c=0;c<3;++c){
    // n==0 permits null fp and must be neutral; avoid null arithmetic.
    float want=interp1d_scalar(x,a.data(),n?p.data()+c*n:nullptr,n);
    if(std::memcmp(&want,got+c,4)!=0&&!(std::isnan(want)&&std::isnan(got[c]))){
     printf("interp mismatch n%d k%d x%a c%d expected=%a got=%a\n",n,kind,(double)x,c,(double)want,(double)got[c]);return -1;
    }++cases;
   }
  }
 }
 return cases;
}
int main(int argc,char** argv){
 if(argc<3)return 2;
 if(std::string(argv[1])=="parity"){
  const int bracket=interp_cases();if(bracket<0)return 3;
  int cases=0,windows=0;
  for(const auto* name:{"kodak_portra_400.json","fujifilm_velvia_100.json","cinestill_800t.json","kodak_ektar_100.json"}){
   Curves c(std::string(argv[2])+"/"+name);
   for(bool fast:{false,true})for(int kind=0;kind<8;++kind){
    int w=kind&1?257:65,h=kind&1?113:41,n=w*h;
    std::vector<float> img(size_t(n)*3),old(img.size()),out(img.size());fill_image(img,c);
    auto alias=img;GrainParams p{};p.active=true;p.fast_sampler=fast;p.seed_offset=kind*17;
    p.blur=(kind&2)?.65:0.;p.blur_dye_clouds_um=(kind&1)?1.:0.;
    const double pitch=kind&4?.7:8.5;
    if(kind&4){p.micro_structure[0]=.2;p.micro_structure[1]=90.;}
    if(kind==2||kind==3||kind==5){p.need_row_begin=h/3;p.need_row_end=2*h/3;
     int r0,r1;if(grain_layers_sample_window(c.mx,w,h,pitch,p,&r0,&r1))++windows;
    }
    if(kind==7){p.agx_particle_area_um2=0.;img[0]=-0.f;img[1]=NAN;alias=img;}
    staged(c,img,w,h,pitch,p,old.data());
    if(!apply_grain_from_density_curves(img.data(),w,h,c.axis.data(),c.layer.data(),c.n,c.positive,c.mx,pitch,p,out.data()))return 4;
    if(!apply_grain_from_density_curves(alias.data(),w,h,c.axis.data(),c.layer.data(),c.n,c.positive,c.mx,pitch,p,alias.data()))return 5;
    if(!exact(old,out)||!exact(old,alias)){printf("case %s kind%d fast%d failed\n",name,kind,(int)fast);return 6;}
    ++cases;
   }
  }
  printf("PASS %d interpolation results; %d actual stock cases (alias and disjoint); %d windowed\n",bracket,cases,windows);return 0;
 }
 if(std::string(argv[1])=="bench"&&argc==7){
  Curves c(argv[2]);const bool use_new=std::string(argv[3])=="stream";
  int w=atoi(argv[4]),h=atoi(argv[5]),n=w*h;const bool window=atoi(argv[6])!=0;
  std::vector<float> img(size_t(n)*3);fill_image(img,c);
  GrainParams p{};p.active=true;p.seed_offset=21;p.blur=.65;p.blur_dye_clouds_um=1.;
  if(window){p.need_row_begin=h/3;p.need_row_end=2*h/3;}
  rusage pre{};getrusage(RUSAGE_SELF,&pre);
  auto start=std::chrono::steady_clock::now();
  if(use_new){
   if(!apply_grain_from_density_curves(img.data(),w,h,c.axis.data(),c.layer.data(),c.n,c.positive,c.mx,8.5,p,img.data()))return 7;
  }else staged(c,img,w,h,8.5,p,img.data());
  auto elapsed=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();
  rusage u{};getrusage(RUSAGE_SELF,&u);
  auto cpu=[](timeval t){return t.tv_sec*1000.0+t.tv_usec/1000.0;};
  printf("%s %dx%d window=%d wall_ms=%.3f cpu_ms=%.3f rss_kib=%ld hash=%016llx\n",
   use_new?"stream":"staged",w,h,window,elapsed,cpu(u.ru_utime)+cpu(u.ru_stime)-cpu(pre.ru_utime)-cpu(pre.ru_stime),u.ru_maxrss,hash(img.data(),img.size()));return 0;
 }
 return 8;
}

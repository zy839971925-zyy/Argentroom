#include "spektra.h"
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <string>
#include <vector>
int main(int argc,char**argv){
 if(argc!=3)return 2;
 spk_engine* engine=nullptr;
 if(spk_engine_create(argv[1],&engine)!=SPK_OK)return 3;
 constexpr int w=512,h=768;std::vector<float> rgb(size_t(w)*h*3);
 for(int y=0;y<h;++y)for(int x=0;x<w;++x){
  const size_t i=(size_t(y)*w+x)*3;
  const float shadow=((x/45+y/67)&1)?1.0f:.35f;
  rgb[i]=shadow*(.015f+(x%149)*.0063f);
  rgb[i+1]=shadow*(.07f+(y%183)*.0032f);
  rgb[i+2]=shadow*(.014f+((x+y)%147)*.0043f);
  if((x-160)*(x-160)+(y-210)*(y-210)<2500){
   rgb[i]+=9.f;rgb[i+1]+=5.f;rgb[i+2]+=1.2f;
  }
 }
 spk_image input{rgb.data(),w,h,SPK_CS_PROPHOTO};
 std::ofstream out(argv[2],std::ios::binary);
 int total=0;
 struct Case{const char* stock;bool scan; float amount;bool band;bool crop;};
 const Case cases[]={
  {"kodak_portra_400",false,1.f,false,false},
  {"kodak_portra_400",true,.45f,false,false},
  {"fujifilm_velvia_100",true,1.f,false,false},
  {"cinestill_800t",false,1.2f,true,true},
  {"kodak_portra_400",true,1.f,true,false},
  {"fujifilm_velvia_100",true,.45f,true,true},
 };
 for(const auto& c:cases){
  spk_params p;spk_default_params(&p);
  p.film_profile=c.stock;p.print_profile="kodak_portra_endura";p.scan_film=c.scan;
  p.disable_buffer_memos=1;p.grain_active=1;p.grain_sublayers_active=1;
  p.grain_amount=c.amount;p.fast_render=0;p.halation_active=1;p.dir_couplers_active=1;
  p.film_format_mm=30.f;p.glare_active=0;p.print_glare_active=0;
  p.auto_exposure=1;p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
  if(c.crop){p.crop=1;p.crop_center[0]=.45f;p.crop_center[1]=.55f;p.crop_size[0]=.5f;p.crop_size[1]=.7f;}
  spk_set_band_render_limits(c.band?1:INT64_MAX,c.band?int64_t(w)*200:0);
  const uint64_t before=spk_band_render_bands();
  spk_image img{};const auto st=spk_simulate(engine,&input,&p,&img);
  const uint64_t b=spk_band_render_bands()-before;
  if(st!=SPK_OK||!img.data||img.width<1||img.height<1||(c.band&&b<2)||(!c.band&&b)){
   printf("FAIL %s status=%d dims=%dx%d bands=%llu\n",c.stock,st,img.width,img.height,(unsigned long long)b);return 4;
  }
  out.write((const char*)img.data,size_t(img.width)*img.height*3*sizeof(float));if(!out)return 5;
  printf("PASS %s scan%d grain%.2f crop%d dimensions=%dx%d bands=%llu\n",c.stock,int(c.scan),c.amount,int(c.crop),img.width,img.height,(unsigned long long)b);
  spk_image_free(&img);++total;
 }
 spk_set_band_render_limits(0,0);spk_engine_destroy(engine);
 printf("PASS %d full-render cases\n",total);return 0;
}

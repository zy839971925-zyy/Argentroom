// Offline CPU optical-density proof for main-panel gestures. GPL-3.0-or-later.
// Pass the real spektra/ assets directory. All pixels are scene-linear synthetic
// patches; results are neither phone performance nor measured real-film colour.
#include "spektra.h"
#include <array>
#include <algorithm>
#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <stdexcept>
#include <string>
#include <vector>
constexpr int n=144,h=80,k=8;
using Plate=std::array<double,k>;
Plate render(spk_engine* e,spk_image &img,const spk_params& p,bool preview){
    spk_image out{}; auto rc=preview?spk_simulate_preview(e,&img,&p,&out):spk_simulate(e,&img,&p,&out);
    if(rc!=SPK_OK || out.width < k*4 || out.height < 4){if(out.data)spk_image_free(&out);throw std::runtime_error("render failed: "+std::to_string(rc));}
    Plate a{};
    for(int i=0;i<k;i++){std::vector<double> samples;
        for(int y=out.height/3;y<2*out.height/3;y++) for(int x=(8*i+3)*out.width/(8*k);x<(8*i+5)*out.width/(8*k);x++){
            const auto *v=out.data+3*(y*out.width+x);
            const auto l=255*(.2126*v[0]+.7152*v[1]+.0722*v[2]);
            if(!std::isfinite(l))throw std::runtime_error("non-finite pixel");
            samples.push_back(l);
        }
        std::sort(samples.begin(),samples.end());a[i]=samples.at(samples.size()/2);
    }
    spk_image_free(&out);return a;
}
int main(int argc,char **argv) {
    if(argc!=2)return 2;
    Plate scene={.002,.015,.045,.09,.184,.37,.75,1.0};
    std::vector<float> pixels(n*h*3);
    for(int y=0;y<h;y++)for(int x=0;x<n;x++) for(int c=0;c<3;c++)pixels[3*(y*n+x)+c]=float(scene[x*k/n]);
    spk_image in{pixels.data(),n,h,SPK_CS_PROPHOTO};spk_engine* e=nullptr;if(spk_engine_create(argv[1],&e)!=SPK_OK)return 3;
    spk_params p{};spk_default_params(&p);p.film_profile="kodak_portra_400";p.print_profile="kodak_portra_endura";p.auto_exposure=0;
    p.grain_active=0;p.halation_active=0;p.glare_active=0;p.dir_diffusion_size_um=0;
    p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;p.rgb_to_raw_method=SPK_RGB2RAW_HANATOS2025;
    const auto start=std::chrono::steady_clock::now();
    std::puts("path,control,setting,dark2,shadow15,shadow45,shadow90,grey184,light370,light750,white1000");
    int failures=0;
    for(int path=0;path<3;path++) {p.preview_max_size=path==0?96:n;
      const char* mode=path==0?"draft":path==1?"settle":"export";
      const Plate neutral=render(e,in,p,path!=2);
      for(int control=0;control<2;control++){
        std::vector<Plate> rows;
        for(int x:{0,10,50,100,-100}){
          p.camera_tone_shadows=control==0?(float)x:0; p.camera_tone_highlights=control==1?(float)x:0;
          Plate a=render(e,in,p,path!=2);
          std::printf("%s,%s,%d",mode,control==0?"shadows":"highlights",x);
          for(int i=0;i<k;i++){a[i]-=neutral[i];std::printf(",%.3f",a[i]);}std::puts("");rows.push_back(a);
        }
        const size_t relevant=control==0?2:6;
        if(rows[2][relevant]<3.0 || rows[3][relevant]<=rows[2][relevant] || rows[4][relevant]>=-3.0 ||
           std::abs(rows[2][control==0?6:2])>1.5 || std::abs(rows[2][4])>1.5) failures++;
        p.camera_tone_shadows=0;p.camera_tone_highlights=0;
      }
    }
    std::fprintf(stderr,"plate=%dx%d hostCPU gross=%.3fs failed_conditions=%d\n",n,h,
      std::chrono::duration<double>(std::chrono::steady_clock::now()-start).count(),failures);
    spk_engine_destroy(e);return failures?1:0;
}

#include "raw_decoder.h"
#include "raw_preview.h"
#include "spektra.h"
#include <fcntl.h>
#include <unistd.h>
#include <vector>
#include <iostream>
#include <fstream>
#include <string>
#include <cmath>
#include <algorithm>
using namespace argentroom;
int main(int argc,char**argv){
 if(argc!=4)return 1; const std::string dir=argv[3];
 int fd=open(argv[1],O_RDONLY);if(fd<0)return 2;
 auto prev=extractEmbeddedPreview(fd,512);
 std::cout<<"preview "<<prev.status<<" dims "<<prev.width<<"x"<<prev.height<<" flip "<<prev.flip<<" bytes "<<prev.jpeg.size()<<"\n";
 if(prev.status!=SFRAW_PREVIEW_OK)return 3;
 std::ofstream(dir+"/embedded.jpg",std::ios::binary).write(reinterpret_cast<char*>(prev.jpeg.data()),prev.jpeg.size());
 DecodeOptions options; options.halfSize=true; options.maxLongEdge=1024; options.areaPreview=true;
 auto decoded=decodeFromFd(fd,options);close(fd);
 if(!decoded.ok){std::cerr<<decoded.error<<"\n";return 4;}
 int w=decoded.width,h=decoded.height;
 std::cout<<"decoded "<<w<<"x"<<h<<"\n";
 int s=(std::max(w,h)+255)/256, sw=w/s,sh=h/s;
 std::vector<float> small(sw*sh*3);
 for(int y=0;y<sh;y++)for(int x=0;x<sw;x++)for(int c=0;c<3;c++){
   float sum=0;for(int i=0;i<s;i++)for(int j=0;j<s;j++)sum+=decoded.rgb[((y*s+i)*w+x*s+j)*3+c];
   small[(y*sw+x)*3+c]=sum/(s*s);
 }
 std::ofstream(dir+"/source-"+std::to_string(sw)+"x"+std::to_string(sh)+".f32",std::ios::binary).write(reinterpret_cast<char*>(small.data()),small.size()*4);
 spk_image source{decoded.rgb.data(),w,h,SPK_CS_PROPHOTO}, proxy{small.data(),sw,sh,SPK_CS_PROPHOTO};
 spk_engine* engine=nullptr;if(spk_engine_create(argv[2],&engine)!=SPK_OK)return 5;
 for(int mode=0; mode<3; mode++){
   spk_params p{};p.film_profile=mode==0?"fujifilm_velvia_100":"kodak_portra_400";p.print_profile="kodak_portra_endura";spk_default_params(&p);
   p.scan_film=mode==0; p.grain_active=0; p.fast_render=0;p.disable_buffer_memos=1;
   p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
   if(mode>0){p.print_exposure_compensation=mode==1;p.normalize_print_exposure=mode==1;}
   double ev=0; auto status=spk_meter_exposure_ev(engine,&source,&p,&ev); if(status!=SPK_OK)return 6;
   p.auto_exposure_method="adaptive_matrix";p.auto_exposure_locked=1;p.auto_exposure_lock_ev=ev;
   std::cout<<"mode "<<mode<<" locked meter "<<ev<<"\n";
   for(float d : {0.f,3.f,1.5f,.75f,.375f,.5625f,.65625f,1.125f,1.3125f,1.21875f,2.25f,2.625f,2.8125f,2.90625f}){
     p.exposure_compensation_ev=d;
     spk_image out{};if(spk_simulate(engine,&proxy,&p,&out)!=SPK_OK){std::cerr<<spk_last_error_message()<<"\n";return 7;}
     auto filename=dir+"/mode"+std::to_string(mode)+"_"+std::to_string(d)+"_"+std::to_string(out.width)+"x"+std::to_string(out.height)+".f32";
     std::ofstream(filename,std::ios::binary).write(reinterpret_cast<char*>(out.data),out.width*out.height*12);spk_image_free(&out);
   }
 }
 spk_engine_destroy(engine);
}

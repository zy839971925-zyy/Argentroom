#include "spektra.h"
#include <chrono>
#include <iostream>
#include <fstream>
#include <vector>
#include <string>
int main(int argc,char**argv){
 // assets width height raw.f32 jpeg.f32 prefix
 if(argc!=7)return 2;
 int w=std::stoi(argv[2]),h=std::stoi(argv[3]);
 auto load=[&](const char* path){std::vector<float> d(size_t(w)*h*3);std::ifstream f(path,std::ios::binary);if(!f.read((char*)d.data(),d.size()*sizeof(float)))throw std::runtime_error("short source");return d;};
 auto raw=load(argv[4]),jpeg=load(argv[5]);spk_engine* engine=nullptr;
 if(spk_engine_create(argv[1],&engine)!=SPK_OK)return 3;
 for(int film=0;film<2;film++)for(int ae=0;ae<2;ae++){
   spk_params p;spk_default_params(&p);
   p.film_profile=film?"kodak_portra_400":"fujifilm_velvia_100";
   p.print_profile="kodak_portra_endura";p.scan_film=film?0:1;
   p.auto_exposure=ae;
   p.auto_exposure_method="center_weighted";
   p.exposure_compensation_ev=0;
   p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
   p.grain_active=p.glare_active=p.print_glare_active=p.halation_active=0;
   p.gpu_export=SPK_GPU_EXPORT_OFF;p.allow_gpu_scan=0;p.fast_render=0;p.disable_buffer_memos=1;
   for(int rep=0;rep<3;rep++)for(int i=0;i<2;i++){
      bool is_raw=(i+rep)%2==0;auto& data=is_raw?raw:jpeg;spk_image in{data.data(),w,h,SPK_CS_PROPHOTO},out{};
      double ev=0.0;if(spk_meter_exposure_ev(engine,&in,&p,&ev)!=SPK_OK)return 5;
      auto begin=std::chrono::steady_clock::now();if(spk_simulate(engine,&in,&p,&out)!=SPK_OK)return 6;
      auto dur=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-begin).count();
      char stages[1900]{};spk_stage_timings(stages,sizeof stages);
      std::string label=is_raw?"RAW":"JPEG";
      std::cout<<"PAIR stock="<<p.film_profile<<" ae="<<ae<<" source="<<label<<" repeat="<<rep<<" ev="<<ev<<" renderMs="<<dur<<" "<<stages<<"\n";
      if(rep==2){
        std::ofstream file(std::string(argv[6])+"-"+p.film_profile+"-"+std::to_string(ae)+"-"+label+".f32",std::ios::binary);
        file.write((char*)out.data,size_t(out.width)*out.height*3*sizeof(float));if(!file)return 7;
      }
      spk_image_free(&out);
   }
 }
 spk_engine_destroy(engine);return 0;
}

#include "raw_decoder.h"
#include <fcntl.h>
#include <unistd.h>
#include <chrono>
#include <fstream>
#include <iostream>
int main(int argc,char**argv){
 if(argc!=3)return 2;
 const int fd=open(argv[1],O_RDONLY);if(fd<0)return 3;
 argentroom::DecodeOptions p; p.admittedBytes=2ull*1024*1024*1024;
 auto begin=std::chrono::steady_clock::now();
 auto r=argentroom::decodeFromFd(fd,p);close(fd);
 const auto ms=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-begin).count();
 if(!r.ok){std::cerr<<r.status<<" "<<r.error<<"\n";return 4;}
 std::ofstream out(argv[2],std::ios::binary);
 out.write(reinterpret_cast<const char*>(r.rgb.data()),r.rgb.size()*sizeof(float));
 std::cout<<"{\"width\":"<<r.width<<",\"height\":"<<r.height<<",\"decode_ms\":"<<ms<<",\"rgb\":\""<<r.colorSpace<<"\"}\n";
 return out?0:5;
}

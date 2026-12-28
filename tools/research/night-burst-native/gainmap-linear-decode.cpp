// SPDX-License-Identifier: GPL-3.0-or-later
#include "raw_decoder.h"
#include <fcntl.h>
#include <unistd.h>
#include <cstdio>
#include <fstream>
#include <iostream>
int main(int argc,char** argv){
    if(argc!=3)return 2;
    int fd=open(argv[1],O_RDONLY);FILE* scratch=tmpfile();if(fd<0||!scratch)return 3;
    argentroom::DecodeOptions p;p.inputScratchFd=fileno(scratch);p.admittedBytes=1ull<<30;
    auto r=argentroom::decodeFromFd(fd,p);close(fd);fclose(scratch);
    if(!r.ok){std::cerr<<r.status<<" "<<r.error<<"\n";return 4;}
    std::cout<<"real default full LibRaw "<<r.width<<"x"<<r.height<<" "<<r.rgb.size()<<" float32 ProPhoto\n";
    std::ofstream o(argv[2],std::ios::binary);o.write(reinterpret_cast<const char*>(r.rgb.data()),r.rgb.size()*sizeof(float));
    return o.good()?0:5;
}

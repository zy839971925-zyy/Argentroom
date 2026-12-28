// SPDX-License-Identifier: GPL-3.0-or-later
#include "night_raw_fusion.h"
#include <fcntl.h>
#include <unistd.h>
#include <cstdio>
#include <fstream>
#include <algorithm>
#include <iostream>
int main(int argc,char**v){
 if(argc!=8)return 2;
 argentroom::night::MosaicRequest p;p.width=std::stoi(v[3]);p.height=std::stoi(v[4]);
 const std::string cfa=v[5];if(cfa.size()!=4)return 2;for(int i=0;i<4;i++)p.cfa[i]=cfa[i]-'0';
 int in=open(v[1],O_RDONLY);FILE* snapshot=tmpfile();FILE* out=tmpfile();if(in<0||!out||!snapshot)return 3;
 argentroom::DecodeOptions o;o.inputScratchFd=fileno(snapshot);o.admittedBytes=512ull<<20;
 auto result=argentroom::night::unpackMosaicFromFd(in,fileno(out),p,o);close(in);fclose(snapshot);
 if(!result.ok){std::cerr<<v[6]<<" actual production mosaic rejected: "<<result.error<<"\n";fclose(out);return 4;}
 rewind(out);std::ifstream expected(v[2],std::ios::binary);uint8_t a[65536],b[65536];uint64_t count=0;
 while(size_t n=fread(a,1,sizeof(a),out)){expected.read(reinterpret_cast<char*>(b),n);
    if(size_t(expected.gcount())!=n||!std::equal(a,a+n,b))return 5;count+=n;}
 fclose(out);if(expected.peek()!=EOF||count!=uint64_t(p.width)*p.height*2)return 6;
 std::cout<<v[6]<<" actual production raw-store exact "<<count<<" bytes\n";
 return 0;
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Host-only exact real sensor and gain-opcode proof.
#include "night_raw_fusion.h"
#include <fcntl.h>
#include <unistd.h>
#include <cstdio>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <memory>
#include <sys/resource.h>
using namespace argentroom;
struct File {FILE* f=tmpfile();~File(){if(f)fclose(f);}int fd(){return fileno(f);}};
int main(int argc,char**argv){
 if(argc!=5)return 2;
 std::ifstream config(argv[1]);night::FusionRequest p;size_t count;
 config>>p.mosaic.width>>p.mosaic.height>>count>>p.reference;
 for(int& c:p.mosaic.cfa) config>>c;
 for(float& b:p.black)config>>b;config>>p.white;
 for(int i=0;i<3;i++)config>>p.slope[i]>>p.offset[i];
 p.bandCells=std::stoi(argv[3]);p.admittedBytes=512ull<<20;
 std::atomic<bool> flag{false};p.cancelFlag=&flag;
 if(std::string(argv[4])=="budget")p.admittedBytes=1;
 if(std::string(argv[4])=="cancel")flag=true;
 std::vector<std::unique_ptr<File>> owner;std::vector<int> fds;
 for(size_t i=0;i<count;i++){
   std::string path,reference,opcode;config>>std::quoted(path)>>std::quoted(reference)>>std::quoted(opcode);
   if(opcode!="-"){
       std::ifstream map(opcode,std::ios::binary);
       p.gainOpcodes.emplace_back(std::istreambuf_iterator<char>(map),std::istreambuf_iterator<char>());
       if(p.gainOpcodes.back().empty())return 7;
   }
   auto out=std::make_unique<File>();File scratch;int in=open(path.c_str(),O_RDONLY);
   DecodeOptions o;o.inputScratchFd=scratch.fd();o.admittedBytes=512ull<<20;
   auto r=night::unpackMosaicFromFd(in,out->fd(),p.mosaic,o);close(in);
   if(!r.ok){std::cerr<<"unpack "<<r.error<<"\n";return 3;}
   std::ifstream expected(reference,std::ios::binary);rewind(out->f);
   uint8_t a[65536],b[65536];size_t n;
   while((n=fread(a,1,sizeof(a),out->f))>0){expected.read(reinterpret_cast<char*>(b),n);if(size_t(expected.gcount())!=n||!std::equal(a,a+n,b)){std::cerr<<"stored codes differ\n";return 4;}}
   if(expected.peek()!=EOF)return 4;
   fds.push_back(out->fd());owner.emplace_back(std::move(out));
   std::cout<<"unpack exact "<<i<<"\n";
 }
 File output;auto r=night::fuseMosaics(fds,output.fd(),p);
 auto len=lseek(output.fd(),0,SEEK_END);
 std::cout<<r.ok<<" "<<r.error<<" supported "<<r.supportedCells<<"/"<<r.totalCells<<" size "<<len<<"\n";
 for(auto& s:r.shiftCells)std::cout<<"shift "<<s[0]<<","<<s[1]<<"\n";
 struct rusage us{};getrusage(RUSAGE_SELF,&us);std::cout<<"rss KiB "<<us.ru_maxrss<<"\n";
 if(!r.ok)return len==0?1:5;
 std::ofstream dest(argv[2],std::ios::binary);rewind(output.f);char b[65536];size_t n;while((n=fread(b,1,sizeof(b),output.f))>0)dest.write(b,n);
 return dest.good()?0:6;
}

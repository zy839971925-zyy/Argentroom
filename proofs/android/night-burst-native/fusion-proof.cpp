// SPDX-License-Identifier: GPL-3.0-or-later
#include "night_raw_fusion.h"
#include <algorithm>
#include <cassert>
#include <cstdio>
#include <iostream>
#include <memory>
#include <thread>
#include <vector>
#include <unistd.h>
#include <sys/stat.h>
using argentroom::night::FusionRequest;
using argentroom::night::fuseMosaics;
struct File{
    FILE* file=tmpfile();
    File(){assert(file);}
    ~File(){fclose(file);}
    int fd()const{return fileno(file);}
    long bytes()const{struct stat s{};assert(fstat(fd(),&s)==0);return s.st_size;}
};
static void fill(File& f,int w,int h,int index,bool saturated){
    std::vector<uint16_t> row(w);
    for(int y=0;y<h;y++){
        for(int x=0;x<w;x++){
            unsigned hash=unsigned(x/2)*2654435761u^unsigned(y/2)*374761393u;
            uint16_t base=uint16_t(150+(hash>>22)%160);
            int noise=int((unsigned(x)*17+unsigned(y)*32+index*23)%7)-3;
            int phase=(y%2)*2+x%2;
            row[x]=saturated?1023:uint16_t(base+phase*6+noise);
            // In both companions the actual bright moving region replaces a
            // stationary point; same four-phase weight must reject it.
            if(index&&x>=w/2-32&&x<w/2+32&&y>=h/2-32&&y<h/2+32)row[x]=730+phase*2;
            // A physically clipped reference must remain exact.
            if(x>=12&&x<20&&y>=12&&y<20)row[x]=1023;
        }
        assert(fwrite(row.data(),2,w,f.file)==size_t(w));
    }
    assert(fflush(f.file)==0);
}
int main(){
    FusionRequest p;p.mosaic={256,256,{2,1,1,0}};
    p.black={63.75f,63.5f,63.5f,63.75f};p.white=1023;
    p.slope={.0001f,.0001f,.0001f};p.offset={.000002f,.000002f,.000002f};
    p.reference=0;p.bandCells=17;p.admittedBytes=128ull<<20;
    File a,b,c,output;fill(a,256,256,0,false);fill(b,256,256,1,false);fill(c,256,256,2,false);
    std::vector<int> inputs{a.fd(),b.fd(),c.fd()};
    auto r=fuseMosaics(inputs,output.fd(),p);
    assert(r.ok&&r.supportedCells>0&&output.bytes()==256*256*2);
    std::vector<uint16_t> original(256*256),fused(256*256);
    assert(pread(a.fd(),original.data(),original.size()*2,0)==ssize_t(original.size()*2));
    assert(pread(output.fd(),fused.data(),fused.size()*2,0)==ssize_t(fused.size()*2));
    for(int y=106;y<150;y++)for(int x=106;x<150;x++)assert(original[y*256+x]==fused[y*256+x]);
    for(int y=12;y<20;y++)for(int x=12;x<20;x++)assert(original[y*256+x]==fused[y*256+x]);
    assert(std::count_if(fused.begin(),fused.end(),[](auto code){return code>1023;})==0);
    File alt;p.bandCells=64;
    assert(fuseMosaics(inputs,alt.fd(),p).ok);
    std::vector<uint16_t> two(fused.size());assert(pread(alt.fd(),two.data(),two.size()*2,0)==ssize_t(two.size()*2));assert(two==fused);
    std::cout<<"motion centre, saturated reference and band parity exact\n";
    File empty; auto check=[&](FusionRequest v,std::vector<int> fds,int target){
        auto result=fuseMosaics(fds,target,v);assert(!result.ok);
    };
    auto invalid=p;invalid.admittedBytes=1;check(invalid,inputs,empty.fd());
    invalid=p;invalid.mosaic.cfa={0,2,1,1};check(invalid,inputs,empty.fd());
    invalid=p;invalid.white=63.2f;check(invalid,inputs,empty.fd());
    invalid=p;invalid.offset[0]=0;check(invalid,inputs,empty.fd());
    check(p,{a.fd(),a.fd(),c.fd()},empty.fd());
    check(p,inputs,a.fd());assert(a.bytes()==256*256*2);
    File shortInput;ftruncate(shortInput.fd(),256*256*2-1);
    check(p,{a.fd(),shortInput.fd(),c.fd()},empty.fd());
    std::atomic<bool> cancelled{true};p.cancelFlag=&cancelled;
    check(p,inputs,empty.fd());assert(empty.bytes()==0);
    cancelled=false;
    File s0,s1,s2;fill(s0,256,256,0,true);fill(s1,256,256,1,true);fill(s2,256,256,2,true);
    check(p,{s0.fd(),s1.fd(),s2.fd()},empty.fd());assert(empty.bytes()==0);
    std::cout<<"bad admission, alias, truncated scratch, cancelled and unsupported all-saturated burst: no output\n";
    p.mosaic.width=2048;p.mosaic.height=1536;p.bandCells=4;
    File big0,big1,big2,tmp;fill(big0,2048,1536,0,false);fill(big1,2048,1536,1,false);fill(big2,2048,1536,2,false);
    std::atomic<bool> done{false};
    std::thread stop([&]{
        while(!done.load()&&tmp.bytes()==0)std::this_thread::yield();
        if(!done.load())cancelled=true;
    });
    auto interrupted=fuseMosaics({big0.fd(),big1.fd(),big2.fd()},tmp.fd(),p);
    done=true;stop.join();
    assert(cancelled&& !interrupted.ok && tmp.bytes()==0);
    std::cout<<"cancellation during actual row writes truncates partial output\n";
}

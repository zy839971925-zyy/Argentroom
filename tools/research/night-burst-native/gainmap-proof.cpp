// SPDX-License-Identifier: GPL-3.0-or-later
#include "night_raw_fusion.h"
#include "night_gain_map.h"
#include <cassert>
#include <cstdio>
#include <iostream>
#include <memory>
#include <random>
#include <sys/stat.h>
#include <unistd.h>

using namespace argentroom::night;
namespace gm=gainmap;
using Bytes=std::vector<uint8_t>;
struct File{
    FILE* f=tmpfile();
    File(){assert(f);}
    ~File(){fclose(f);}
    int fd()const{return fileno(f);}
    long bytes()const{struct stat s{};assert(fstat(fd(),&s)==0);return s.st_size;}
};
static void u32(Bytes& b,uint32_t x){for(int i=3;i>=0;i--)b.push_back(uint8_t(x>>(i*8)));}
static void f32(Bytes& b,float value){uint32_t x;std::memcpy(&x,&value,4);u32(b,x);}
static void d64(Bytes& b,double value){uint64_t x;std::memcpy(&x,&value,8);u32(b,uint32_t(x>>32));u32(b,uint32_t(x));}
static Bytes map(int w,int h,int frame){
    Bytes b;u32(b,4);
    for(int c=0;c<4;c++){
        const int rows=13,cols=17;
        for(auto v:{9,0x01030000,0,76+rows*cols*4,c/2,c%2,h-1,w-1,0,1,2,2,rows,cols})u32(b,v);
        for(double v:{1./rows,1./cols,0.,0.})d64(b,v);
        u32(b,1);
        for(int y=0;y<rows;y++)for(int x=0;x<cols;x++)
            f32(b,1.2f+.09f*c+.025f*frame+.60f*y/(rows-1)+.75f*x/(cols-1)+.1f*frame*x/(cols-1));
    }
    return b;
}
static float scene(int y,int x,int phase){
    // deterministic textured scene with low-frequency structure. The same
    // scene is sampled in each source's own gain field and shifted coords.
    unsigned v=unsigned(x)*2654435761u^unsigned(y)*374761393u;
    const float texture=float((v>>23)&127)/127.f*.22f;
    return .18f+texture+.01f*phase+.035f*std::sin(.08f*y)+.03f*std::cos(.094f*x);
}
static void fill(File& f,const gm::Map& g,const FusionRequest& p,int n,int dy,int dx){
    const int w=p.mosaic.width,h=p.mosaic.height;
    const float scale=p.white-*std::max_element(p.black.begin(),p.black.end());
    std::vector<uint16_t> row(w);
    for(int y=0;y<h;y++){
        for(int x=0;x<w;x++){
            const int c=(y%2)*2+x%2,yy=y/2,xx=x/2;
            float signal=scene(yy+dy,xx+dx,c);
            if(n>0&&yy+dy>=95&&yy+dy<132&&xx+dx>=95&&xx+dx<132&&c==1)signal+=.40f;
            if(yy+dy>=30&&yy+dy<36&&xx+dx>=30&&xx+dx<36&&c==0)signal=1.04f; // stage2 clip only
            if(n==1&&yy+dy==50&&xx+dx==60&&c==2)signal=1.08f;
            const int noise=int((unsigned(y)*31+unsigned(x)*17+n*17)%5)-2;
            const float code=p.black[c]+scale*signal/g.at(yy,xx,c);
            row[x]=uint16_t(std::clamp(int(std::nearbyint(code))+noise,0,int(p.white)));
        }
        assert(fwrite(row.data(),2,w,f.f)==size_t(w));
    }
    assert(fflush(f.f)==0);
}
static std::vector<uint16_t> raw(File& f,int n){
    std::vector<uint16_t> out(n);assert(pread(f.fd(),out.data(),out.size()*2,0)==ssize_t(out.size()*2));return out;
}
static bool reject(const Bytes& bytes,int w,int h){
    try{(void)gm::parse(bytes,w,h);return false;}catch(const std::exception&){return true;}
}
int main(){
    constexpr int w=512,h=480;
    FusionRequest p;p.mosaic={w,h,{2,1,1,0}};p.black={63.4f,64.f,62.8f,65.f};
    p.white=1023;p.slope={.0001f,.0001f,.0001f};p.offset={.000002f,.000002f,.000002f};
    p.reference=0;p.bandCells=17;p.admittedBytes=160ull<<20;
    p.gainOpcodes={map(w,h,0),map(w,h,1),map(w,h,2)};
    auto g0=gm::parse(p.gainOpcodes[0],w,h),g1=gm::parse(p.gainOpcodes[1],w,h),g2=gm::parse(p.gainOpcodes[2],w,h);
    assert(g0.sameGeometry(g1)&&g1.sameGeometry(g2));g0.prepare();g1.prepare();g2.prepare();
    // Edge pixels outside specified opcode area remain gain 1, unlike an
    // invalid full-plane extrapolation.
    assert(g0.at(h/2-1,w/2-1,3)==1.f);
    assert(g0.at(60,90,0)>1.2f&&g0.at(60,90,3)>g0.at(60,90,0));
    File a,b,c,out,alternate;fill(a,g0,p,0,0,0);fill(b,g1,p,1,2,-3);fill(c,g2,p,2,-2,1);
    const auto samples=raw(a,w*h);
    std::vector<int> inputs{a.fd(),b.fd(),c.fd()};
    auto fused=fuseMosaics(inputs,out.fd(),p);
    std::cout<<"synthetic aligned: "<<fused.ok<<" "<<fused.error<<" support "<<fused.supportedCells<<"/"<<fused.totalCells<<"\n";
    for(const auto& s:fused.shiftCells)std::cout<<"shift "<<s[0]<<","<<s[1]<<"\n";
    assert((fused.ok&&fused.shiftCells==std::vector<std::array<int,2>>({{0,0},{2,-3},{-2,1}})));
    auto result=raw(out,w*h);
    for(int y=204;y<248;y++)for(int x=204;x<248;x++)assert(result[y*w+x]==samples[y*w+x]);
    for(int y=60;y<72;y++)for(int x=60;x<72;x++)assert(result[y*w+x]==samples[y*w+x]);
    const float scale=p.white-*std::max_element(p.black.begin(),p.black.end());
    double oldErr=0,newErr=0;
    int maxError=0;size_t count=0;
    for(int y=300;y<430;y++)for(int x=100;x<350;x++){
        int phase=(y%2)*2+x%2;
        const float ideal=p.black[phase]+scale*scene(y/2,x/2,phase)/g0.at(y/2,x/2,phase);
        auto e0=double(samples[y*w+x])-ideal,e1=double(result[y*w+x])-ideal;
        oldErr+=e0*e0;newErr+=e1*e1;maxError=std::max(maxError,int(std::ceil(std::abs(e1))));count++;
    }
    std::cout<<"synthetic static rms reference "<<std::sqrt(oldErr/count)<<" fused "<<std::sqrt(newErr/count)<<" DN; max "<<maxError<<"\n";
    assert(newErr<oldErr&&maxError<=4);
    p.bandCells=64;assert(fuseMosaics(inputs,alternate.fd(),p).ok);assert(raw(alternate,w*h)==result);
    std::cout<<"native phase positions, Stage2 clip protection, moving green, static reference-domain gain transport and band parity passed\n";
    // Android DngCreator uses FLAG_OPTIONAL=1, with identical gain
    // positions/values. A semantic flag mismatch is not same calibration.
    auto optional=[](Bytes b){size_t at=4;for(int i=0;i<4;i++){
        uint32_t n=(uint32_t(b[at+12])<<24)|(uint32_t(b[at+13])<<16)|
            (uint32_t(b[at+14])<<8)|b[at+15];b[at+11]=1;at+=16+n;
    }assert(at==b.size());return b;};
    auto option=p;for(auto& b:option.gainOpcodes)b=optional(b);
    auto om=gm::parse(option.gainOpcodes[0],w,h);om.prepare();
    assert(!g0.sameGeometry(om)&&om.at(20,30,2)==g0.at(20,30,2));
    File opt;assert(fuseMosaics(inputs,opt.fd(),option).ok&&raw(opt,w*h)==result);
    for(auto [rows,cols]:{std::pair<int,int>{1,1},{1,7},{5,1}}){
        Bytes single;u32(single,4);
        for(int c=0;c<4;c++){
            for(int n:{9,0x01030000,1,76+4*rows*cols,c/2,c%2,h,w,0,1,2,2,rows,cols})u32(single,n);
            for(double n:{1./std::max(1,rows-1),1./std::max(1,cols-1),0.,0.})d64(single,n);
            u32(single,1);for(int k=0;k<rows*cols;k++)f32(single,1.25f);
        }
        auto sm=gm::parse(single,w,h);sm.prepare();
        for(int y:{0,17,h/2-1})for(int x:{0,31,w/2-1})for(int c=0;c<4;c++)assert(sm.at(y,x,c)==1.25f);
    }
    std::cout<<"AOSP optional flag output byte parity and 1x1/1x7/5x1 grids passed\n";
    const auto& blob=p.gainOpcodes[0];
    for(size_t n=0;n<blob.size();n++)assert(reject(Bytes(blob.begin(),blob.begin()+n),w,h));
    for(size_t at:{size_t(7),size_t(11),size_t(15),size_t(33),size_t(43),size_t(55),size_t(60),size_t(94)}){
        auto bad=blob;bad[at]=255;assert(reject(bad,w,h));
    }
    auto trailing=blob;trailing.push_back(0);assert(reject(trailing,w,h));
    size_t invalid=0,accepted=0;
    std::mt19937 rng(741281);
    for(int n=0;n<3000;n++){
        auto sample=blob;sample[rng()%sample.size()]^=uint8_t(1u<<(rng()%8));
        if(reject(sample,w,h))invalid++;
        else{
            auto view=gm::parse(sample,w,h);view.prepare();
            for(int c=0;c<4;c++)assert(std::isfinite(view.at(23,65,c)));
            accepted++;
        }
    }
    File empty;
    auto wrong=p;wrong.gainOpcodes.pop_back();assert(!fuseMosaics(inputs,empty.fd(),wrong).ok&&empty.bytes()==0);
    wrong=p;wrong.admittedBytes=1;assert(!fuseMosaics(inputs,empty.fd(),wrong).ok&&empty.bytes()==0);
    std::cout<<"all "<<blob.size()<<" truncations rejected; "<<invalid<<" invalid and "<<accepted<<" valid bounded mutations; memory/partial gain rejection\n";
}

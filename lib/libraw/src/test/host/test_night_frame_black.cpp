// SPDX-License-Identifier: GPL-3.0-or-later
// A bounded test of per-frame input calibration, not synthetic device capability.
#include "night_raw_fusion.h"
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <iostream>
#include <limits>
#include <unistd.h>
#include <sys/stat.h>
using namespace argentroom::night;
struct File{
    FILE* f=tmpfile();
    File(){assert(f);}
    ~File(){fclose(f);}
    int fd()const{return fileno(f);}
    size_t size()const{struct stat s{};assert(fstat(fd(),&s)==0);return size_t(s.st_size);}
};
constexpr int W=320,H=258;
static std::vector<uint16_t> fill(File& f,std::array<int,4> bias, int white=1023, int base=280) {
    std::vector<uint16_t> p(size_t(W)*H);
    for(int y=0;y<H;y++)for(int x=0;x<W;x++){
        const unsigned hash=unsigned(x/2)*2654435761u^unsigned(y/2)*374761393u;
        const int phase=x%2+2*(y%2);
        uint16_t v=uint16_t(base+(hash>>22)%110+3*phase);
        if(x>=96&&x<224&&y>=64&&y<192)v=uint16_t(base+40+3*phase);
        if(x>=20&&x<24&&y>=20&&y<24)v=uint16_t(white);
        // Explicit clipping cannot expand beyond the actual native code range.
        p[size_t(y)*W+x]=std::clamp(int(v)+bias[phase],0,white);
    }
    assert(fwrite(p.data(),sizeof(uint16_t),p.size(),f.f)==p.size());
    assert(fflush(f.f)==0);return p;
}
static void fillConstant(File& f,std::array<uint16_t,4> value){
    std::vector<uint16_t> p(size_t(W)*H);
    for(int y=0;y<H;y++)for(int x=0;x<W;x++)p[size_t(y)*W+x]=value[x%2+2*(y%2)];
    assert(fwrite(p.data(),2,p.size(),f.f)==p.size()&&fflush(f.f)==0);
}
static std::vector<uint16_t> read(File& f) {
    std::vector<uint16_t> p(size_t(W)*H);assert(f.size()==p.size()*2);
    assert(pread(f.fd(),p.data(),p.size()*2,0)==ssize_t(p.size()*2));return p;
}
int main(){
    FusionRequest p;p.mosaic={W,H,{0,1,1,2}};p.black={63,64,65,66};p.white=1023;
    p.slope={.0001f,.0001f,.0001f};p.offset={.000002f,.000002f,.000002f};
    p.reference=0;p.bandCells=17;p.admittedBytes=128ull<<20;
    File a,b,c,ordinary,calibrated,alt,equal_a,equal_b,equal_c,equal_old,equal_new;
    const auto original=fill(a,{0,0,0,0});fill(b,{1,0,-1,1});fill(c,{1,-1,0,1});
    std::vector<int> inputs{a.fd(),b.fd(),c.fd()};
    auto old=fuseMosaics(inputs,ordinary.fd(),p);assert(old.ok);
    const auto uncorrected=read(ordinary);
    assert(uncorrected!=original);
    p.frameBlack={p.black,{64,64,64,67},{64,63,65,67}};
    auto result=fuseMosaics(inputs,calibrated.fd(),p);
    assert(result.ok&&result.supportedCells==old.supportedCells);
    for(auto s:result.shiftCells)assert(s[0]==0&&s[1]==0);
    const auto corrected=read(calibrated);
    // Different CFA phases have different signed offsets (within one code). Their
    // black-corrected normalized scene differs from reference by <0.35DN; all
    // output codes round to the reference. Reusing reference black would
    // round the supported cells one code higher. Clipped cells stay exact.
    assert(corrected==original);
    auto p64=p;p64.bandCells=64;assert(fuseMosaics(inputs,alt.fd(),p64).ok);
    assert(read(alt)==corrected);
    std::cout<<"one-code dynamic black: "<<corrected.size()<<" independently known output codes exact; uncorrected differs; 17/64 bands identical\n";
    fill(equal_a,{0,0,0,0});fill(equal_b,{0,0,0,0});fill(equal_c,{0,0,0,0});
    std::vector<int> exact{equal_a.fd(),equal_b.fd(),equal_c.fd()};
    auto legacy=p;legacy.frameBlack.clear();
    assert(fuseMosaics(exact,equal_old.fd(),legacy).ok);
    auto equal=legacy;equal.frameBlack={equal.black,equal.black,equal.black};
    assert(fuseMosaics(exact,equal_new.fd(),equal).ok);
    assert(read(equal_old)==read(equal_new));
    auto reject=[&](FusionRequest q,const char* name){
        File output;auto r=fuseMosaics(inputs,output.fd(),q);
        assert(!r.ok&&output.size()==0);std::cout<<"rejected "<<name<<": "<<r.error<<'\n';
    };
    auto fail=p;fail.frameBlack.pop_back();reject(fail,"missing frame calibration");
    fail=p;fail.frameBlack[0][0]+=1;reject(fail,"reference mismatch");
    fail=p;fail.frameBlack[1][0]+=1;reject(fail,"larger drift");
    fail=p;fail.frameBlack[1][0]=std::numeric_limits<float>::quiet_NaN();reject(fail,"nonfinite black");
    fail=p;fail.frameBlack[1][0]=-1;reject(fail,"negative black");
    fail=p;fail.frameBlack[1][0]=p.white;reject(fail,"black at white");
    fail=p;fail.white=66;reject(fail,"zero common range");
    // A legitimate negative signal below black must survive rounding with no
    // zero-floor on the source (camera read noise includes negative values).
    File lowA,lowB,lowC,lowOut;
    fillConstant(lowA,{61,62,63,64});
    fillConstant(lowB,{62,62,62,65});
    fillConstant(lowC,{62,61,63,65});
    assert(fuseMosaics({lowA.fd(),lowB.fd(),lowC.fd()},lowOut.fd(),p).ok);
    assert(read(lowOut)==read(lowA));
    // Exact binary ADC denominator makes the two half-way ties independent
    // of float representation. Interior supported samples must round to
    // even; unsupported edges preserve original. Exercise both the explicit
    // frame calibration path and the full 16-bit native output bound.
    FusionRequest tie=p;tie.black={0,0,0,0};tie.white=1024;
    tie.frameBlack={tie.black,tie.black,tie.black,tie.black};
    File t1,t2,t3,t4,tout;
    fillConstant(t1,{300,301,300,301});fillConstant(t2,{300,301,300,301});
    fillConstant(t3,{301,302,301,302});fillConstant(t4,{301,302,301,302});
    assert(fuseMosaics({t1.fd(),t2.fd(),t3.fd(),t4.fd()},tout.fd(),tie).ok);
    const auto ties=read(tout);
    for(int y=40;y<H-40;y++)for(int x=40;x<W-40;x++)
        assert(ties[size_t(y)*W+x]==(x%2?302:300));
    FusionRequest full=p;full.white=65535;full.black={1024,1025,1026,1027};
    full.frameBlack={full.black,{1025,1025,1025,1028},{1025,1024,1026,1028}};
    File f1,f2,f3,fout;const auto fullOriginal=fill(f1,{0,0,0,0},65535,24000);
    fill(f2,{1,0,-1,1},65535,24000);fill(f3,{1,-1,0,1},65535,24000);
    assert(fuseMosaics({f1.fd(),f2.fd(),f3.fd()},fout.fd(),full).ok);
    assert(read(fout)==fullOriginal);
    std::cout<<"negative sensor signal, phase-specific offsets, both exact ties-to-even and full uint16 white unchanged\n";
    assert(read(a)==original);
}

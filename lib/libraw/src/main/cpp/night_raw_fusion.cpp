// SPDX-License-Identifier: GPL-3.0-or-later
#include "night_raw_fusion.h"
#include <algorithm>
#include <cmath>
#include <cerrno>
#include <cstdint>
#include <fcntl.h>
#include <stdexcept>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>
#include <vector>

namespace argentroom::night {
namespace {
using F=std::vector<float>;
using I=std::vector<uint16_t>;
static void req(bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);}
static void cancelled(const FusionRequest& p){
    if(p.cancelFlag&&p.cancelFlag->load(std::memory_order_acquire)) throw std::runtime_error("cancelled");
}
static void readExact(int fd,uint8_t* bytes,size_t n,off_t offset,const FusionRequest& p){
    while(n){cancelled(p);auto got=::pread(fd,bytes,n,offset);if(got<0&&errno==EINTR)continue;
        req(got>0,"short mosaic scratch");bytes+=got;n-=size_t(got);offset+=got;}
}
static void writeExact(int fd,const uint8_t* bytes,size_t n,off_t offset,const FusionRequest& p){
    while(n){cancelled(p);auto got=::pwrite(fd,bytes,n,offset);if(got<0&&errno==EINTR)continue;
        req(got>0,"mosaic scratch write");bytes+=got;n-=size_t(got);offset+=got;}
}
static uint16_t roundCode(float code) {
    req(std::isfinite(code)&&code>=-1.f&&code<=65536.f,"nonfinite merged code");
    double base=std::floor(code),frac=double(code)-base;
    int value=int(base);
    if(frac>.5||(frac==.5&&value%2)) ++value;
    return uint16_t(std::clamp(value,0,65535));
}
struct Frame {
    int fd,w,h,dy=0,dx=0;
    const FusionRequest* p;
    std::array<float,4> black;
    float scale;
    I codes(int a,int b) const {
        req(a>=0&&b<=h&&a<b,"row range");
        size_t n=size_t(b-a)*w*4;
        std::vector<uint8_t> bytes(n*2);readExact(fd,bytes.data(),bytes.size(),off_t(a)*w*8,*p);
        I out(n);for(size_t i=0;i<n;i++)out[i]=uint16_t(bytes[i*2])|(uint16_t(bytes[i*2+1])<<8);
        return out;
    }
    F rows(int a,int b) const {
        auto native=codes(a,b); F out(native.size());
        for(int y=0;y<b-a;y++)for(int x=0;x<w;x++)for(int c=0;c<4;c++){
            size_t j=(size_t(y*2+c/2)*w*2)+x*2+c%2;
            out[(size_t(y)*w+x)*4+c]=(float(native[j])-black[c])/scale;
        }return out;
    }
    F gray(const std::array<int,2>& g) const {
        F out(size_t(w)*h);
        for(int y=0;y<h;y+=64){cancelled(*p);int z=std::min(h,y+64);auto r=rows(y,z);
            for(size_t j=0;j<r.size()/4;j++)out[size_t(y)*w+j]=(r[j*4+g[0]]+r[j*4+g[1]])*.5f;
        }return out;
    }
    float noise(float x,int c) const {int colour=p->mosaic.cfa[c];return std::max(x,0.f)*p->slope[colour]+p->offset[colour];}
    float saturation(int c) const {return (p->white-black[c])/scale*.995f;}
};
static F half4(const F& src,int w,int h) {
  int ow=w/4,oh=h/4;F out(size_t(ow)*oh);
  for(int y=0;y<oh;++y)for(int x=0;x<ow;++x){double s=0;for(int j=0;j<4;++j)for(int i=0;i<4;++i)s+=src[size_t(4*y+j)*w+4*x+i];out[size_t(y)*ow+x]=float(s/16);}
  return out;
}
static double cost(const F& a,const F& b,int w,int h,int dy,int dx,int margin,int stride,const FusionRequest& p) {
  double sum=0.;size_t n=0;
  for(int y=margin;y<h-margin;y+=stride){
    cancelled(p);
    for(int x=margin;x<w-margin;x+=stride){
    float d=a[size_t(y)*w+x]-b[size_t(y-dy)*w+x-dx];sum+=std::min(d*d,.005f);++n;
  }
  }
  req(n>0,"alignment image too small");return sum/n;
}
static std::pair<int,int> align_shift(const F& a,const F& b,int w,int h,const FusionRequest& p) {
  auto x=half4(a,w,h),y=half4(b,w,h);int ow=w/4,oh=h/4,cy=0,cx=0;
  auto best=cost(x,y,ow,oh,0,0,10,2,p);
  for(int dy=-8;dy<=8;++dy)for(int dx=-8;dx<=8;++dx){
    auto s=cost(x,y,ow,oh,dy,dx,10,2,p);if(s<best){best=s;cy=dy;cx=dx;}
  }
  int dy=0,dx=0;best=cost(a,b,w,h,0,0,34,3,p);
  for(int j=std::max(-32,4*cy-3);j<=std::min(32,4*cy+3);++j)
   for(int i=std::max(-32,4*cx-3);i<=std::min(32,4*cx+3);++i){
     auto s=cost(a,b,w,h,j,i,34,3,p);if(s<best){best=s;dy=j;dx=i;}
   }
  return {dy,dx};
}
static F box(const F& a,int w,int h,int c,int k) {
  F vert(a.size()),out(a.size());const int m=k/2;
  auto off=[w,c](int y,int x,int q){return(size_t(y)*w+x)*c+q;};
  for(int x=0;x<w;++x)for(int q=0;q<c;++q){double sum=0.;
    for(int i=-m;i<=m;++i)sum+=a[off(std::clamp(i,0,h-1),x,q)];
    for(int y=0;y<h;++y){
      vert[off(y,x,q)]=float(sum/double(k));
      sum-=a[off(std::clamp(y-m,0,h-1),x,q)];sum+=a[off(std::clamp(y+m+1,0,h-1),x,q)];
    }
  }
  for(int y=0;y<h;++y)for(int q=0;q<c;++q){double sum=0.;
    for(int i=-m;i<=m;++i)sum+=vert[off(y,std::clamp(i,0,w-1),q)];
    for(int x=0;x<w;++x){
      out[off(y,x,q)]=float(sum/double(k));
      sum-=vert[off(y,std::clamp(x-m,0,w-1),q)];sum+=vert[off(y,std::clamp(x+m+1,0,w-1),q)];
    }
  }return out;
}
static F shifted(Frame& f,int y,int z){
  F v(size_t(z-y)*f.w*4,0.f);int y0=std::max({y,f.dy,0}),y1=std::min({z,f.h+f.dy,f.h}),x0=std::max(0,f.dx),x1=std::min(f.w,f.w+f.dx);
  if(y0<y1&&x0<x1){
    F source=f.rows(y0-f.dy,y1-f.dy);
    for(int j=y0;j<y1;++j)std::copy_n(source.data()+(size_t(j-y0)*f.w+x0-f.dx)*4,size_t(x1-x0)*4,v.data()+(size_t(j-y)*f.w+x0)*4);
  }return v;
}

// A restrained residual Wiener pass on *temporally supported* shadows only.
// Each Bayer phase has its own mean. One shared gain, driven by the strongest
// phase, protects coloured edges. No spatial feedback between pixels/bands.
// The 3-cell temporal halo + 1 spatial cell fits the existing 4-cell halo.
static void cleanShadow(const Frame& ref,const F& average,const F& weight,
                        size_t i,std::array<float,4>& out) {
    const int w=ref.w;
    if(weight[i]<1.95f || *std::max_element(out.begin(),out.end())>=.22f)return;
    float sum[4]={}, energy[4]={};
    float samples=0.f;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        const size_t k=size_t(int64_t(i)+y*w+x);
        // Unsupported neighbours include occlusion, saturation, frame edges.
        if(weight[k]<1.95f)return;
        samples+=weight[k];
        for(int c=0;c<4;c++){
            const float delta=average[4*k+c]-out[c];
            sum[c]+=delta;
            energy[c]+=delta*delta;
        }
    }
    float ratio=0.f, peak=0.f;
    for(int c=0;c<4;c++){
        const float mean=out[c]+sum[c]/9.f;
        peak=std::max(peak,mean);
        const float residual=std::max(ref.noise(mean,c)*(9.f/samples),1.e-10f);
        const float variance=std::max(0.f,(energy[c]-sum[c]*sum[c]/9.f)*.125f);
        ratio=std::max(ratio,variance/residual);
    }
    // Fade through texture, high contrast and midtones. Keep at least 38%
    // of the centre even on a perfectly flat patch. High detail stays exact.
    if(ratio>=4.f)return;
    const float flat=std::clamp((4.f-ratio)/2.5f,0.f,1.f);
    const float dark=std::clamp((.22f-peak)/.16f,0.f,1.f);
    const float gain=std::min(.62f,1.f/std::max(ratio,1.f))*flat*dark;
    for(int c=0;c<4;c++)out[c]+=sum[c]*(gain/9.f);
}

} // namespace

FusionResult fuseMosaics(const std::vector<int>& inputs,int outputFd,const FusionRequest& p) try {
    const auto& m=p.mosaic; const int w=m.width/2,h=m.height/2,band=p.bandCells;
    req(m.width>=256&&m.height>=256&&m.width<=8192&&m.height<=8192&&
        m.width%2==0&&m.height%2==0&&uint64_t(m.width)*m.height<=20000000,
        "ordinary Bayer geometry");
    req(inputs.size()>=3&&inputs.size()<=5&&p.reference<inputs.size()&&band>=4&&band<=128,"burst admission");
    req(std::count(m.cfa.begin(),m.cfa.end(),0)==1&&std::count(m.cfa.begin(),m.cfa.end(),1)==2&&
        std::count(m.cfa.begin(),m.cfa.end(),2)==1&&m.cfa[0]+m.cfa[3]==2,"ordinary CFA");
    req(std::isfinite(p.white)&&p.white>=1.f&&p.white<=65535.f,"white code");
    for(auto b:p.black)req(std::isfinite(b)&&b>=0.f&&b<p.white,"black code");
    for(int c=0;c<3;c++)req(std::isfinite(p.slope[c])&&p.slope[c]>=0.f&&p.slope[c]<=1.f&&
        std::isfinite(p.offset[c])&&p.offset[c]>0.f&&p.offset[c]<=1.f,"noise profile");
    const float scale=p.white-*std::max_element(p.black.begin(),p.black.end());
    req(scale>=1.f,"common Stage 1 ADC denominator");
    req(p.frameBlack.empty()||p.frameBlack.size()==inputs.size(),"per-frame black count");
    if(!p.frameBlack.empty()){
        req(p.frameBlack[p.reference]==p.black,"per-frame reference black mismatch");
        for(const auto& b:p.frameBlack){
            for(int c=0;c<4;c++)
                req(std::isfinite(b[c])&&b[c]>=0.f&&b[c]<p.white&&
                    std::abs(b[c]-p.black[c])<=1.f,"unsupported per-frame black");
            req(p.white-*std::max_element(b.begin(),b.end())>=1.f,"per-frame ADC denominator");
        }
    }
    // Largest live alignment buffer pair or bounded band vectors, plus
    // conservative overhead. FD scratch ownership remains with the caller.
    const uint64_t reserve=std::max(uint64_t(m.width)*m.height*2,
                                   uint64_t(w)*(band+8)*16*16)+16ULL*1024*1024;
    req(p.admittedBytes>=reserve,"fusion memory admission");
    cancelled(p);
    const int64_t size=int64_t(m.width)*m.height*2;
    struct stat outStat{};
    auto validScratch=[](int fd,struct stat& st){
        int flags=::fcntl(fd,F_GETFL);
        return ::fstat(fd,&st)==0&&S_ISREG(st.st_mode)&&st.st_nlink==0&&
               flags>=0&&(flags&O_ACCMODE)==O_RDWR&&!(flags&O_APPEND);
    };
    req(validScratch(outputFd,outStat)&&outStat.st_size==0,"exclusive output scratch");
    std::vector<Frame> frames; std::vector<struct stat> identities{outStat};
    for(size_t i=0;i<inputs.size();i++){
        const int fd=inputs[i];
        struct stat in{}; req(validScratch(fd,in)&&in.st_size==size,"exact mosaic scratch");
        for(const auto& seen:identities)req(seen.st_dev!=in.st_dev||seen.st_ino!=in.st_ino,"aliased mosaic scratch");
        const auto& black=p.frameBlack.empty()?p.black:p.frameBlack[i];
        const float frameScale=p.white-*std::max_element(black.begin(),black.end());
        identities.push_back(in);frames.push_back({fd,w,h,0,0,&p,black,frameScale});
    }
    auto& ref=frames[p.reference]; std::array<int,2> greens{}; int n=0;
    for(int c=0;c<4;c++)if(m.cfa[c]==1)greens[n++]=c;
    FusionResult result; result.totalCells=uint64_t(w)*h;
    {
        auto a=ref.gray(greens);
        for(size_t i=0;i<frames.size();i++)if(i!=p.reference){
            cancelled(p);auto b=frames[i].gray(greens);
            auto [dy,dx]=align_shift(a,b,w,h,p);frames[i].dy=dy;frames[i].dx=dx;
        }
    }
    for(const auto& frame:frames)result.shiftCells.push_back({frame.dy,frame.dx});
    struct ClearPartial { int fd; bool keep=false; ~ClearPartial(){if(!keep)(void)::ftruncate(fd,0);} } partial{outputFd};
    for(int y=0;y<h;y+=band){
        cancelled(p);
        int z=std::min(h,y+band),y0=std::max(0,y-4),y1=std::min(h,z+4),hh=y1-y0;
        auto a=ref.rows(y0,y1),total=a; F wt(size_t(hh)*w,1.f),vr(a.size());
        for(size_t i=0;i<a.size();i++)vr[i]=ref.noise(a[i],int(i%4));
        for(size_t fIndex=0;fIndex<frames.size();fIndex++)if(fIndex!=p.reference){
            cancelled(p);auto& f=frames[fIndex];auto b=shifted(f,y0,y1);
            F q(a.size()),q2(wt.size());
            for(size_t i=0;i<q.size();i++)q[i]=(b[i]-a[i])/std::sqrt(std::max(vr[i]+f.noise(b[i],int(i%4)),1e-10f));
            for(size_t i=0;i<q2.size();i++){
                float v[4];for(int c=0;c<4;c++)v[c]=std::min(q[4*i+c]*q[4*i+c],100.f);
                q2[i]=(((v[0]+v[1])+v[2])+v[3])*.25f;
            }
            auto sm3=box(q,w,hh,4,3),sm7=box(q,w,hh,4,7),local=box(q2,w,hh,1,3);
            for(int j=0;j<hh;j++){
                cancelled(p);
                for(int x=0;x<w;x++){
                    size_t i=size_t(j)*w+x;
                    if(y0+j<std::max(0,f.dy)+4||y0+j>=std::min(h,h+f.dy)-4||
                       x<std::max(0,f.dx)+4||x>=std::min(w,w+f.dx)-4)continue;
                    float coherent=0;bool sat=false;
                    for(int c=0;c<4;c++){size_t k=i*4+c;
                        coherent=std::max({coherent,std::abs(sm3[k]*3.f),std::abs(sm7[k]*7.f)});
                        sat|=a[k]>=ref.saturation(c)||b[k]>=f.saturation(c);
                    }
                    if(sat)continue;
                    float good=std::min(std::clamp((5.f-coherent)/2.f,0.f,1.f),
                                        std::clamp((4.f-local[i])/2.f,0.f,1.f));
                    wt[i]+=good;
                    for(int c=0;c<4;c++)total[i*4+c]+=b[i*4+c]*good;
                }
            }
        }
        // Preserve reference native code exactly when no companion contributed,
        // including clipped values and negative scene noise below black.
        for(size_t k=0;k<wt.size();k++)
            for(int c=0;c<4;c++)total[4*k+c]/=wt[k];
        auto original=ref.codes(y,z);
        std::vector<uint8_t> packed(original.size()*2);
        for(int j=y;j<z;++j){cancelled(p);size_t row=size_t(j-y0)*w;
            for(int x=0;x<w;x++){
                const bool touched=wt[row+x]>1.f;
                result.supportedCells+=touched?1:0;
                std::array<float,4> code{};
                if(touched){
                    std::copy_n(total.data()+4*(row+x),4,code.begin());
                    if(j>y0 && j+1<y1 && x>0 && x+1<w)
                        cleanShadow(ref,total,wt,row+x,code);
                }
                for(int c=0;c<4;c++){
                    size_t codeIndex=size_t((j-y)*2+c/2)*w*2+x*2+c%2;
                    uint16_t value=original[codeIndex];
                    if(touched)value=roundCode(code[c]*scale+p.black[c]);
                    packed[codeIndex*2]=uint8_t(value);packed[codeIndex*2+1]=uint8_t(value>>8);
                }
            }
        }
        writeExact(outputFd,packed.data(),packed.size(),off_t(y)*w*8,p);
    }
    cancelled(p);
    req(::fsync(outputFd)==0,"fusion sync");
    cancelled(p);
    req(::fstat(outputFd,&outStat)==0&&outStat.st_size==size,"fusion output size");
    // If essentially no portion could fuse, do not present a derivative
    // as improved; preserve the original reference instead.
    req(result.supportedCells>=result.totalCells/10,"insufficient aligned support");
    partial.keep=true; result.ok=true;return result;
} catch(const std::exception& e){
    FusionResult r;r.error=e.what();return r;
} catch(...){
    FusionResult r;r.error="fusion failed";return r;
}
} // namespace argentroom::night

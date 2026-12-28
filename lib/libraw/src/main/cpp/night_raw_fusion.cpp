// SPDX-License-Identifier: GPL-3.0-or-later
#include "night_raw_fusion.h"
#include "night_gain_map.h"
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
    float scale;
    const gainmap::Map* gains=nullptr;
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
            out[(size_t(y)*w+x)*4+c]=(float(native[j])-p->black[c])/scale;
        }return out;
    }
    F gray(const std::array<int,2>& g) const {
        F out(size_t(w)*h);
        for(int y=0;y<h;y+=64){cancelled(*p);int z=std::min(h,y+64);auto r=rows(y,z);
            for(size_t j=0;j<r.size()/4;j++){
                if(!gains)out[size_t(y)*w+j]=(r[j*4+g[0]]+r[j*4+g[1]])*.5f;
                else{
                    const int yy=y+int(j/size_t(w)),xx=int(j%size_t(w));
                    const float a=std::min(1.f,r[j*4+g[0]]*gains->at(yy,xx,g[0]));
                    const float b=std::min(1.f,r[j*4+g[1]]*gains->at(yy,xx,g[1]));
                    out[size_t(y)*w+j]=(a+b)*.5f;
                }
            }
        }return out;
    }
    float noise(float x,int c) const {int colour=p->mosaic.cfa[c];return std::max(x,0.f)*p->slope[colour]+p->offset[colour];}
    float saturation(int c) const {return (p->white-p->black[c])/scale*.995f;}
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
    // Largest live alignment buffer pair or bounded band vectors, plus
    // conservative overhead. FD scratch ownership remains with the caller.
    const uint64_t reserve=std::max(uint64_t(m.width)*m.height*2,
                                   uint64_t(w)*(band+8)*16*16)+16ULL*1024*1024;
    const bool gainAware=!p.gainOpcodes.empty();
    // Axis interpolation tables + bounded per-frame grid and band mask,
    // never a full-frame gain field. Reject incomplete or unadmitted sets.
    const uint64_t gainExtra=gainAware?
         uint64_t(inputs.size())*(4ULL*(uint64_t(w+h)*sizeof(gainmap::Axis)+64ULL*64*4)+131072)+
         uint64_t(w)*(band+8ULL)*16+2ULL*1024*1024:0;
    req(p.admittedBytes>=reserve&&gainExtra<=p.admittedBytes-reserve,"fusion memory admission");
    std::vector<gainmap::Map> gains;
    if(gainAware){
        req(p.gainOpcodes.size()==inputs.size(),"gain maps must cover every source");
        for(const auto& blob:p.gainOpcodes){cancelled(p);gains.emplace_back(gainmap::parse(blob,m.width,m.height));}
        for(auto& map:gains){req(map.sameGeometry(gains[p.reference]),"gain grid geometry changed");map.prepare();}
    }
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
    for(int fd:inputs){
        struct stat in{}; req(validScratch(fd,in)&&in.st_size==size,"exact mosaic scratch");
        for(const auto& seen:identities)req(seen.st_dev!=in.st_dev||seen.st_ino!=in.st_ino,"aliased mosaic scratch");
        identities.push_back(in);frames.push_back({fd,w,h,0,0,&p,scale,gainAware?&gains[frames.size()]:nullptr});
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
            F q(a.size()),q2(wt.size()),unsafe;
            if(!gainAware){
                for(size_t i=0;i<q.size();i++)q[i]=(b[i]-a[i])/std::sqrt(std::max(vr[i]+f.noise(b[i],int(i%4)),1e-10f));
            }else{
                unsafe.assign(wt.size(),0.f);
                for(int j=0;j<hh;j++){
                    cancelled(p);
                    const int yy=y0+j,sy=yy-f.dy;
                    for(int x=0;x<w;x++){
                        const int sx=x-f.dx;const size_t i=size_t(j)*w+x;
                        if(sy<0||sy>=h||sx<0||sx>=w){unsafe[i]=1.f;continue;}
                        bool clip=false;
                        for(int c=0;c<4;c++){
                            const size_t k=i*4+c;
                            const float source=b[k],gs=f.gains->at(sy,sx,c),gr=ref.gains->at(yy,x,c);
                            const float ratio=gs/gr,z=source*ratio;
                            const float variance=vr[k]+f.noise(source,c)*ratio*ratio;
                            // Both original ADCs and the documented Stage2
                            // multiplication may clip. Retain the unbaked
                            // reference wherever any phase is unreliable.
                            clip|=a[k]>=ref.saturation(c)||source>=f.saturation(c)||
                                  z>=ref.saturation(c)||a[k]*gr>=.995f||source*gs>=.995f||z*gr>=.995f;
                            q[k]=(z-a[k])/std::sqrt(std::max(variance,1e-10f));
                            b[k]=z; // transport into the reference code domain
                        }
                        if(clip){unsafe[i]=1.f;for(int c=0;c<4;c++)q[i*4+c]=0.f;}
                    }
                }
            }
            for(size_t i=0;i<q2.size();i++){
                float v[4];for(int c=0;c<4;c++)v[c]=std::min(q[4*i+c]*q[4*i+c],100.f);
                q2[i]=(((v[0]+v[1])+v[2])+v[3])*.25f;
            }
            auto sm3=box(q,w,hh,4,3),sm7=box(q,w,hh,4,7),local=box(q2,w,hh,1,3);
            F unsafeNear;if(gainAware)unsafeNear=box(unsafe,w,hh,1,3);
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
                    if(sat||(gainAware&&unsafeNear[i]>0.f))continue;
                    float good=std::min(std::clamp((5.f-coherent)/2.f,0.f,1.f),
                                        std::clamp((4.f-local[i])/2.f,0.f,1.f));
                    wt[i]+=good;
                    for(int c=0;c<4;c++)total[i*4+c]+=b[i*4+c]*good;
                }
            }
        }
        // Preserve reference native code exactly when no companion contributed,
        // including clipped values and negative scene noise below black.
        auto original=ref.codes(y,z);
        std::vector<uint8_t> packed(original.size()*2);
        for(int j=y;j<z;++j){cancelled(p);size_t row=size_t(j-y0)*w;
            for(int x=0;x<w;x++){
                const bool touched=wt[row+x]>1.f;
                result.supportedCells+=touched?1:0;
                for(int c=0;c<4;c++){
                    size_t codeIndex=size_t((j-y)*2+c/2)*w*2+x*2+c%2;
                    uint16_t value=original[codeIndex];
                    if(touched)value=roundCode((total[(row+x)*4+c]/wt[row+x])*scale+p.black[c]);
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

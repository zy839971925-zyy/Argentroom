// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <stdexcept>
#include <vector>

namespace argentroom::night::gainmap {
/** Deliberately narrow DNG 1.3 OpcodeList2 subset: four non-overlapping
 * GainMap opcodes addressing a single ordinary Bayer plane, one per phase.
 * The reference map is never baked into the stored output. This header uses
 * only the documented on-disk data and independent bilinear formulas;
 * no Adobe SDK code or altered metadata is copied.
 */
inline void need(bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);}
struct Reader {
    const std::vector<uint8_t>& bytes;
    size_t off=0;
    uint32_t u32(){
        need(off<=bytes.size()&&bytes.size()-off>=4,"truncated gain opcode");
        uint32_t v=0;for(int i=0;i<4;i++)v=(v<<8)|bytes[off++];return v;
    }
    uint64_t u64(){const uint64_t hi=u32(),lo=u32();return (hi<<32)|lo;}
    float f32(){static_assert(sizeof(float)==4&&std::numeric_limits<float>::is_iec559);auto x=u32();float v;std::memcpy(&v,&x,4);return v;}
    double f64(){static_assert(sizeof(double)==8&&std::numeric_limits<double>::is_iec559);auto x=u64();double v;std::memcpy(&v,&x,8);return v;}
};
struct Axis {uint16_t i=0,j=0;double t=0;};
struct Plane {
    uint32_t flags=0;
    int top=0,left=0,bottom=0,right=0,rows=0,cols=0;
    double sy=0,sx=0,oy=0,ox=0;
    std::vector<float> values;
    std::vector<Axis> vert,horiz;
    bool sameGeometry(const Plane& p) const{
        return flags==p.flags&&top==p.top&&left==p.left&&bottom==p.bottom&&right==p.right&&
            rows==p.rows&&cols==p.cols&&sy==p.sy&&sx==p.sx&&oy==p.oy&&ox==p.ox;
    }
    static Axis coordinate(int raw,int extent,int points,double spacing,double origin){
        const double f=std::clamp(((double(raw)+.5)/double(extent)-origin)/spacing,0.,double(points-1));
        const int a=int(f),b=std::min(a+1,points-1);
        return {uint16_t(a),uint16_t(b),f-double(a)};
    }
    void prepare(int width,int height){
        vert.resize(size_t(height/2));horiz.resize(size_t(width/2));
        for(int y=0;y<height/2;y++)vert[y]=coordinate(2*y+top,height,rows,sy,oy);
        for(int x=0;x<width/2;x++)horiz[x]=coordinate(2*x+left,width,cols,sx,ox);
    }
    float at(int y,int x)const{
        const int py=2*y+top,px=2*x+left;
        if(py<top||px<left||py>=bottom||px>=right)return 1.f;
        const auto v=vert[size_t(y)],h=horiz[size_t(x)];
        auto g=[&](int iy,int ix){return double(values[size_t(iy)*cols+ix]);};
        const double a=(1.-v.t)*g(v.i,h.i)+v.t*g(v.j,h.i);
        const double b=(1.-v.t)*g(v.i,h.j)+v.t*g(v.j,h.j);
        return float((1.-h.t)*a+h.t*b);
    }
};
struct Map {
    std::array<Plane,4> phases;
    int width=0,height=0;
    bool sameGeometry(const Map& p)const{
        if(width!=p.width||height!=p.height)return false;
        for(int c=0;c<4;c++)if(!phases[c].sameGeometry(p.phases[c]))return false;
        return true;
    }
    float at(int y,int x,int c)const{
        need(y>=0&&y<height/2&&x>=0&&x<width/2&&c>=0&&c<4,"gain position");
        return phases[size_t(c)].at(y,x);
    }
    void prepare(){for(auto& p:phases)p.prepare(width,height);}
};
inline Map parse(const std::vector<uint8_t>& bytes,int width,int height){
    need(width>=256&&height>=256&&width<=8192&&height<=8192&&width%2==0&&height%2==0&&
         uint64_t(width)*height<=20000000,"gain geometry");
    need(bytes.size()>=4&&bytes.size()<=131072,"gain opcode list bounds");
    Reader r{bytes};need(r.u32()==4,"requires four gain opcodes");
    Map out;out.width=width;out.height=height;
    std::array<bool,4> seen{};
    for(int k=0;k<4;k++){
        need(r.u32()==9&&r.u32()==0x01030000u,"unsupported opcode or version");
        const uint32_t flags=r.u32();need(flags<=1,"unsupported gain flags");
        const uint32_t size=r.u32();
        need(size>=76&&size<=bytes.size()-r.off,"gain payload length");
        const size_t end=r.off+size;
        const uint32_t top=r.u32(),left=r.u32(),bottom=r.u32(),right=r.u32();
        const uint32_t plane=r.u32(),planes=r.u32(),rowPitch=r.u32(),colPitch=r.u32();
        need(top<2&&left<2&&(bottom==uint32_t(height)||bottom==uint32_t(height-1))&&
             (right==uint32_t(width)||right==uint32_t(width-1))&&
             plane==0&&planes==1&&rowPitch==2&&colPitch==2,"unsupported gain area");
        const uint32_t rows=r.u32(),cols=r.u32();
        const double sy=r.f64(),sx=r.f64(),oy=r.f64(),ox=r.f64();
        const uint32_t mapPlanes=r.u32();
        need(rows>=1&&rows<=64&&cols>=1&&cols<=64&&mapPlanes==1&&size==76+4*rows*cols,"gain grid");
        auto spacing=[](double v){return std::isfinite(v)&&v>=1e-6&&v<=2.;};
        auto origin=[](double v){return std::isfinite(v)&&std::abs(v)<=2.;};
        need(spacing(sy)&&spacing(sx)&&origin(oy)&&origin(ox),"gain coordinate bounds");
        const int c=int(top*2+left);need(!seen[c],"duplicated gain phase");seen[c]=true;
        auto& p=out.phases[c];p.flags=flags;p.top=int(top);p.left=int(left);p.bottom=int(bottom);p.right=int(right);
        p.rows=int(rows);p.cols=int(cols);p.sy=sy;p.sx=sx;p.oy=oy;p.ox=ox;
        p.values.resize(size_t(rows)*cols);
        for(auto& g:p.values){g=r.f32();need(std::isfinite(g)&&g>=1.f&&g<=16.f,"unsupported gain coefficient");}
        need(r.off==end,"gain payload not consumed");
    }
    need(r.off==bytes.size()&&std::all_of(seen.begin(),seen.end(),[](bool x){return x;}),"gain opcode list trailing data");
    return out;
}
} // namespace argentroom::night::gainmap

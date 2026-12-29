// SPDX-License-Identifier: GPL-3.0-or-later
// Deterministic shot + read noise, a coloured step and textured surround.
#include "night_raw_fusion.h"
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <iostream>
#include <random>
#include <unistd.h>
#include <chrono>
using namespace argentroom::night;
int main(int argc,char**){
    const int w=argc>1?4096:768,h=argc>1?3072:512;
    FusionRequest p;p.mosaic={w,h,{2,1,1,0}};
    p.black={64,64,64,64};p.white=1023;
    p.slope={.00018f,.00018f,.00018f};p.offset={.000006f,.000006f,.000006f};
    p.reference=1;p.bandCells=64;p.admittedBytes=128ull<<20;
    std::mt19937 rng(318);
    std::normal_distribution<float> normal(0,1);
    std::vector<int> input;
    auto truth=[&](int x,int y){
        const unsigned hash=unsigned(x/2)*2654435761u^unsigned(y/2)*374761393u;
        if(y<h/4||y>=3*h/4)return 160+int((hash>>21)%250);
        return 98+4*(2*(y%2)+x%2)+(x>=w/2?82:0);
    };
    std::vector<uint16_t> row(w);
    for(int f=0;f<3;f++){
        FILE* file=tmpfile(); assert(file); input.push_back(fileno(file));
        for(int y=0;y<h;y++){
            for(int x=0;x<w;x++){
                int level=truth(x,y);
                float sigma=959.f*std::sqrt(p.offset[0]+p.slope[0]*(level-64)/959.f);
                row[x]=uint16_t(std::round(level+normal(rng)*sigma));
            }
            assert(fwrite(row.data(),2,w,file)==size_t(w));
        }
        assert(fflush(file)==0);
    }
    FILE* out=tmpfile(); assert(out);
    auto start=std::chrono::steady_clock::now();
    auto r=fuseMosaics(input,fileno(out),p);
    assert(r.ok);
    for(auto shift:r.shiftCells)assert(!shift[0]&&!shift[1]);
    auto end=std::chrono::steady_clock::now();
    double err=0.,bias=0.,edge=0.;int n=0,edges=0;
    for(int y=h/4+16;y<3*h/4-16;y++){
        assert(pread(fileno(out),row.data(),w*2,off_t(y)*w*2)==w*2);
        for(int x=16;x<w/2+2;x++){
            double d=double(row[x])-truth(x,y);
            if(x>=w/2-2){edge+=d*d;edges++;}
            else{err+=d*d;bias+=d;n++;}
        }
    }
    std::cout<<"shadow RMSE="<<std::sqrt(err/n)<<" DN bias="<<bias/n<<" edge RMSE="<<std::sqrt(edge/edges)
             <<" DN time="<<std::chrono::duration<double>(end-start).count()<<" s\n";
    assert(std::sqrt(err/n)<1.55);  // baseline about 2.06 DN on the same seed
    assert(std::abs(bias/n)<.15 && std::sqrt(edge/edges)<3.6);
    if(argc==1){
        FILE* alt=tmpfile();assert(alt);
        p.bandCells=17;assert(fuseMosaics(input,fileno(alt),p).ok);
        std::vector<uint16_t> other(w);
        for(int y=0;y<h;y++){
            assert(pread(fileno(out),row.data(),w*2,off_t(y)*w*2)==w*2);
            assert(pread(fileno(alt),other.data(),w*2,off_t(y)*w*2)==w*2);
            assert(row==other);
        }
    }
}

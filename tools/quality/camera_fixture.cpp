// SPDX-License-Identifier: GPL-3.0-only
// Numerical sRGB fixture and bounded output conversion. No photograph is read.
#include <algorithm>
#include <cstdint>
#include <cmath>
#include <cstdio>
#include <cstring>

int main(int argc, char** argv) {
    if (argc!=2) return 2;
    constexpr int w=512,h=384;
    const bool sample = !std::strcmp(argv[1],"encode");
    if (!sample && std::strcmp(argv[1],"chart")) return 2;
    constexpr std::uint8_t patch[24][3]={
        {18,18,18},{43,43,43},{76,76,76},{106,106,106},{139,139,139},{177,177,177},{208,208,208},{236,236,236},
        {53,86,45},{65,133,78},{74,167,102},{130,160,73},{173,188,71},{186,152,58},{80,144,122},{36,132,144},
        {101,70,54},{167,107,84},{209,152,127},{230,181,160},{188,61,59},{156,91,142},{74,108,172},{136,174,212},
    };
    for (int y=0;y<h;++y) for(int x=0;x<w;++x) {
        std::uint8_t p[4]={0,0,0,255};
        if (sample) {
            float q[3];
            if(std::fread(q,sizeof(float),3,stdin)!=3)return 3;
            for(int c=0;c<3;++c) {
                if (!std::isfinite(q[c]) || q[c]<0 || q[c]>1)return 4;
                p[c]=static_cast<std::uint8_t>(std::lround(q[c]*255.f));
            }
        } else if(y<192) {
            std::memcpy(p,patch[(y/64)*8+x/64],3);
        } else {
            // Two edge directions; 8-, 4-, 2- and 1-pixel bar pairs. All aligned to 8x8.
            const int k=x/128, i=x%128;
            const int t=(y<288 ? (i>=64) : ((i/(8>>k))&1))^(k&1);
            p[0]=p[1]=p[2]=t ? 170 : 86;
        }
        if (std::fwrite(p,1,4,stdout)!=4) return 5;
    }
    return sample && std::fgetc(stdin)!=EOF ? 6 : 0;
}

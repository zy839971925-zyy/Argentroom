// SPDX-License-Identifier: GPL-3.0-or-later
// Independent direct LibRaw raw-store oracle for public full-active fixtures.
#include <libraw/libraw.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <algorithm>
int main(int argc,char** argv){
  if(argc!=3) return 2;
  LibRaw raw;
  if(int e=raw.open_file(argv[1])){ fprintf(stderr,"open: %s\n",libraw_strerror(e));return 3; }
  if(int e=raw.unpack()){ fprintf(stderr,"unpack: %s\n",libraw_strerror(e));return 4; }
  const auto& s=raw.imgdata.sizes;
  const auto& c=raw.imgdata.color;
  const auto& p=raw.imgdata.idata;
  const auto& other=raw.imgdata.other;
  if(!raw.imgdata.rawdata.raw_image || p.colors!=3 || p.filters<1000 || s.width+s.left_margin>s.raw_width || s.height+s.top_margin>s.raw_height || s.raw_pitch<s.raw_width*2u) return 5;
  if(s.height%2||s.width%2) return 6;
  int a=raw.COLOR(0,0),b=raw.COLOR(0,1),cc=raw.COLOR(1,0),dd=raw.COLOR(1,1);
  for(int y=0;y<8;++y)for(int x=0;x<8;++x) if(raw.COLOR(y,x)!=raw.COLOR(y%2,x%2)) return 7;
  if(c.cblack[4]&&c.cblack[5]) fprintf(stderr,"nonuniform black repeat %u,%u\n",c.cblack[4],c.cblack[5]);
  printf("{\"width\":%u,\"height\":%u,\"rawWidth\":%u,\"rawHeight\":%u,\"left\":%u,\"top\":%u,\"cfa\":[%d,%d,%d,%d],\"cdesc\":\"%s\",\"black\":%u,\"channelBlack\":[%u,%u,%u,%u],\"repeatBlack\":[%u,%u],\"white\":%u,\"iso\":%.9g,\"shutter\":%.9g,\"focal\":%.9g,\"camera\":\"%s %s\",\"dngVersion\":%u,\"orientation\":%d,\"camMul\":[%.9g,%.9g,%.9g,%.9g]}\n",s.width,s.height,s.raw_width,s.raw_height,s.left_margin,s.top_margin,a,b,cc,dd,p.cdesc,c.black,c.cblack[0],c.cblack[1],c.cblack[2],c.cblack[3],c.cblack[4],c.cblack[5],c.maximum,other.iso_speed,other.shutter,other.focal_len,p.make,p.model,p.dng_version,s.flip,c.cam_mul[0],c.cam_mul[1],c.cam_mul[2],c.cam_mul[3]);
  FILE* f=fopen(argv[2],"wb");if(!f)return 8;
  for(unsigned y=0;y<s.height;++y){
    const auto* row=reinterpret_cast<const uint16_t*>(reinterpret_cast<const char*>(raw.imgdata.rawdata.raw_image)+(y+s.top_margin)*s.raw_pitch)+s.left_margin;
    if(fwrite(row,2,s.width,f)!=s.width){fclose(f);return 9;}
  }
  return fclose(f)!=0?10:0;
}

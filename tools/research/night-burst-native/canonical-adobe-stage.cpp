// This product includes DNG technology under license by Adobe.
// Independent no-fusion, canonical reference serialization proof.
#include "dng_host.h"
#include "dng_file_stream.h"
#include "dng_info.h"
#include "dng_negative.h"
#include "dng_image.h"
#include "dng_pixel_buffer.h"
#include "dng_tag_types.h"
#include "dng_exceptions.h"
#include <fstream>
#include <vector>
#include <cstdio>
static void dump(const dng_image *im,const std::string& path) {
 if(!im)throw 1;
 const auto bounds=im->Bounds();const auto type=im->PixelType();const auto planes=im->Planes();
 if(bounds.W()<=0||bounds.H()<=0||bounds.W()>8192||bounds.H()>8192||planes<1||planes>4||
    (type!=ttShort&&type!=ttFloat))throw 2;
 uint32 size=TagTypeSize(type);std::vector<uint32> data((size_t(bounds.W())*planes*size+3)/4);
 std::ofstream out(path,std::ios::binary);
 for(int y=bounds.t;y<bounds.b;y++){
   dng_rect row(y,bounds.l,y+1,bounds.r);
   dng_pixel_buffer pb(row,0,planes,type,pcInterleaved,data.data());
   im->Get(pb);out.write(reinterpret_cast<const char*>(data.data()),size_t(bounds.W())*planes*size);
 }
 if(!out)throw 3;
 printf("%s geometry %d,%d %dx%d planes=%u type=%u\n",path.c_str(),bounds.t,bounds.l,bounds.W(),bounds.H(),planes,type);
}
int main(int argc,char**v)try{
 if(argc!=3)return 2;
 dng_host h;dng_file_stream stream(v[1]);dng_info info;
 info.Parse(h,stream);info.PostParse(h);
 if(!info.IsValidDNG()||info.fEnhancedIndex!=-1)return 3;
 AutoPtr<dng_negative> n(h.Make_dng_negative());n->Parse(h,stream,info);n->PostParse(h,stream,info);
 n->ReadStage1Image(h,stream,info);dump(n->Stage1Image(),std::string(v[2])+"-stage1");
 n->BuildStage2Image(h);dump(n->Stage2Image(),std::string(v[2])+"-stage2");
 n->BuildStage3Image(h);dump(n->Stage3Image(),std::string(v[2])+"-stage3");
 return 0;
}catch(const dng_exception& e){fprintf(stderr,"Adobe error %d\n",int(e.ErrorCode()));return 5;}
catch(...){return 6;}

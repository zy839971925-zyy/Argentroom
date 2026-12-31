// SPDX-License-Identifier: GPL-3.0-or-later
// Host fixture generation; uses public libultrahdr APIs, never an APK dependency.
#include "ultrahdr_api.h"
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>
#include <vector>
static void ck(uhdr_error_info_t e){if(e.error_code!=UHDR_CODEC_OK){fprintf(stderr,"UHDR: %s\n",e.detail);exit(2);}}
int main(int n,char**a){
 if(n!=5)return 1;
 std::ifstream f(a[1],std::ios::binary);
 std::vector<unsigned char> in{std::istreambuf_iterator<char>(f),{}};
 auto*d=uhdr_create_decoder();uhdr_compressed_image_t src{in.data(),in.size(),in.size(),UHDR_CG_UNSPECIFIED,UHDR_CT_UNSPECIFIED,UHDR_CR_UNSPECIFIED};
 ck(uhdr_dec_set_image(d,&src));ck(uhdr_dec_probe(d));
 auto*b=uhdr_dec_get_base_image(d);auto*g=uhdr_dec_get_gainmap_image(d);
 auto m=*uhdr_dec_get_gainmap_metadata(d);m.use_base_cg=atoi(a[3]);
 uhdr_compressed_image_t base{b->data,b->data_sz,b->capacity,UHDR_CG_DISPLAY_P3,UHDR_CT_SRGB,UHDR_CR_FULL_RANGE};
 uhdr_compressed_image_t gain{g->data,g->data_sz,g->capacity,UHDR_CG_DISPLAY_P3,UHDR_CT_UNSPECIFIED,UHDR_CR_UNSPECIFIED};
 std::vector<unsigned char> gainWithIcc;
 if(!m.use_base_cg){
   std::ifstream iccFile(std::string(a[2])+".icc",std::ios::binary);
   std::vector<unsigned char> icc{std::istreambuf_iterator<char>(iccFile),{}};
   const unsigned length=2+14+icc.size(); if(icc.empty()||length>65535)return 3;
   gainWithIcc={0xff,0xd8,0xff,0xe2,(unsigned char)(length>>8),(unsigned char)length};
   const char marker[]="ICC_PROFILE";
   gainWithIcc.insert(gainWithIcc.end(),marker,marker+sizeof(marker));
   gainWithIcc.push_back(1);gainWithIcc.push_back(1);gainWithIcc.insert(gainWithIcc.end(),icc.begin(),icc.end());
   auto*gp=(unsigned char*)g->data;
   gainWithIcc.insert(gainWithIcc.end(),gp+2,gp+g->data_sz);
   gain.data=gainWithIcc.data();gain.data_sz=gain.capacity=gainWithIcc.size();
   gain.cg=UHDR_CG_BT_709;
 }
 auto*e=uhdr_create_encoder();
 ck(uhdr_enc_set_compressed_image(e,&base,UHDR_BASE_IMG));ck(uhdr_enc_set_gainmap_image(e,&gain,&m));ck(uhdr_encode(e));
 auto*out=uhdr_get_encoded_stream(e);
 std::ofstream o(a[2],std::ios::binary);o.write((char*)out->data,out->data_sz);
 printf("actual official ISO write base=%zu gain=%zu output=%zu use_base_cg=%d\n",b->data_sz,g->data_sz,out->data_sz,m.use_base_cg);
 if(atoi(a[4])){std::ofstream p(std::string(a[2])+".base",std::ios::binary);p.write((char*)b->data,b->data_sz);}
 uhdr_release_encoder(e);uhdr_release_decoder(d);
}

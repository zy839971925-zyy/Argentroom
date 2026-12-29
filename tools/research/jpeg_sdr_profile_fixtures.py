#!/usr/bin/env python3
"""Real CC BY-SA HDR+ JPEGs, synthetic gamut chart, independent LittleCMS oracle.
Generated and downloaded photo bytes are never committed or uploaded.
"""
import ctypes as C
import ctypes.util
import hashlib
import io
import json
from pathlib import Path
import sys

import numpy as np
from PIL import Image, ImageCms
# Project's original independent ICC generator (not Android transfer math).
sys.path.insert(0,str(Path(__file__).resolve().parents[1] / "quality"))
from ingress_chart import rgb_profile, WIDE, CONTROL

ROOT = Path(__file__).resolve().parents[2]
ICC = ROOT/"engine/spektra-core/src/main/assets/spektra/icc/saucecontrol"
SOURCES = {
    "0127_20161018_111029_303": "10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d",
    "0382_20150924_093447_259": "5e2b40d54c103a8f6d8da0407b168505f07c6b6c201e5783a9b05decabe4f678",
    "0030_20151214_101221_477": "32f2cc769b1b3d2f06bf235ab15597b7b649a32f98e5f04ee7abfdba915ad438",
}
def sha(data):
    return hashlib.sha256(data).hexdigest()

class xyY(C.Structure):
    _fields_=[("x", C.c_double),("y", C.c_double),("Y", C.c_double)]
class Primaries(C.Structure):
    _fields_=[("r",xyY),("g",xyY),("b",xyY)]
def oracle(profile, rgb):
    """ICC RGB8 -> linear ROMM RGB32F using independent LittleCMS library."""
    l=C.CDLL(C.util.find_library("lcms2"))
    def fn(name,out,*inp):
        f=getattr(l,name); f.restype=out; f.argtypes=inp; return f
    ptr=C.c_void_p; u32=C.c_uint32
    op=fn("cmsOpenProfileFromMem",ptr,ptr,u32)
    close=fn("cmsCloseProfile",C.c_int,ptr)
    build=fn("cmsBuildGamma",ptr,ptr,C.c_double)
    free=fn("cmsFreeToneCurve",None,ptr)
    create=fn("cmsCreateRGBProfile",ptr,C.POINTER(xyY),C.POINTER(Primaries),C.POINTER(ptr))
    tr=fn("cmsCreateTransform",ptr,ptr,u32,ptr,u32,u32,u32)
    run=fn("cmsDoTransform",None,ptr,ptr,ptr,u32)
    destroy=fn("cmsDeleteTransform",None,ptr)
    p=op(C.create_string_buffer(profile),len(profile))
    g=build(None,1.0)
    wp=xyY(.3457,.3585,1.)
    prim=Primaries(xyY(.7347,.2653,1),xyY(.1596,.8404,1),xyY(.0366,.0001,1))
    target=create(C.byref(wp),C.byref(prim),(ptr*3)(g,g,g))
    assert p and g and target
    # lcms2.h TYPE_RGB_8 / TYPE_RGB_FLT. Relative colorimetric, no black-point compensation.
    rgb8=(4<<16)|(3<<3)|1
    rgbf=(1<<22)|(4<<16)|(3<<3)|4
    t=tr(p,rgb8,target,rgbf,1,0)
    assert t
    data=np.ascontiguousarray(rgb,dtype=np.uint8).reshape(-1,3)
    out=np.empty(data.shape,dtype=np.float32)
    run(t,data.ctypes.data,out.ctypes.data,len(data))
    destroy(t);close(target);free(g);close(p)
    return out.reshape(rgb.shape)

def adobe_matrix_profile():
    l=C.CDLL(C.util.find_library("lcms2")); ptr=C.c_void_p
    l.cmsBuildGamma.restype=ptr;l.cmsBuildGamma.argtypes=[ptr,C.c_double]
    l.cmsCreateRGBProfile.restype=ptr;l.cmsCreateRGBProfile.argtypes=[C.POINTER(xyY),C.POINTER(Primaries),C.POINTER(ptr)]
    l.cmsSaveProfileToMem.restype=C.c_int;l.cmsSaveProfileToMem.argtypes=[ptr,ptr,C.POINTER(C.c_uint32)]
    l.cmsCloseProfile.argtypes=[ptr];l.cmsFreeToneCurve.argtypes=[ptr]
    wp=xyY(.3127,.329,1); prim=Primaries(xyY(.64,.33,1),xyY(.21,.71,1),xyY(.15,.06,1))
    g=l.cmsBuildGamma(None,563/256)
    p=l.cmsCreateRGBProfile(C.byref(wp),C.byref(prim),(ptr*3)(g,g,g))
    size=C.c_uint32();assert l.cmsSaveProfileToMem(p,None,C.byref(size))
    data=C.create_string_buffer(size.value);assert l.cmsSaveProfileToMem(p,data,C.byref(size))
    l.cmsCloseProfile(p);l.cmsFreeToneCurve(g)
    return data.raw

def remove_icc(payload):
    # Preserve all non-ICC markers and the complete SOS+entropy region byte-for-byte.
    assert payload[:2]==b"\xff\xd8"
    out=bytearray(payload[:2]);i=2
    removed=0
    while i<len(payload):
        assert payload[i]==255 and payload[i+1]!=255
        marker=payload[i+1]
        if marker==0xda:
            out.extend(payload[i:]);assert removed==1;return bytes(out)
        n=int.from_bytes(payload[i+2:i+4],"big")
        if marker==0xe2 and payload[i+4:i+16]==b"ICC_PROFILE\x00": removed+=1
        else: out.extend(payload[i:i+2+n])
        i+=2+n
    raise ValueError("no SOS")

def build(src:Path,out:Path):
    out.mkdir(parents=True,exist_ok=True)
    p3=rgb_profile("Display P3")
    adobe=(ICC/"AdobeCompat-v4.icc").read_bytes()
    adobe_matrix=adobe_matrix_profile()
    srgb=(ICC/"sRGB-v4.icc").read_bytes()
    cases=[]
    def add(name,payload,space,benchmark=False):
        file=out/(name+".jpg"); file.write_bytes(payload)
        with Image.open(io.BytesIO(payload)) as im:
            pixels=np.asarray(im.convert("RGB")); h,w=pixels.shape[:2]
            profile=im.info.get("icc_profile",srgb)
            assert (space=="untagged") == ("icc_profile" not in im.info)
            assert w%1==0 and h%1==0
            patches=[]
            for y in (h//8,h//4,h//2,3*h//4,7*h//8):
                for x in (w//8,w//4,w//2,3*w//4,7*w//8):
                    patch=pixels[y-2:y+3,x-2:x+3]
                    values=oracle(profile,patch).mean(axis=(0,1))
                    patches.append({"x":x-2,"y":y-2,"size":5,"rgb":[float(v) for v in values]})
            cases.append(dict(name=file.name,sha=sha(payload),space=space,width=w,height=h,benchmark=benchmark,patches=patches))
    def save_rgb(im,profile):
        raw=io.BytesIO()
        im.save(raw,format="JPEG",quality=98,subsampling=0,icc_profile=profile)
        return raw.getvalue()
    for idx,(key,digest) in enumerate(SOURCES.items()):
        raw=(src/(key+".jpg")).read_bytes(); assert sha(raw)==digest
        # Actual independent dataset originals are passed untouched.
        # Use identity geometry for the pixel oracle; the app's EXIF turns are tested separately.
        with Image.open(io.BytesIO(raw)) as im:
            assert im.getexif().get(274,1)==1
            add("source-"+str(idx),raw,"srgb")
            original_profile=im.info["icc_profile"]
            print("SOURCE",key,im.size,ImageCms.getProfileName(ImageCms.ImageCmsProfile(io.BytesIO(original_profile))).strip())
            # Scale once before converting to ICC-coded derivatives. This also
            # bounds repeated host A/B tests; one real source is still full-res.
            base=im.convert("RGB"); base.thumbnail((2048,2048),Image.Resampling.LANCZOS)
            for name,profile in (("p3",p3),("adobe",adobe)):
                transformed=ImageCms.profileToProfile(base,ImageCms.ImageCmsProfile(io.BytesIO(original_profile)),
                    ImageCms.ImageCmsProfile(io.BytesIO(profile)),renderingIntent=1,outputMode="RGB")
                payload=save_rgb(transformed,profile)
                add(f"scene-{idx}-{name}",payload,name,benchmark=(idx==0))
                if idx==0 and name=="p3": add("same-coded-srgb-untagged",remove_icc(payload),"untagged")
    # Original constructed samples with genuinely out-of-sRGB greens.
    values=np.vstack([CONTROL,WIDE]).reshape(4,6,3)
    chart=Image.fromarray(np.repeat(np.repeat(values,128,0),128,1).astype(np.uint8),"RGB")
    for name,profile in (("p3",p3),("adobe",adobe)):
        add(f"gamut-{name}",save_rgb(chart,profile),name)
    add("gamut-adobe-matrix",save_rgb(chart,adobe_matrix),"adobe-matrix")
    (out/"manifest.json").write_text(json.dumps({"cases":cases},indent=2)+"\n")
    print("FIXTURE cases",len(cases))
if __name__=="__main__":
    build(Path(sys.argv[1]),Path(sys.argv[2]))

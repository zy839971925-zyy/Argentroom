#!/usr/bin/env python3
"""Original, standard-coordinate eciRGB v2 ICC and independent JPEG ingress oracle.

No proprietary profile or image is committed. The optional real source is Hasinoff
et al. HDR+ dataset 0127_20161018_111029_303 (CC BY-SA 4.0). Its output-referred
JPEG is colour-converted via LittleCMS, not claimed to be a RAW or a genuine
camera-authored eciRGB file. The synthetic controls intentionally contain
colours outside sRGB but inside the documented eciRGB working cube.
"""
from pathlib import Path
import hashlib
import io
import json
import struct
import sys
import numpy as np
from PIL import Image, ImageCms
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "quality"))
from ingress_chart import fixed, multilingual, rgb_profile, ADAPT, D50, rgb_to_xyz

SOURCE_SHA = "10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d"
# ICC registry ISO 22028-4.2: eciRGB (2008)
# https://registry.color.org/rgb-registry/ecirgb
PRIMARIES = ((.67,.33),(.21,.71),(.14,.08))
WHITE = np.array([.3457/.3585,1.,(1-.3457-.3585)/.3585])
x,y = np.asarray(PRIMARIES).T
p = np.vstack((x/y,np.ones(3),(1-x-y)/y))
ECI = p * np.linalg.solve(p, WHITE)
# Represent the published D50 chromaticity in the rounded ICC PCS D50.
ECI = ECI * (D50/WHITE)[:,None]
PRO = np.array([[.7976749,.1351917,.0313534],[.2880402,.7118741,.0000857],[0.,0.,.8252100]])
PRO *= (D50/PRO.sum(axis=1))[:,None]
ECI_PRO = np.linalg.solve(PRO, ECI)
SRGB_PRO = np.linalg.solve(PRO, ADAPT @ rgb_to_xyz("sRGB"))
SRGB_FROM_ECI = np.linalg.solve(ADAPT @ rgb_to_xyz("sRGB"), ECI)
# Distinct bright red ECI samples all collapse to the clipped sRGB red
# cube corner; avoid endpoint input codes and use large constant JPEG blocks.
TILES = np.array([
    [221,2,2],[228,5,3],[235,3,9],[242,8,4],[249,12,7],[253,4,15],
    [12,253,14],[105,253,27],[25,254,56],[71,254,44],[44,251,64],[71,252,21],
    [24,24,24],[91,91,91],[181,181,181],[130,86,62],[90,145,91],[29,89,179],
],dtype=np.uint8)

def eci_linear(v):
    v = v.astype(np.float64)/255.0
    return np.where(v > .08, ((v+.16)/1.16)**3, v/9.033)
def srgb_linear(v):
    v = v.astype(np.float64)/255.0
    return np.where(v <= .04045,v/12.92,((v+.055)/1.055)**2.4)

def eci_profile():
    # Authored ICC v4 matrix/parametric TRC from the public encoding
    # characteristic. ICC parametricCurveType 4 stores g,a,b,c,d,e,f.
    curve = b"para"+bytes(4)+struct.pack(">HH",4,0)+fixed([3.,1/1.16,.16/1.16,1/9.033,.08,0.,0.])
    xyz=b"XYZ "+bytes(4)
    tags={b"desc":multilingual("Argentroom eciRGB 2008 reference fixture"),
          b"cprt":multilingual("Original synthetic test profile; public encoding coordinates"),
          b"wtpt":xyz+fixed(D50),
          b"chad":b"sf32"+bytes(4)+fixed(np.eye(3))}
    for channel,column in zip((b"r",b"g",b"b"),ECI.T):
        tags[channel+b"XYZ"]=xyz+fixed(column)
        tags[channel+b"TRC"]=curve
    head=bytearray(128)
    struct.pack_into(">I4s4s4s6H4s",head,8,0x04400000,b"mntr",b"RGB ",b"XYZ ",2026,12,30,0,0,0,b"acsp")
    struct.pack_into(">I",head,64,1);head[68:80]=fixed(D50)
    directory=bytearray(struct.pack(">I",len(tags)));data=bytearray();locations={}
    for name,payload in tags.items():
        if payload not in locations:
            locations[payload]=132+12*len(tags)+len(data)
            data += payload+bytes(-len(payload)%4)
        directory += struct.pack(">4sII",name,locations[payload],len(payload))
    struct.pack_into(">I",head,0,len(head)+len(directory)+len(data))
    return bytes(head+directory+data)

def sha(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def save(image, path, profile):
    image.save(path,format="JPEG",quality=100,subsampling=0,icc_profile=profile)

def evidence(path, encoding, points):
    with Image.open(path) as im:
        values=np.asarray(im.convert("RGB"))
        cms=ImageCms.ImageCmsProfile(io.BytesIO(im.info["icc_profile"]))
        src=eci_linear(values) if encoding=="eci" else srgb_linear(values)
        pro = src@(ECI_PRO if encoding=="eci" else SRGB_PRO).T
        rendered=np.asarray(ImageCms.profileToProfile(im,cms,ImageCms.createProfile("sRGB"),renderingIntent=1,outputMode="RGB"))
        return dict(name=path.name,sha256=sha(path),width=im.width,height=im.height,encoding=encoding,
                    samples=[dict(x=int(x),y=int(y),radius=5, codes=values[y,x].tolist(),
                                  oldSrgb=rendered[y,x].tolist(),
                                  linear=pro[y-5:y+6,x-5:x+6].mean(axis=(0,1)).tolist()) for x,y in points])

def main():
    source=Path(sys.argv[1]);dest=Path(sys.argv[2]);dest.mkdir(parents=True,exist_ok=True)
    if sha(source)!=SOURCE_SHA:raise ValueError("public source SHA")
    ep=eci_profile();sp=rgb_profile("sRGB")
    ecp=ImageCms.ImageCmsProfile(io.BytesIO(ep));scp=ImageCms.ImageCmsProfile(io.BytesIO(sp))
    arr=np.repeat(np.repeat(TILES.reshape(3,6,3),64,axis=0),64,axis=1)
    tile=Image.fromarray(arr)
    save(tile,dest/"eci-tiles.jpg",ep)
    points=[(x*64+32,y*64+32) for y in range(3) for x in range(6)]
    tile_proof=evidence(dest/"eci-tiles.jpg","eci",points)
    if not all(s["oldSrgb"]==[255,0,0] for s in tile_proof["samples"][:6]):
        raise ValueError("missing independent LCMS clipped-red positive control")
    if len({tuple(round(v,3) for v in s["linear"]) for s in tile_proof["samples"][:6]})!=6:
        raise ValueError("missing distinct scene-linear colours")
    with Image.open(source) as im:
        assert im.getexif().get(274,1)==1
        source_profile=ImageCms.ImageCmsProfile(io.BytesIO(im.info["icc_profile"]))
        base=im.convert("RGB");base.thumbnail((640,640),Image.Resampling.LANCZOS)
        real_srgb=ImageCms.profileToProfile(base,source_profile,scp,renderingIntent=1,outputMode="RGB")
        real_eci=ImageCms.profileToProfile(base,source_profile,ecp,renderingIntent=1,outputMode="RGB")
        save(real_srgb,dest/"real-srgb.jpg",sp)
        save(real_eci,dest/"real-eci.jpg",ep)
        points=[(int((base.width-1)*x/8),int((base.height-1)*y/8)) for y in (1,2,3,4,5,6,7) for x in (1,2,3,4,5,6,7)]
    manifest=dict(public_source_sha256=SOURCE_SHA,eci_profile_sha256=hashlib.sha256(ep).hexdigest(),
                  eci_matrix_d50_column_major=ECI.T.ravel().tolist(),cases=[tile_proof,
                      evidence(dest/"real-srgb.jpg","srgb",points),evidence(dest/"real-eci.jpg","eci",points)])
    (dest/"manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
    print(json.dumps({k:v for k,v in manifest.items() if k!="cases"},indent=2))
    for c in manifest["cases"]:
        print(c["name"],c["width"],c["height"],c["sha256"],len(c["samples"]))
    assert sha(source)==SOURCE_SHA

if __name__=="__main__":
    main()

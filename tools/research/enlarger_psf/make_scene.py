#!/usr/bin/env python3
"""Public Google HDR+ licensed real image for optical PSF visual comparison.
This is not a RAW/scene truth experiment. Bytes are not committed.
"""
import hashlib
import io
import sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageCms
src=Path(sys.argv[1]).read_bytes()
assert hashlib.sha256(src).hexdigest()=="10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d"
with Image.open(io.BytesIO(src)) as im:
    # Camera output with its actual embedded ICC. Convert on host and use the
    # RGB image as a fixed display-referred optical stimulus (not scene RAW).
    s=ImageCms.profileToProfile(im.convert("RGB"),
       ImageCms.ImageCmsProfile(io.BytesIO(im.info["icc_profile"])),
       ImageCms.createProfile("sRGB"),renderingIntent=1,outputMode="RGB")
    shape=(768,1024) if len(sys.argv)>3 and sys.argv[3]=="large" else (384,512)
    s=s.resize(shape,Image.Resampling.LANCZOS)
    rgb=np.asarray(s,dtype=np.float32)/255.
linear=np.where(rgb<=.04045,rgb/12.92,((rgb+.055)/1.055)**2.4)
# Independent standard D65-to-D50 Bradford adapted ProPhoto matrix.
transform=np.array([[.529344,.330343,.140313],[.098375,.873461,.028164],[.016883,.117672,.865445]],np.float32)
np.asarray(linear@transform.T,dtype="<f4").tofile(sys.argv[2])

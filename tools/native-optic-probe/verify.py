# SPDX-License-Identifier: GPL-3.0-or-later
"""Rows from the Android Image are independent of rows read back from final DNG.
Only run this job against a synthetic AVD; no image or device identifiers are uploaded."""
import sys, json, hashlib
import numpy as np, tifffile, rawpy
dng, receipt = sys.argv[1:]
r = json.load(open(receipt))
def digest(x):
    return hashlib.sha256(x.astype("<u2", copy=False).tobytes(order="C")).hexdigest()
with tifffile.TiffFile(dng) as t:
    # Android DngCreator writes a CFA IFD (no application thumbnail generated).
    matches=[p for p in t.pages if int(p.photometric)==32803 and p.shape==(r["height"],r["width"])]
    assert len(matches)==1, "cannot identify a single CFA IFD of the delivered dimensions"
    p=matches[0]
    assert p.bitspersample == 16 and p.samplesperpixel == 1, "captured path is not RAW_SENSOR16"
    cfa=p.asarray(); assert digest(cfa)==r["sensorPlaneLE"], "written DNG pixels differ from source Camera2 plane"
with rawpy.imread(dng) as raw:
    # Independent LibRaw unpack of the entire native mosaic, including optical-black borders.
    native=raw.raw_image
    assert native.shape==cfa.shape and digest(native)==r["sensorPlaneLE"], "LibRaw changed Bayer positions or values"
    rgb=raw.postprocess(output_bps=16,half_size=True,use_auto_wb=False,no_auto_bright=True)
    assert rgb.ndim==3 and rgb.shape[2]==3 and rgb.size>0 and np.max(rgb)>np.min(rgb)
print(json.dumps({"pixels":int(cfa.size),"width":r["width"],"height":r["height"],"pixelStride":r["pixelStride"],
                  "rowStride":r["rowStride"],"sameFrame":r["sameFrame"],"dngExact":True,"libRawUnpackExact":True,
                  "developedHeight":int(rgb.shape[0]),"developedWidth":int(rgb.shape[1]),"developedRange":[int(np.min(rgb)),int(np.max(rgb))]}))

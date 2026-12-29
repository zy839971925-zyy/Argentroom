"""Compare actual C++ full exports and native PNG16/TIFF16 final pixels; not Android Bitmap.compress."""
import argparse
import json
from pathlib import Path
import struct
import subprocess
import zlib
import numpy as np
from PIL import Image


def png16(path):
    data = path.read_bytes()
    assert data.startswith(b"\x89PNG\r\n\x1a\n")
    pos, chunks = 8, []
    while pos < len(data):
        n = struct.unpack_from(">I", data, pos)[0]
        typ, payload = data[pos+4:pos+8], data[pos+8:pos+8+n]
        assert zlib.crc32(typ+payload) & 0xffffffff == struct.unpack_from(">I", data, pos+8+n)[0]
        if typ == b"IHDR":
            w,h,bits,kind,_,_,interlace = struct.unpack(">IIBBBBB",payload)
            assert bits==16 and kind==2 and interlace==0
        if typ == b"IDAT": chunks.append(payload)
        pos += 12+n
    scan=np.frombuffer(zlib.decompress(b"".join(chunks)),dtype=np.uint8).reshape(h,1+w*6).copy()
    for y,row in enumerate(scan):
        if row[0]==2 and y: row[1:]+=scan[y-1,1:]
        else: assert row[0] in (0,2)
    return scan[:,1:].copy().view(">u2").reshape(h,w,3)


def tiff16(path):
    with Image.open(path) as im:
        assert im.tag_v2.get(259)==1 and im.tag_v2.get(258)==(16,16,16)
        offsets, lengths = im.tag_v2.get(273), im.tag_v2.get(279)
        w,h=im.size
    data=path.read_bytes()
    assert data[:2]==b"II"
    return np.frombuffer(b"".join(data[o:o+n] for o,n in zip(offsets,lengths)),dtype="<u2").reshape(h,w,3)


def white_false_positives(ref, actual, rows=8):
    # RGB-only test: a genuine white highlight or an intentional perforation in both is fine.
    # Count newly near-white pixels opposite a decisively non-white reference.
    return int(np.count_nonzero(np.all(actual[:rows]>=249,axis=2)&np.all(ref[:rows]<225,axis=2)))


def main():
    parser=argparse.ArgumentParser(__doc__)
    parser.add_argument("--exe",required=True);parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--root",type=Path,default=Path(__file__).resolve().parents[2])
    parser.add_argument("--extended",action="store_true",help="Also cross the scan dispatch cap and probe a grain-on neutral card")
    opt=parser.parse_args();opt.out.mkdir(parents=True,exist_ok=True)
    repo=opt.root
    errors=np.full((9,12,3),60,np.uint8)
    harness=errors.copy();harness[0,2]=255;harness[6,5]=255;harness[8,8]=255
    assert white_false_positives(errors,harness)==2
    src=Image.open(repo/"site/tungsten.webp").convert("RGB")
    stats=[]
    # Odd landscape, even portrait, rotation, both crop and 135 border, odd multi-band case.
    cases=[("odd",641,479,"plain","full","whole","fast"),
           ("even",512,704,"plain","crop","whole","exact"),
           ("strip",513,385,"135","full","whole","fast"),
           ("band",959,1437,"plain","full","band","exact")]
    if opt.extended:
        cases += [("dispatch-tail",2467,1723,"plain","full","whole","exact"),
                  ("velvia-grain",1025,769,"plain","full","whole","fast")]
    for name,w,h,border,crop,partition,quality in cases:
        within=[]
        im=(src.transpose(Image.Transpose.ROTATE_90) if h>w else src).resize((w,h),Image.Resampling.LANCZOS).convert("RGBA")
        grain=name=="velvia-grain"
        if grain: im=Image.new("RGBA",(w,h),(55,55,55,255))
        for route in ("cpu","gpu"):
            prefix=opt.out/(name+"-"+route)
            cmd=[opt.exe,str(repo/"engine/spektra-core/src/main/assets/spektra"),str(w),str(h),route,quality,border,crop,partition,str(prefix)]
            if grain: cmd.append("velvia-grain")
            p=subprocess.run(cmd,input=im.tobytes(),stdout=subprocess.PIPE,check=True)
            prefix.with_suffix(".log").write_bytes(p.stdout)
            assert all(k not in p.stdout for k in (b"VUID-",b"Validation Error",b"SYNC-HAZARD-"))
            meta=json.loads(p.stdout.splitlines()[-1])
            W,H=meta["width"],meta["height"]
            flat=np.fromfile(str(prefix)+".rgbf",np.float32).reshape(H,W,3)
            assert np.isfinite(flat).all()
            packed=np.fromfile(str(prefix)+".rgba",np.uint8).reshape(H,W,4)
            assert np.all(packed[:,:,3]==255) and meta["opaque_stride_ok"]
            high=(np.clip(flat,0,1)*np.float32(65535)+np.float32(.5)).astype(np.uint16)
            assert np.array_equal(png16(prefix.with_suffix(".png")),high)
            assert np.array_equal(tiff16(prefix.with_suffix(".tif")),high)
            pixel=packed[:,:,:3].copy()
            low=(np.clip(flat,0,1)*np.float32(255)+np.float32(.5)).astype(np.uint8)
            assert np.array_equal(low,pixel)
            if grain: assert not np.any(np.all(pixel>=249,axis=2)), "neutral grain card gained white speckles"
            within.append(pixel[:8].copy())
            stats.append({"case":name,"route":route,**meta})
        gap=white_false_positives(*within)
        top=np.abs(within[0].astype(int)-within[1].astype(int))
        stats[-1].update(top8_new_white=gap,top8_max_code_delta=int(top.max()),top8_num_pixels=W*min(8,H))
        print(json.dumps(stats[-2:]),flush=True)
        assert gap==0
    assert any(i["route"]=="gpu" and i["scan_frames"]+i["print_frames"]+i["halo_frames"]>0 for i in stats), "No Vulkan execution"
    assert any(i["bands"]>0 for i in stats), "Banded case did not engage"
    (opt.out/"results.json").write_text(json.dumps(stats,indent=2)+"\n")

if __name__=="__main__": main()

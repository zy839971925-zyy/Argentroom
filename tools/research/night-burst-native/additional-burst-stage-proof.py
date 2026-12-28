# SPDX-License-Identifier: GPL-3.0-or-later
"""Host-only public fixture verification: independent SDK fixed-point model.
The source files and decoded stage artifacts are hash-pinned in the evidence.
No user images are needed and no app code or runtime switches are involved.
"""
from pathlib import Path
import sys,hashlib,struct
import numpy as np
from gainmap_fixture import tiff_meta,get_map,GainMap
from PIL import Image,ImageDraw
e=Path(sys.argv[1]);image=Image.new('RGB',(1024,3*430),(20,20,20));draw=ImageDraw.Draw(image)
def digest(path):
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def tags(path):
    b=path.read_bytes();off=struct.unpack_from('<I',b,4)[0];n=struct.unpack_from('<H',b,off)[0]
    return [struct.unpack_from('<H',b,off+2+12*i)[0] for i in range(n)]
def cells(a):return np.stack([a[y::2,z::2]for y in range(2)for z in range(2)],axis=-1)
for j,o in enumerate(sorted((e/'additional').iterdir())):
    src=e/'public-bursts'/o.name/'payload_N001.dng'
    print(o.name,flush=True)
    assert 50781 in tags(src)
    for p in (o/'fused-derivative-native-code.dng',o/'promoted-reference-native-code.dng'):
        assert 50781 not in tags(p)
        assert get_map(src)==get_map(p)
    print('optional RawDataUniqueID omitted; exact reference GainMap retained')
    w,h,n,ref=map(int,(o/'burst.txt').read_text().splitlines()[0].split())
    m=tiff_meta(src);black=np.array(m[50714],np.float64)
    # Adobe DNG SDK 1.7.1 dng_linearization_info.cpp: RoundBlacks
    # canonicalizes these small nonnegative black levels to 1/256.
    denom=256
    while denom>1 and black.max()*denom>=30000.*65536.:denom//=2
    black=np.floor(black*denom+.5)/denom
    # Independent integer linearization: separately round the 24.8 pixel
    # and black LUTs, subtract, add 128 and shift, then clamp. The earlier
    # direct floating round oracle differed by 3 DN, because its sequence
    # omitted this documented SDK quantization and gained the rounding error.
    scale=1./(m[50717][0]-black.max())
    a=cells(np.memmap(o/'adobe-fused-stage1','<u2','r',shape=(h,w)))
    b=cells(np.memmap(o/'adobe-fused-stage2','<u2','r',shape=(h,w)))
    g=GainMap(get_map(src),h,w).field(0,h//2,0,w//2)
    lut=np.floor(a.astype(np.float64)*scale*65535.*256+.5).astype(np.int64)
    blacks=np.floor(black*scale*65535.*256+.5).astype(np.int64)
    linear=np.clip((lut-blacks+128)>>8,0,65535).astype(np.float32)
    expected=np.floor(np.minimum(np.float32(1),linear/np.float32(65535)*g)*np.float32(65535)+np.float32(.5)).clip(0,65535).astype(np.uint16)
    err=np.abs(expected.astype(np.int32)-b.astype(np.int32))
    print('actual Adobe Stage2 independent fixed-point gain formula max DN',int(err.max()),'mismatch>2',int(np.count_nonzero(err>2)))
    assert int(err.max())<=2
    for stage in range(1,4):
        a=o/f'adobe-reference-stage{stage}';b=o/f'adobe-control-stage{stage}'
        assert digest(a)==digest(b)
    assert digest(o/'adobe-fused-stage1')==digest(o/'native-64.raw')
    assert digest(o/'payload_N002.linear.f32')==digest(o/'promoted-reference-native-code.linear.f32')
    for film in ('fujifilm_velvia_100','kodak_portra_400'):
        for grain in (0,1):
            p=o/f'payload_N002-{film}-{grain}.f32';c=o/f'promoted-reference-native-code-{film}-{grain}.f32';f=o/f'fused-derivative-native-code-{film}-{grain}.f32'
            assert digest(p)==digest(c)
            a=np.fromfile(p,np.float32).reshape(768,1024,3);b=np.fromfile(f,np.float32).reshape(a.shape)
            assert np.isfinite(a).all() and np.isfinite(b).all()
            print(film,grain,'mean',a.mean((0,1)).tolist(),b.mean((0,1)).tolist(),'RMS change',float(np.sqrt(np.mean((a-b)**2))),flush=True)
            if film=='fujifilm_velvia_100' and grain==0:
                for i,t in enumerate((a,b)):
                    v=np.round(np.clip(t,0,1)*255).astype(np.uint8)
                    im=Image.fromarray(v,'RGB').resize((512,384),Image.Resampling.LANCZOS)
                    image.paste(im,(i*512,j*430+25))
    draw.text((10,j*430+5),o.name+'  single reference / 3-frame RAW derivative',fill='white')
image.save(e/'additional-comparison.png')

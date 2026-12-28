"""Independent NumPy/SciPy check for public HDR+ GainMap burst.
Usage: python gainmap-native-oracle.py <proof-root> <native-output-dir> [scene-config]
The optional config is the exact four-value width height count reference line
followed by the existing native config; its directory is the scene output.
The helper contains only an independent public-fixture parser and metrics; no photographs are committed.
"""
import hashlib,pathlib,sys
import numpy as np
from scipy.ndimage import uniform_filter1d
root=pathlib.Path(sys.argv[1]).resolve()
out=pathlib.Path(sys.argv[2]).resolve()
from gainmap_fixture import tiff_meta,summarize_real,GainMap,get_map
if len(sys.argv)==4:
    scene=root.name
    sources=sorted(root.glob('payload_N*.dng'))
    w,h,count,ref=map(int,pathlib.Path(sys.argv[3]).read_text().splitlines()[0].split())
    assert len(sources)==count
    stem='native'
else:
    scene='0127_20161018_111029_303'
    sources=sorted((root/scene).glob('payload_N*.dng'));ref=2
    w,h=4048,3036
    stem=scene
m=tiff_meta(sources[ref]);black=np.array(m[50714],np.float32)
white=np.float32(m[50717][0]);scale=white-black.max()
sat=(white-black)/scale*np.float32(.995)
coeff=np.array(m[51041],np.float32).reshape(3,2)[m[33422]]
cx,cy=w//2,h//2
native=[np.memmap(x.with_suffix('.raw'),'<u2','r',shape=(h,w))for x in sources]
maps=[GainMap(get_map(x),h,w)for x in sources]
shifts=[tuple(map(int,s.split()[1].split(',')))for s in (out/f'{stem}-64.log').read_text().splitlines()if s.startswith('shift ')]
actual=np.memmap(out/f'{stem}-64.raw','<u2','r',shape=(h,w))
def cells(x):return np.stack([x[y::2,z::2]for y in range(2)for z in range(2)],axis=-1)
def norm(i,a,b):return (cells(native[i][a*2:b*2]).astype(np.float32)-black)/scale
def var(x):return np.maximum(x,np.float32(0))*coeff[:,0]+coeff[:,1]
def box(x,k):
    return uniform_filter1d(uniform_filter1d(x.astype(np.float64),k,0,mode='nearest').astype(np.float32).astype(np.float64),k,1,mode='nearest').astype(np.float32)
changed=maxdiff=support=clip_change=reference_only=clipped=stage2_new=0
weights=np.ones((cy,cx),np.float32);band=64
for y in range(0,cy,band):
    z=min(cy,y+band);a=max(0,y-4);b=min(cy,z+4)
    r=norm(ref,a,b);gr=maps[ref].field(a,b,0,cx)
    total=r.copy();wt=np.ones(r.shape[:-1],np.float32);vr=var(r)
    for i,(dy,dx) in enumerate(shifts):
        if i==ref:continue
        raw=np.zeros_like(r);gs=np.ones_like(r);valid=np.zeros(wt.shape,bool)
        y0=max(a,dy,0);y1=min(b,cy+dy,cy);x0=max(0,dx);x1=min(cx,cx+dx)
        if y0<y1 and x0<x1:
            raw[y0-a:y1-a,x0:x1]=norm(i,y0-dy,y1-dy)[:,x0-dx:x1-dx]
            gs[y0-a:y1-a,x0:x1]=maps[i].field(y0-dy,y1-dy,x0-dx,x1-dx)
            valid[y0-a:y1-a,x0:x1]=True
        ratio=gs/gr;v=raw*ratio
        vv=vr+var(raw)*ratio*ratio
        q=(v-r)/np.sqrt(np.maximum(vv,np.float32(1e-10)))
        unsafe=~valid|np.any((r>=sat)|(raw>=sat)|(v>=sat)|(r*gr>=.995)|(raw*gs>=.995)|(v*gr>=.995),axis=2)
        q[unsafe]=0
        q2=np.minimum(q*q,np.float32(100))
        energy=(((q2[:,:,0]+q2[:,:,1])+q2[:,:,2])+q2[:,:,3])*np.float32(.25)
        coherent=np.maximum(np.max(np.abs(box(q,3)*np.float32(3)),axis=2),np.max(np.abs(box(q,7)*np.float32(7)),axis=2))
        good=np.minimum(np.clip((np.float32(5)-coherent)/np.float32(2),0,1),np.clip((np.float32(4)-box(energy,3))/np.float32(2),0,1))
        good[(box(unsafe.astype(np.float32),3)>0)|np.any((r>=sat)|(v>=sat),axis=2)]=0
        rows=np.arange(a,b);good[(rows<max(0,dy)+4)|(rows>=min(cy,cy+dy)-4)]=0
        good[:,:max(0,dx)+4]=0;good[:,min(cx,cx+dx)-4:]=0
        wt+=good;total+=v*good[:,:,None]
    row=slice(y-a,z-a);weight=wt[row];weights[y:z]=weight
    val=np.rint((total[row]/weight[:,:,None])*scale+black).clip(0,65535).astype(np.uint16)
    exact=cells(native[ref][y*2:z*2]);used=weight>1;val[~used]=exact[~used]
    support+=int(used.sum());res=cells(actual[y*2:z*2])
    err=np.abs(val.astype(np.int32)-res.astype(np.int32));changed+=int((err>0).sum());maxdiff=max(maxdiff,int(err.max()))
    clip=np.any((r[row]>=sat)|(r[row]*gr[row]>=.995),axis=2);clipped+=int(clip.sum())
    clip_change+=int((res[clip]!=exact[clip]).sum());reference_only+=int((res[~used]!=exact[~used]).sum())
    before=r[row]*gr[row];after=(res.astype(np.float32)-black)/scale*gr[row]
    stage2_new+=int(((before<1)&(after>=1)).sum())
print('real public gain oracle:', 'samples',w*h,'mismatch',changed,'maximum DN',maxdiff,'support',support,
      'protected reference clip cells',clipped,'changed clip codes',clip_change,'reference-only changed',reference_only,
      'new Stage2 clipping',stage2_new,flush=True)
assert maxdiff<=1 and clip_change==0 and reference_only==0 and stage2_new==0
# Same actual native codes, once in stored domain and once in independent
# calibrated Stage2 relative radiance. This is a flat-patch estimate rather
# than sensor truth or phone speed/power.
raw_ref=(cells(native[ref]).astype(np.float32)-black)/scale
raw_out=(cells(actual).astype(np.float32)-black)/scale
print("raw domain",summarize_real(raw_ref,raw_out,raw_out,weights),flush=True)
gain=maps[ref].field(0,cy,0,cx)
print("Stage2 domain",summarize_real((raw_ref*gain).clip(0,1),(raw_out*gain).clip(0,1),(raw_out*gain).clip(0,1),weights),flush=True)

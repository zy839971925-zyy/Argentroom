# SPDX-License-Identifier: GPL-3.0-or-later
"""Independent public-fixture TIFF, GainMap and noise-estimate helpers."""
from pathlib import Path
import json,hashlib,struct
import numpy as np
from scipy.ndimage import gaussian_filter

def tiff_meta(path):
    # Narrow research parser for these verified classic TIFF/DNG fixtures.
    # No production, arbitrary untrusted input parser or mutation support.
    b=path.read_bytes(); endian='<' if b[:2]==b'II' else '>'
    assert b[:2] in (b'II',b'MM') and struct.unpack_from(endian+'H',b,2)[0]==42
    off=struct.unpack_from(endian+'I',b,4)[0]
    count=struct.unpack_from(endian+'H',b,off)[0]; assert count<256
    vals={}
    for i in range(count):
        pos=off+2+12*i
        tag,typ,n,v=struct.unpack_from(endian+'HHII',b,pos)
        if tag not in (33421,33422,50713,50714,50717,50728,51041): continue
        units={1:1,3:2,4:4,5:8,11:4,12:8}
        assert n<=32 and typ in units
        size=n*units[typ]; start=pos+8 if size<=4 else v
        assert 0<=start<=len(b)-size
        f={1:'B',3:'H',4:'I',5:'II',11:'f',12:'d'}[typ]
        data=struct.unpack_from(endian+f*n,b,start)
        vals[tag]=[data[k]/data[k+1] for k in range(0,2*n,2)] if typ==5 else list(data)
    assert vals[33421]==[2,2] and vals[50713]==[2,2]
    assert sorted(vals[33422])==[0,1,1,2] and len(vals[50714])==4
    assert len(vals[51041])==6 and len(vals[50717])==1
    return vals

class GainMap:
    def __init__(self,payload,H,W):
        assert len(payload)<=65536
        self.H=H;self.W=W;self.maps={}
        n,=struct.unpack_from('>I',payload); assert n==4
        off=4
        for _ in range(n):
            assert off<=len(payload)-16
            op,v,flags,size=struct.unpack_from('>4I',payload,off);off+=16
            assert op==9 and v==0x1030000 and flags in (0,1) and 76<=size<=len(payload)-off
            top,left,bot,right,plane,planes,yp,xp=struct.unpack_from('>8I',payload,off)
            rows,cols=struct.unpack_from('>2I',payload,off+32)
            sy,sx,oy,ox=struct.unpack_from('>4d',payload,off+40)
            gp,=struct.unpack_from('>I',payload,off+72)
            assert top in (0,1) and left in (0,1) and bot in (H-1,H) and right in (W-1,W)
            assert (plane,planes,yp,xp,gp)==(0,1,2,2,1) and 1<=rows<=64 and 1<=cols<=64
            assert size==76+4*rows*cols and np.isfinite([sy,sx,oy,ox]).all() and sy>0 and sx>0
            a=np.frombuffer(payload,dtype='>f4',count=rows*cols,offset=off+76).astype(np.float64).reshape(rows,cols)
            assert np.isfinite(a).all() and (a>=1).all() and (a<=16).all()
            k=top*2+left;assert k not in self.maps
            self.maps[k]=(top,left,bot,right,rows,cols,sy,sx,oy,ox,a)
            off+=size
        assert off==len(payload) and len(self.maps)==4
    def field(self,y0,y1,x0,x1):
        """Reference centered pixels, map coordinates over image bounds."""
        y=np.arange(y0,y1);x=np.arange(x0,x1)
        out=np.ones((len(y),len(x),4),np.float32)
        for k,(top,left,bot,right,rows,cols,sy,sx,oy,ox,a) in self.maps.items():
            py=y*2+top;px=x*2+left
            uy=np.clip(((py+.5)/self.H-oy)/sy,0,rows-1)
            ux=np.clip(((px+.5)/self.W-ox)/sx,0,cols-1)
            iy=uy.astype(np.int32);ix=ux.astype(np.int32)
            jy=np.minimum(iy+1,rows-1);jx=np.minimum(ix+1,cols-1)
            fy=(uy-iy)[:,None];fx=(ux-ix)[None,:]
            l=a[np.ix_(iy,ix)]*(1-fy)+a[np.ix_(jy,ix)]*fy
            r=a[np.ix_(iy,jx)]*(1-fy)+a[np.ix_(jy,jx)]*fy
            v=l*(1-fx)+r*fx
            valid=(py>=top)&(py<bot);vx=(px>=left)&(px<right)
            out[:,:,k]=np.where(valid[:,None]&vx[None,:],v,1).astype(np.float32)
        return out

def summarize_real(ref,robust,naive,weights):
    # Select low-gradient 32x32 blocks using a blurred *reference* and exclude
    # clipping. This is a within-image high-frequency noise estimate, not PSNR
    # or absolute ground truth; scene details may contribute.
    h,w=ref.shape[:2]; k=32
    h0=h//k*k;w0=w//k*k
    smooth=gaussian_filter(ref,(2,2,0))
    def blocks(a): return a[:h0,:w0].reshape(h0//k,k,w0//k,k,4).transpose(0,2,1,3,4)
    g=blocks(smooth)
    intensity=np.mean(g,axis=(2,3,4))
    structure=np.mean(np.std(g,axis=(2,3)),axis=2)
    candidate=(intensity>.015)&(intensity<.55)&(structure<.025)
    if np.count_nonzero(candidate)<10: raise RuntimeError('too few flat regions')
    cutoff=np.quantile(structure[candidate],.25)
    chosen=candidate&(structure<=cutoff)
    def noise(a):
        residual=blocks(a-gaussian_filter(a,(1.3,1.3,0)))[chosen]
        sigma=np.sqrt(np.mean(residual*residual,axis=(1,2))) # per patch/channel
        return sigma
    sr=noise(ref);sf=noise(robust);sn=noise(naive)
    meanref=np.mean(blocks(ref)[chosen],axis=(1,2));meanf=np.mean(blocks(robust)[chosen],axis=(1,2))
    return {'flat_patches':int(chosen.sum()),'median_reference_sigma_normalized':float(np.median(sr)),
            'median_robust_sigma_normalized':float(np.median(sf)),'median_naive_sigma_normalized':float(np.median(sn)),
            'median_robust_reduction_ratio':float(np.median(sr/np.maximum(sf,1e-10))),
            'estimated_robust_noise_reduction_db':float(np.median(20*np.log10(sr/np.maximum(sf,1e-10)))),
            'median_relative_mean_change_pct':float(np.median(np.abs(meanf-meanref)/np.maximum(np.abs(meanref),.003))*100),
            'p95_relative_mean_change_pct':float(np.quantile(np.abs(meanf-meanref)/np.maximum(np.abs(meanref),.003),.95)*100),
            'mean_effective_frames':float(weights.mean()),'no_fusion_fraction':float(np.mean(weights==1))}

def get_map(path):
    # Hash-pinned fixtures only; this independent oracle is not app parsing.
    data=path.read_bytes()
    assert data[:4]==b"II*\0"
    off=struct.unpack_from("<I",data,4)[0]
    n=struct.unpack_from("<H",data,off)[0]
    assert 0<n<=256 and off+2+12*n+4<=len(data)
    found=[]
    for i in range(n):
        pos=off+2+12*i
        tag,kind,count,ptr=struct.unpack_from("<HHII",data,pos)
        if tag==51009:
            assert kind==7 and 4<=count<=131072
            start=pos+8 if count<=4 else ptr
            assert start>=0 and start+count<=len(data)
            found.append(data[start:start+count])
    assert len(found)<=1
    return found[0] if found else None

def prepare_configs(root,out,manifest):
    src=json.loads(manifest.read_text())
    out.mkdir(parents=True,exist_ok=True)
    for scene,record in src.items():
        files=[root/scene/f["name"] for f in record["frames"]];ref=len(files)//2
        m=tiff_meta(files[ref]);black=m[50714]
        rows=['4048 3036 %d %d'%(len(files),ref),' '.join(map(str,m[33422])),
              ' '.join(map(str,[*black,m[50717][0]])),' '.join(map(str,m[51041]))]
        for i,(p,entry) in enumerate(zip(files,record["frames"])):
            assert p.stat().st_size==entry["bytes"]
            assert hashlib.file_digest(p.open("rb"),"sha256").hexdigest()==entry["sha256"]
            opcode=get_map(p);mp="-"
            if opcode is not None:
                dest=out/f"{scene}-{i}.opcode";dest.write_bytes(opcode);mp=str(dest.resolve())
            raw=p.with_suffix(".raw")
            assert raw.stat().st_size==4048*3036*2
            rows.append('"%s" "%s" "%s"'%(p.resolve(),raw.resolve(),mp))
        (out/f"{scene}.txt").write_text("\n".join(rows)+"\n")
        print(scene,len(files),"verified fixtures, common denominator",m[50717][0]-max(black),flush=True)

if __name__=="__main__":
    import sys
    prepare_configs(Path(sys.argv[1]),Path(sys.argv[2]),Path(sys.argv[3]))

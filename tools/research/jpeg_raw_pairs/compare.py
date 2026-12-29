#!/usr/bin/env python3
"""Same-scene, registered DNG and final SDR JPEG comparison. Never commits photos."""
from pathlib import Path
import json,io,time,sys,subprocess,re
import cv2,numpy as np
from PIL import Image,ImageDraw
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from jpeg_sdr_profile_fixtures import oracle,SOURCES,sha
D=Path(sys.argv[1])
OUT=D/'pair-evidence';OUT.mkdir(exist_ok=True)
base=Path(__file__).resolve().parents[3]/'engine/spektra-core/src/main/assets/spektra'
RAW_SHA = {
    '0127_20161018_111029_303':'a44f77c8936653c19e85189391cbce1ba8dfdb43885b0ca8ec2ceb73dcc60465',
    '0382_20150924_093447_259':'3a2166fec364ac40b671fab808282750dab848d241a24ddb7adc19256eea0956',
    '0030_20151214_101221_477':'a4d69d8fe03fe1d7a6b241f004ccf378c7ea16acc0a96ba35e56f345f0369113',
}
ids=list(SOURCES)
def y(rgb):return rgb@np.array([.288,.7119,.0001],np.float32)
def visual(gray):
 g=np.log(np.maximum(gray,1e-4))
 lo,hi=np.percentile(g,[1,99]);g=np.clip((g-lo)/(hi-lo),0,1)
 return cv2.createCLAHE(2.0,(8,8)).apply(np.rint(g*255).astype(np.uint8))
def proxy(img):
 h,w=img.shape[:2];s=1024/max(h,w)
 return cv2.resize(img,(round(w*s),round(h*s)),interpolation=cv2.INTER_AREA)
def register(raw,jpeg):
 sift=cv2.SIFT_create(nfeatures=6000,contrastThreshold=.015)
 kj,dj=sift.detectAndCompute(visual(y(jpeg)),None)
 best=None
 for turns in range(4):
  rp=np.ascontiguousarray(np.rot90(raw,turns))
  if abs(rp.shape[0]/rp.shape[1]-jpeg.shape[0]/jpeg.shape[1])>.4:continue
  kr,dr=sift.detectAndCompute(visual(y(rp)),None)
  if dr is None:continue
  matches=cv2.BFMatcher().knnMatch(dr,dj,k=2)
  good=[a for a,b in matches if a.distance<.77*b.distance]
  if len(good)<12:continue
  r_pts=np.float32([kr[m.queryIdx].pt for m in good]);j_pts=np.float32([kj[m.trainIdx].pt for m in good])
  aff,mask=cv2.estimateAffinePartial2D(r_pts,j_pts,method=cv2.RANSAC,ransacReprojThreshold=2.5)
  if aff is None:continue
  count=int(mask.sum());errs=np.linalg.norm(cv2.transform(r_pts[:,None],aff).reshape(-1,2)-j_pts,axis=1)
  median=float(np.median(errs[mask.ravel()>0]))
  if best is None or count>best[0]:best=(count,rp,aff,turns,median,len(good))
 if not best:raise RuntimeError('cannot register reliably')
 count,rp,aff,turns,median,total=best
 ih,iw=jpeg.shape[:2]
 warped=cv2.warpAffine(rp,aff,(iw,ih),flags=cv2.INTER_LINEAR)
 valid=cv2.warpAffine(np.full(rp.shape[:2],1,np.uint8),aff,(iw,ih),flags=cv2.INTER_NEAREST)>0
 # Trim invalid border pixels, retaining a single shared rectangular domain.
 x0=x1=0;y0=y1=0
 while not valid[y0:ih-y1,x0:iw-x1].all():
  m=valid[y0:ih-y1,x0:iw-x1]
  deficits=[1-m[:,0].mean(),1-m[:,-1].mean(),1-m[0].mean(),1-m[-1].mean()]
  a=int(np.argmax(deficits))
  if deficits[a]==0: raise RuntimeError('internal registration gap')
  if a==0:x0+=1
  elif a==1:x1+=1
  elif a==2:y0+=1
  else:y1+=1
  if x0+x1>iw*.7 or y0+y1>ih*.7:raise RuntimeError('insufficient common geometry')
 # Trim 4px near interpolation boundaries, align both inputs exactly.
 sl=np.s_[y0+4:ih-y1-4,x0+4:iw-x1-4]
 r=warped[sl];j=jpeg[sl]
 corr=float(np.corrcoef(np.log(y(r).clip(1e-4,None)).ravel(),np.log(y(j).clip(1e-4,None)).ravel())[0,1])
 meta=dict(matches=total,inliers=count,registration_px=median,rot90=turns,affine=aff.tolist(),log_luma_correlation=corr,common_hw=r.shape[:2])
 # A correlation bound and inlier control prevent false aligned results.
 assert count>=25 and median<2 and corr>.65,meta
 return np.ascontiguousarray(r,dtype=np.float32),np.ascontiguousarray(j,dtype=np.float32),meta
def render_stats(r,j):
 v=(np.max(r,axis=2)<.999)&(np.max(j,axis=2)<.999)&(y(r)>.005)&(y(j)>.005)
 l=y(r);k=y(j);e=np.log2(k[v]/l[v]); med=float(np.median(e))
 c1=r[v]/np.maximum(r[v].sum(axis=1,keepdims=True),1e-5)
 c2=j[v]/np.maximum(j[v].sum(axis=1,keepdims=True),1e-5)
 dc=np.linalg.norm(c1-c2,axis=1)
 return dict(valid_samples=int(v.sum()),ev_percentiles=[float(p) for p in np.percentile(e,[5,25,50,75,95])],
             med_exposure_removed_absolute_ev_mean=float(np.abs(e-med).mean()),chroma_l2_p50p90=[float(p) for p in np.percentile(dc,[50,90])])
results=[]
for i,key in enumerate(ids):
 raw_src=D/'fixtures'/f'{key}.dng';jpeg_src=D/'fixtures'/f'{key}.jpg';rawfile=OUT/f'{key}-decoded.f32'
 before=sha(raw_src.read_bytes());jbefore=sha(jpeg_src.read_bytes())
 assert before==RAW_SHA[key] and jbefore==SOURCES[key], 'unexpected downloaded fixture bytes'
 proc=subprocess.run([str(D/'raw-build/rawpair'),str(raw_src),str(rawfile)],capture_output=True,text=True)
 if proc.returncode!=0:
  results.append(dict(case=key,error=proc.stderr[-400:]));print('RAW failed',key,proc.stderr[-400:],flush=True);continue
 meta=json.loads(proc.stdout.strip().splitlines()[-1]);print('RAW',key,meta,flush=True)
 raw=np.memmap(rawfile,dtype='<f4',mode='r',shape=(meta['height'],meta['width'],3))
 with Image.open(jpeg_src) as im:
  t=time.perf_counter();pixels=np.asarray(im.convert('RGB'));jp=oracle(im.info['icc_profile'],pixels)
  jms=(time.perf_counter()-t)*1000
 try:
  r,j,reg=register(proxy(raw),proxy(jp))
 except Exception as e:
  results.append(dict(case=key,error='registration '+str(e)));print('REGISTER failed',key,str(e),flush=True);continue
 stats=render_stats(r,j)
 h,w=r.shape[:2];r.tofile(OUT/f'{key}-raw-aligned.f32');j.tofile(OUT/f'{key}-jpeg-aligned.f32')
 print('ALIGN',key,reg,stats,'independent JPEG decode/LCMS ms',jms,flush=True)
 args=[str(D/'engine-host/render-pair'),str(base),str(w),str(h),str(OUT/f'{key}-raw-aligned.f32'),str(OUT/f'{key}-jpeg-aligned.f32'),str(OUT/key)]
 p=subprocess.run(args,capture_output=True,text=True)
 (OUT/f'{key}-render.log').write_text(p.stdout+'\n'+p.stderr)
 if p.returncode!=0:raise RuntimeError(p.stderr)
 pairs=[]
 for stock in ('fujifilm_velvia_100','kodak_portra_400'):
  for ae in (0,1):
   x=np.fromfile(OUT/f'{key}-{stock}-{ae}-RAW.f32',dtype='<f4').reshape(h,w,3)
   z=np.fromfile(OUT/f'{key}-{stock}-{ae}-JPEG.f32',dtype='<f4').reshape(h,w,3)
   assert np.isfinite(x).all() and np.isfinite(z).all()
   render_ms={};ev={}
   for src in ('RAW','JPEG'):
    rows=[line for line in p.stdout.splitlines() if line.startswith(f'PAIR stock={stock} ae={ae} source={src} ')]
    assert len(rows)==3
    render_ms[src]=float(np.median([float(re.search(r'renderMs=(\S+)',a).group(1)) for a in rows]))
    ev[src]=float(re.search(r'ev=(\S+)',rows[-1]).group(1))
   pairs.append(dict(stock=stock,auto_exposure=ae,render_median_ms=render_ms,meter_ev=ev,display_abs_rgb=float(np.mean(np.abs(x-z)))))
   # Real paired images local-only for checking, not public artifacts.
   if stock=='fujifilm_velvia_100' and ae==1:
    canv=Image.new('RGB',(640,460),'#161616');draw=ImageDraw.Draw(canv)
    for idx,(arr,label) in enumerate(((x,'RAW'),(z,'JPEG'))):
      img=Image.fromarray(np.rint(np.clip(arr,0,1)*255).astype(np.uint8),'RGB');img.thumbnail((315,420))
      canv.paste(img,(idx*320,25));draw.text((idx*320+10,6),label,fill='white')
    canv.save(OUT/f'{key}-actual-compare.png')
 assert before==sha(raw_src.read_bytes()) and jbefore==sha(jpeg_src.read_bytes())
 results.append(dict(case=key,raw=meta,jpeg_lcms_ms=jms,registration=reg,input=stats,renders=pairs))
 print('RENDER',key,pairs,flush=True)
 del raw,jp
(OUT/'pair-summary.json').write_text(json.dumps(results,indent=2))

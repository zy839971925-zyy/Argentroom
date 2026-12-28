// 800T profile via spektrafilm © 2026 Andrea Volpato. CC BY-SA 4.0. See CREDITS.md for source and changes.
const densities=[[-0.0004,-0.0001,-0.0003],[-0.0002,0,-0.0002],[0,0.0003,0],[0.0003,0.0005,0.0002],[0.0005,0.0008,0.0004],[0.0007,0.0009,0.0007],[0.0009,0.001,0.0009],[0.0011,0.0012,0.0011],[0.0014,0.0014,0.0012],[0.0016,0.0018,0.0012],[0.0019,0.0021,0.0012],[0.002,0.0023,0.0013],[0.0021,0.0024,0.0015],[0.0022,0.0025,0.0017],[0.0023,0.0027,0.0021],[0.0025,0.0031,0.0024],[0.0028,0.0036,0.0028],[0.0033,0.0042,0.0032],[0.0038,0.0048,0.0036],[0.0044,0.0054,0.004],[0.0051,0.006,0.0043],[0.0058,0.0067,0.0047],[0.0065,0.0073,0.0052],[0.0071,0.008,0.0059],[0.0077,0.0088,0.0067],[0.0083,0.0098,0.0077],[0.009,0.011,0.0087],[0.01,0.0124,0.0097],[0.0113,0.0138,0.0107],[0.0128,0.0153,0.0118],[0.0143,0.0168,0.0131],[0.0159,0.0183,0.0146],[0.0174,0.02,0.0163],[0.019,0.0221,0.0181],[0.0208,0.0245,0.02],[0.0229,0.027,0.0219],[0.0253,0.0296,0.0239],[0.0279,0.032,0.026],[0.0307,0.0344,0.0284],[0.0335,0.0369,0.0312],[0.0364,0.0399,0.0342],[0.0394,0.0434,0.0375],[0.0427,0.0474,0.0411],[0.0463,0.0517,0.0448],[0.0502,0.0561,0.0488],[0.0546,0.0604,0.0529],[0.0593,0.0648,0.0571],[0.0643,0.0693,0.0614],[0.0695,0.074,0.0661],[0.0746,0.0791,0.0713],[0.0797,0.0846,0.0769],[0.0849,0.0905,0.083],[0.0904,0.0969,0.0897],[0.0966,0.1038,0.0967],[0.1034,0.1109,0.1039],[0.1107,0.1179,0.1112],[0.1181,0.1246,0.1185],[0.1256,0.1312,0.1261],[0.1331,0.138,0.1342],[0.1409,0.1458,0.1431],[0.1491,0.1547,0.1525],[0.1579,0.1644,0.1621],[0.1674,0.1745,0.1715],[0.1774,0.1843,0.1809],[0.1878,0.1937,0.1905],[0.1983,0.2029,0.2006],[0.2084,0.2124,0.2112],[0.218,0.2222,0.2223],[0.2274,0.2322,0.2338],[0.2371,0.242,0.2458],[0.2478,0.2515,0.2583],[0.2597,0.2609,0.2714],[0.2726,0.2707,0.2849],[0.2857,0.2815,0.2984],[0.2983,0.2934,0.3114],[0.3101,0.3058,0.3238],[0.3215,0.3179,0.336],[0.3329,0.3294,0.3486],[0.3451,0.3401,0.3622],[0.3583,0.3508,0.3768],[0.372,0.3618,0.3921],[0.3858,0.3734,0.4076],[0.3992,0.3851,0.4228],[0.4123,0.3964,0.4376],[0.4254,0.4071,0.452],[0.4388,0.4176,0.4662],[0.4523,0.4286,0.4802],[0.4656,0.4407,0.4942],[0.4782,0.4537,0.5082],[0.4903,0.4665,0.5223],[0.5023,0.4783,0.5368],[0.5147,0.4888,0.5519],[0.528,0.4985,0.5676],[0.542,0.5084,0.5836],[0.5562,0.5192,0.5994],[0.5702,0.531,0.6144],[0.5835,0.5433,0.6283],[0.5963,0.5552,0.6417],[0.6087,0.5664,0.6551],[0.6211,0.577,0.6688],[0.6334,0.5875,0.683],[0.6455,0.5984,0.6973],[0.6572,0.6095,0.7116],[0.6687,0.6206,0.7259],[0.6806,0.6312,0.7404],[0.6934,0.6414,0.7551],[0.7073,0.6513,0.7697],[0.722,0.6616,0.7839],[0.7365,0.6725,0.7974],[0.7502,0.6839,0.8102],[0.7625,0.6955,0.823],[0.7737,0.707,0.8362],[0.7845,0.7181,0.8502],[0.7958,0.7289,0.8649],[0.8078,0.7394,0.8797],[0.8205,0.7498,0.8941],[0.8337,0.7604,0.9076],[0.8471,0.771,0.9202],[0.8602,0.7813,0.9328],[0.8726,0.7913,0.9464],[0.8847,0.8012,0.9612],[0.8972,0.8121,0.9764],[0.9105,0.8243,0.9913],[0.9241,0.8372,1.0053],[0.9374,0.8496,1.0189],[0.9497,0.8608,1.0327],[0.9613,0.8706,1.0471],[0.973,0.8801,1.0619],[0.9855,0.8904,1.0763],[0.9992,0.9023,1.09],[1.0136,0.9154,1.1029],[1.028,0.9287,1.1156],[1.0416,0.9411,1.129],[1.0545,0.9526,1.1433],[1.067,0.9636,1.1582],[1.0796,0.975,1.173],[1.0924,0.9872,1.1874],[1.1053,1.0002,1.2015],[1.118,1.0134,1.216],[1.1304,1.0263,1.2315],[1.1426,1.0386,1.2475],[1.1548,1.0503,1.2631],[1.1674,1.0616,1.2773],[1.1805,1.0727,1.2901],[1.1938,1.0838,1.302],[1.2069,1.095,1.3143],[1.2195,1.1063,1.3277],[1.232,1.1177,1.3423],[1.2446,1.1293,1.3575],[1.2574,1.1412,1.3725],[1.2704,1.1534,1.3867],[1.2833,1.1656,1.4002],[1.2957,1.1776,1.4133],[1.3079,1.1893,1.4266],[1.32,1.2007,1.4401],[1.332,1.2122,1.4535],[1.3438,1.2237,1.4665],[1.3551,1.2352,1.4788],[1.3658,1.2464,1.4907],[1.3765,1.2572,1.5026],[1.3878,1.2678,1.5148],[1.3998,1.2785,1.5277],[1.4123,1.2895,1.5409],[1.4244,1.3009,1.5539],[1.4354,1.3123,1.5665],[1.4449,1.3234,1.5784],[1.4536,1.3336,1.5898],[1.4627,1.3429,1.6012],[1.4728,1.3516,1.6125],[1.4837,1.3603,1.6235],[1.4942,1.3692,1.634],[1.5034,1.3784,1.6439],[1.5116,1.3878,1.6533],[1.5195,1.3971,1.6625],[1.5279,1.4061,1.6718],[1.5372,1.4148,1.6815],[1.5464,1.423,1.6912],[1.5548,1.4307,1.7008],[1.5617,1.438,1.71],[1.5677,1.4453,1.7185],[1.574,1.4528,1.7266],[1.5813,1.4606,1.7344],[1.5896,1.4685,1.7423],[1.5977,1.4761,1.7503],[1.6046,1.4831,1.7582],[1.6099,1.4895,1.7658],[1.6142,1.4955,1.7728],[1.6188,1.5014,1.7793],[1.6247,1.5076,1.7854],[1.6318,1.514,1.7914],[1.6391,1.5201,1.7976],[1.6455,1.5256,1.8039],[1.6503,1.5305,1.8101],[1.654,1.5351,1.8158],[1.6575,1.5399,1.821],[1.6617,1.545,1.8258],[1.6667,1.5503,1.8304],[1.6719,1.5555,1.835],[1.6766,1.5599,1.8396],[1.6802,1.5634,1.8443],[1.683,1.5663,1.8487],[1.6856,1.5691,1.853],[1.6883,1.5723,1.8569],[1.6912,1.576,1.8607],[1.6943,1.5799,1.8642],[1.6976,1.5838,1.8674],[1.7009,1.5873,1.8703],[1.704,1.5905,1.8731],[1.7068,1.5935,1.8759],[1.7092,1.5961,1.8787],[1.7115,1.5988,1.8815],[1.7136,1.6013,1.884],[1.7155,1.6038,1.8863],[1.7173,1.606,1.8882],[1.7189,1.6079,1.8899],[1.7205,1.6095,1.8917],[1.7221,1.611,1.8936],[1.7238,1.6125,1.8957],[1.7254,1.614,1.8977],[1.727,1.6157,1.8996],[1.7284,1.6173,1.9013],[1.7295,1.6189,1.9028],[1.7305,1.6203,1.9042],[1.7313,1.6216,1.9055],[1.7322,1.6227,1.9066],[1.7331,1.6239,1.9076],[1.7341,1.6251,1.9085],[1.7351,1.6263,1.9094],[1.7361,1.6274,1.9103],[1.7369,1.6284,1.9113],[1.7376,1.6292,1.9123],[1.7381,1.6299,1.9132],[1.7386,1.6306,1.9138],[1.7391,1.6312,1.9142],[1.7396,1.6319,1.9146],[1.7402,1.6325,1.9152],[1.7408,1.6329,1.9158],[1.7415,1.6333,1.9166],[1.742,1.6337,1.9172],[1.7424,1.6341,1.9176],[1.7425,1.6346,1.9178],[1.7425,1.6352,1.918],[1.7425,1.6357,1.9183],[1.7426,1.6362,1.9189],[1.7429,1.6365,1.9196],[1.7434,1.6366,1.9201],[1.7439,1.6367,1.9204],[1.7443,1.6368,1.9205],[1.7445,1.637,1.9205],[1.7445,1.6373,1.9205],[1.7445,1.6376,1.9206],[1.7445,1.638,1.9208],[1.7446,1.6383,1.9209],[1.7447,1.6385,1.9209],[1.7447,1.6387,1.9209],[1.7448,1.6389,1.921]], sensitivity=[[0.11,0.19,42.86],[0.11,0.21,57.45],[0.12,0.24,71.29],[0.13,0.27,85.68],[0.14,0.3,96.95],[0.15,0.35,100],[0.16,0.4,98.66],[0.17,0.46,96.74],[0.18,0.54,94.43],[0.2,0.64,93.5],[0.21,0.76,91.84],[0.23,0.92,87.6],[0.25,1.11,82.76],[0.27,1.37,78.39],[0.3,1.68,75.14],[0.33,2,73.66],[0.37,2.24,72.98],[0.41,2.45,73.24],[0.46,2.79,70.46],[0.52,3.92,59.54],[0.58,6.1,47.04],[0.67,9.97,36.16],[0.76,15.48,26.17],[0.88,21.93,18.51],[1.02,27.82,12.95],[1.2,32.64,8.1],[1.41,36.6,4.96],[1.62,41.17,2.97],[1.8,46.18,1.6],[1.94,52.39,0.73],[1.98,59.86,0.3],[1.84,70.01,0.13],[1.66,81.61,0.06],[1.49,92.96,0.03],[1.49,100,0.01],[1.93,93.48,0.01],[2.85,83.08,0],[3.71,74.21,0],[4.79,64.97,0],[7.19,55.94,0],[11.59,42.12,0],[20.11,22.5,0],[32.43,9.11,0],[41.76,3.11,0],[48.87,1.11,0],[56.79,0.43,0],[65.64,0.17,0],[79.18,0.07,0],[91.08,0.03,0],[90.35,0.02,0],[85.64,0.01,0],[82.79,0,0],[83.58,0,0],[91.11,0,0],[99.59,0,0],[100,0,0],[90.85,0,0],[64.21,0,0],[42.35,0,0],[27.16,0,0],[17.71,0,0],[11.84,0,0],[8.1,0,0],[5.66,0,0],[4.03,0,0],[2.93,0,0],[2.16,0,0],[1.61,0,0],[1.23,0,0],[0.94,0,0],[0.73,0,0],[0.58,0,0],[0.46,0,0],[0.37,0,0],[0.3,0,0],[0.25,0,0],[0.2,0,0],[0.17,0,0],[0.14,0,0],[0.12,0,0],[0.1,0,0]];
'use strict';
const models = {
  lake:['原图占比',0,100,1,48],mask:['水平半径',10,35,1,20],
  linear:['sRGB 编码',0,255,1,128],ev:['曝光变化',-3,3,.01,1],
  spectrum:['波长',380,780,5,540],curve:['对数曝光',-3,4,.01,0],
  density:['密度',0,2,.01,.6],dir:['抑制强度',0,150,1,75],
  grain:['平均计数',4,100,1,25],print:['成片亮度',-3,3,.01,1],
  fast:['从 A 出发的距离比例',0,100,1,75],bands:['核心区序号',1,8,1,4]
};
const ink='#191b16', warm='#ffac71', pale='#eee9d6', rgb=['#ff9472','#9bddaa','#80bcff'];
const label=(x,y,t,fill=pale,align='start')=>`<text x="${x}" y="${y}" fill="${fill}" text-anchor="${align}">${t}</text>`;
const line=(x,y,u,v,c='#505248',w=1)=>`<path d="M${x} ${y} L${u} ${v}" stroke="${c}" stroke-width="${w}"/>`;
const dot=(x,y,r,fill=warm)=>`<circle cx="${x}" cy="${y}" r="${r}" fill="${fill}"/>`;
const rect=(x,y,w,h,c)=>`<rect x="${x}" y="${y}" width="${w}" height="${h}" fill="${c}"/>`;
const seq=(n,fn)=>Array.from({length:n},(_,i)=>fn(i)).join('');
const signed=v=>(v>0?'+':'')+v.toFixed(2);
const decode=u=>u<=.04045?u/12.92:((u+.055)/1.055)**2.4;
// The axes use the source profile's uniform log exposure and wavelength grids.
function chart(id,v){
  const [title,lo,hi]=models[id], spectral=id==='spectrum', curve=id==='curve', linear=id==='linear';
  const data=spectral?sensitivity:curve?densities:Array.from({length:256},(_,i)=>[decode(i/255)]);
  const max=spectral?100:curve?2:1, colors=linear?[warm]:rgb;
  const x=i=>65+i*485/(data.length-1), y=d=>177-d*133/max;
  const pos=(v-lo)/(hi-lo)*(data.length-1),j=Math.min(Math.floor(pos),data.length-2);
  let graph=seq(3,i=>line(65,y(i*max/2),550,y(i*max/2))+label(51,y(i*max/2)+5,i*max/2,pale,'end'));
  const ticks=curve?7:spectral?4:3;
  graph+=seq(ticks+1,i=>label(65+i*485/ticks,202,lo+i*(hi-lo)/ticks,pale,'middle'));
  graph+=line(x(pos),40,x(pos),178,pale);
  let result=[];
  colors.forEach((color,c)=>{
    const value=data[j][c]+(pos-j)*(data[j+1][c]-data[j][c]);
    const val=linear?value.toFixed(4):spectral?value.toFixed(1)+'%':value.toFixed(3);
    const tag=(linear?'L':'RGB'[c])+' '+val;
    result.push(tag);
    graph+=`<polyline points="${data.map((r,i)=>x(i).toFixed(2)+','+y(r[c]).toFixed(2)).join(' ')}" fill="none" stroke="${color}" stroke-width="2.5"/>`;
    graph+=dot(x(pos),y(value),7,ink)+dot(x(pos),y(value),4.8,color)+label(222+c*120,26,tag,color);
  });
  const unit=spectral?v+' nm':linear?'n = '+v:'log H '+v.toFixed(2);
  return [graph+label(36,26,unit),unit+'　'+result.join(' · ')];
}
function diagram(id,v){
  if(['linear','spectrum','curve'].includes(id))return chart(id,v);
  let g='',read='';
  if(id==='mask'){
    const r=v*1.8;
    g='<defs><radialGradient id="pool"><stop stop-color="#ffc88c"/><stop offset=".6" stop-color="#ff974d" stop-opacity=".45"/><stop offset="1" stop-color="#ff974d" stop-opacity="0"/></radialGradient></defs>';
    g+=rect(38,19,270,180,'#35362d')+seq(8,i=>line(68+i*30,19,68+i*30,199))+seq(5,i=>line(38,49+i*30,308,49+i*30));
    g+=`<ellipse cx="173" cy="109" rx="${v*2.7}" ry="54" fill="url(#pool)" stroke="${warm}"/>`;
    g+=dot(173,109,3)+line(173,109,173+v*2.7,109,pale)+line(173,109,173,55,pale);
    g+=label(344,63,'FRAME   3 : 2')+label(344,100,'rx   '+(v/100).toFixed(2),warm)+label(344,133,'ry   0.30')+label(344,173,'W/H  '+(r/36).toFixed(2));
    read='水平 '+v+'%　垂直 30%　椭圆宽高比 '+(r/36).toFixed(2);
  }else if(id==='ev'||id==='print'){
    const print=id==='print',factor=2**(print?-v:v);
    g+=label(32,34,print?'PRINT   B = '+signed(v):'FILM   '+signed(v)+' EV',warm)+label(546,34,factor.toFixed(3)+' ×',pale,'end');
    for(const [i,n] of [1,factor].entries()){
      const y=62+i*59;
      g+=label(32,y+24,i?'SET':'REF')+rect(100,y,440,34,'#343730')+rect(100,y,n*55,34,i?warm:pale);
    }
    g+=seq(9,i=>line(100+55*i,56,100+55*i,164,'#191b1699')+label(100+55*i,188,i,pale,'middle'));
    read=(print?'亮度 ':'曝光 ')+signed(v)+(print?'　印放':' EV　底片')+'曝光为 '+factor.toFixed(3)+' 倍';
  }else if(id==='density'){
    const t=10**-v;
    g=label(32,35,'I₀  100%')+label(290,35,'D  '+v.toFixed(2),warm,'middle')+label(545,35,'I  '+(100*t).toFixed(2)+'%',pale,'end');
    g+=rect(255,51,70,140,'hsl(28 40% '+(17+t*55)+'%)');
    g+=seq(9,i=>line(32,65+14*i,255,65+14*i,pale,4)+line(325,65+14*i,545,65+14*i,'rgba(255,205,134,'+t+')',4));
    read='密度 '+v.toFixed(2)+'　透光率 '+(100*t).toFixed(2)+'%';
  }else if(id==='dir'){
    const total=.52*v/100;
    const weights=[.4,.1,.02];
    g=label(32,29,'q × M',pale)+label(300,29,'s = '+v+'%',warm,'middle')+label(546,29,'r1 = '+total.toFixed(4),pale,'end');
    let left=28;
    weights.forEach((w,i)=>{
      const y=60+i*38,width=w*v*6.6;
      g+=label(30,y+5,['1.0 × 0.4','0.5 × 0.2','0.2 × 0.1'][i],rgb[i])+line(150,y,300,y,rgb[i],2)+line(300,y,442,98,rgb[i],2)+dot(300,y,5,rgb[i]);
      g+=rect(left,169,width,20,rgb[i]);left+=width;
    });
    g+=dot(442,98,13,pale)+label(469,104,'Σ');
    read='强度 '+v+'%　第一层贡献 '+total.toFixed(4);
  }else if(id==='grain'){
    let seed=407;
    function rnd(){seed=(Math.imul(1664525,seed)+1013904223)>>>0;return (seed+.5)/4294967296}
    const limit=Math.exp(-v);
    g=label(24,31,'MEAN  '+v,warm)+label(205,31,'SD  '+Math.sqrt(v).toFixed(2))+label(551,31,'CV  '+(100/Math.sqrt(v)).toFixed(1)+'%',pale,'end');
    g+=seq(38*11,i=>{
      let p=1,n=-1;
      do{n++;p*=rnd()}while(p>limit);
      return rect(24+i%38*14,49+Math.floor(i/38)*14,13.5,13.5,'hsl(38 22% '+Math.min(98,Math.max(4,50+65*(n/v-1)))+'%)');
    });
    read='平均 '+v+' 个　理论相对起伏 '+(100/Math.sqrt(v)).toFixed(1)+'%';
  }else if(id==='fast'){
    const t=v/100;
    const points=[[47,111],[232,34],[295,170],[147,181]];
    points.forEach(([x,y],i)=>{
      for(let j=i+1;j<4;j++)g+=line(x,y,...points[j],i?'#80796b':pale,1.6);
      g+=dot(x,y,4,pale)+label(x-8,y+(i>1?25:-11),'ABCD'[i]);
    });
    const cx=(232+295+147)/3,cy=(34+170+181)/3;
    g+=line(47,111,cx,cy,warm,3)+dot(47+(cx-47)*t,111+(cy-111)*t,8);
    g+=label(347,52,'A     '+(1-t).toFixed(3))+label(347,94,'B C D '+(t/3).toFixed(3))+label(347,154,'f     '+(t*4).toFixed(3),warm);
    read='A 权重 '+(1-t).toFixed(3)+'　其余各 '+(t/3).toFixed(3)+'　插值 '+(4*t).toFixed(3);
  }else if(id==='bands'){
    const y=21+22*(v-1);
    g=rect(32,21,300,176,'#343932')+rect(32,Math.max(21,y-8),300,22+(v===1||v===8?8:16),'#a49b82')+rect(32,y,300,22,warm);
    g+=seq(9,i=>line(32,21+i*22,332,21+i*22,ink,1.4))+line(45,189,310,28,pale,4)+dot(182,108,7,pale);
    g+=label(374,65,'BAND 0'+v+' / 08',warm)+label(374,108,'WRITE 768 px')+label(374,153,'RGB  72 MiB');
    read='第 '+v+' 带　核心 768 行，单张核心区 72 MiB';
  }
  return [g,read];
}
const reduce=matchMedia('(prefers-reduced-motion: reduce)');
let stopActive=()=>{};
// The switch in the footer of the main page applies here too.
let optedOut=false;
try{optedOut=localStorage.getItem('ar-motion')==='off'}catch{}
const quiet=()=>optedOut||reduce.matches;
const introductions=new WeakMap();
document.documentElement.classList.toggle('reduced',optedOut);
document.querySelectorAll('.viz').forEach(el=>{
  const id=el.dataset.model,[title,min,max,step,initial]=models[id];
  const tools=document.createElement('div');
  tools.className='tools';
  tools.innerHTML=`<output for="input-${id}" aria-live="off"></output><button type="button">播放</button><input id="input-${id}" type="range" min="${min}" max="${max}" step="${step}" value="${initial}" aria-label="${title}"><button type="button">复位</button>`;
  el.parentNode.after(tools);
  const [out,play,input,reset]=tools.children;
  function draw(){
    const v=Number(input.value);
    if(id==='lake'){
      el.style.setProperty('--split',v+'%');
      out.textContent='原图 '+v+'%　/　Velvia 50 '+(100-v)+'%';
    }else{
      const [g,read]=diagram(id,v);
      el.firstElementChild.innerHTML=g;
      out.textContent=read;
    }
    input.setAttribute('aria-valuetext',out.textContent);
  }
  let frame=0,introducing=false,touched=false;
  function stop(taken){
    cancelAnimationFrame(frame);frame=0;
    play.textContent='播放';
    if(introducing){introducing=false;if(taken!==true){input.value=initial;draw()}}
  }
  // On first sight the diagram runs once from its lowest value to the printed one.
  introductions.set(el,()=>{
    if(frame||quiet()||touched||Number(input.value)!==initial)return;
    stopActive();stopActive=stop;
    const origin=performance.now(),span=Math.max(900,1500*(initial-min)/(max-min));
    introducing=true;
    frame=requestAnimationFrame(function tick(now){
      const t=Math.min(1,Math.max(0,(now-origin)/span));
      const old=input.value;
      input.value=min+(initial-min)*(1-(1-t)**3);
      if(input.value!==old)draw();
      if(t<1)frame=requestAnimationFrame(tick);else stop();
    });
  });
  function start(){
    if(quiet())return;
    touched=true;
    if(introducing)stop();
    if(frame){stop();return}
    stopActive();stopActive=stop;
    const from=Number(input.value)>=max?min:Number(input.value);
    const origin=performance.now();
    function tick(now){
      const t=Math.min(1,Math.max(0,(now-origin)/Math.max(1200,6500*(max-from)/(max-min))));
      const old=input.value;
      input.value=from+(max-from)*t;
      if(input.value!==old)draw();
      if(t<1)frame=requestAnimationFrame(tick);else stop();
    }
    play.textContent='暂停';frame=requestAnimationFrame(tick);
  }
  play.onclick=start;
  function motion(){if(quiet()){stop();}play.hidden=quiet()}
  motion();reduce.addEventListener('change',motion);
  addEventListener('storage',event=>{if(event.key==='ar-motion'){optedOut=event.newValue==='off';document.documentElement.classList.toggle('reduced',quiet());motion();}});
  const take=()=>{touched=true;stop(true)};
  ['pointerdown','keydown','focus'].forEach(type=>input.addEventListener(type,take));
  reset.onclick=()=>{touched=true;stop();input.value=initial;draw()};
  input.oninput=()=>{take();draw()};
  if(['lake','linear','curve','spectrum'].includes(id)){
    el.style.touchAction='pan-y';el.style.cursor='ew-resize';
    function seek(e){
      take();
      const box=el.getBoundingClientRect();
      let fraction=(e.clientX-box.left)/box.width;
      if(id!=='lake')fraction=(580*fraction-65)/485;
      stop(true);input.value=min+fraction*(max-min);draw();
    }
    el.onpointerdown=e=>{if(e.isPrimary&&e.button===0){el.setPointerCapture(e.pointerId);seek(e)}};
    el.onpointermove=e=>{if(el.hasPointerCapture(e.pointerId))seek(e)};
  }
  draw();
});
document.addEventListener('visibilitychange',()=>{if(document.hidden)stopActive()});
const desktop=matchMedia('(min-width:1240px)'),index=document.getElementById('index');
const chapters=[...index.querySelectorAll('.toc a')].map(a=>[a,document.querySelector(a.hash)]);
let last;
function update(){
  const root=document.documentElement;
  root.style.setProperty('--progress',scrollY/Math.max(1,root.scrollHeight-innerHeight));
  if(!desktop.matches)return;
  const current=chapters.filter(([,a])=>a.getBoundingClientRect().top<=innerHeight*.4).pop()?.[0];
  if(last===current)return;
  last?.classList.remove('active');last?.removeAttribute('aria-current');
  last=current;
  if(current){
    current.classList.add('active');current.setAttribute('aria-current','location');
    const y=current.offsetTop-index.scrollTop;
    if(y<20||y>index.clientHeight-50)index.scrollTop=current.offsetTop-index.clientHeight*.45;
  }
}
document.querySelectorAll('a[href="#index"]').forEach(a=>a.onclick=e=>{
  if(!desktop.matches)return;
  e.preventDefault();
  if(a.closest('#cover'))chapters[0][0].click();
  else (last||chapters[0][0]).focus();
});
addEventListener('scroll',update,{passive:true});addEventListener('resize',update);update();

// Contextual reading links stay outside the printed page.
const topics = {
  stocks: ['浏览 125 款胶片', './#films'],
  mask: ['查看编辑与蒙版操作', 'docs/editing.md'],
  night: ['在信号灯上模拟光晕', './#halation'],
  green: ['核对换纸原始数据', 'docs/data/foliage.csv'],
  ev: ['查看曝光实验记录', 'docs/LIGHT_BRACKETS.md'],
  dir: ['查看层间作用实现', 'engine/spektra-core/src/main/cpp/model/couplers.cpp'],
  grain: ['查看颗粒模型实现', 'engine/spektra-core/src/main/cpp/model/grain.cpp'],
  print: ['在照片上试印', './#print'],
  fast: ['查看快速印放实现', 'engine/spektra-core/src/main/cpp/runtime/fast_print_lut.cpp'],
  trouble: ['查阅格式与保存说明', 'docs/exporting.md']
};
for (const [id,[name,path]] of Object.entries(topics)){
  const link=document.createElement('a');
  link.href=path.startsWith('.')?path:'https://github.com/zy839971925-zyy/Argentroom/blob/main/'+path;
  link.textContent=name+'　↗';
  document.querySelector('#'+id+' aside').append(link);
}

// Entrances. Everything is laid out and readable without them, and print never sees them.
const arrive=new IntersectionObserver(entries=>entries.forEach(({isIntersecting,target})=>{
  if(!isIntersecting)return;
  arrive.unobserve(target);
  introductions.get(target)?.();
  if(quiet()||!target.animate||target.matches('.viz'))return;
  const ease='cubic-bezier(.2,.72,.16,1)';
  if(target.matches('h2')){
    const lamp={maskImage:'linear-gradient(100deg,#000 42%,#0000 58%)',maskSize:'260% 100%',maskRepeat:'no-repeat'};
    target.animate([{...lamp,maskPosition:'100% 0'},{...lamp,maskPosition:'0 0'}],{duration:1100,easing:'cubic-bezier(.4,.1,.2,1)'});
  }else if(target.matches('tr')){
    target.animate([{opacity:0,transform:'translateX(-14px)'},{opacity:1,transform:'none'}],{duration:520,delay:target.rowIndex*45,easing:ease,fill:'backwards'});
  }else target.animate([{opacity:0,transform:'translateY(26px)'},{opacity:1,transform:'none'}],{duration:760,easing:ease});
}),{rootMargin:'0px 0px -6%'});
document.querySelectorAll('article:not(#index) :is(h2,figure,aside,.formula,tr),.viz').forEach(el=>arrive.observe(el));
function updateMotion(){
  document.documentElement.classList.toggle('reduced',quiet());
  if(quiet()){stopActive();document.getAnimations().forEach(anim=>anim.cancel());}
}
reduce.addEventListener('change',updateMotion);
addEventListener('storage',e=>{if(e.key==='ar-motion'){optedOut=e.newValue==='off';updateMotion()}});
addEventListener('pagehide',()=>stopActive());
['pageswap','pagereveal'].forEach(type=>addEventListener(type,e=>{if(quiet())e.viewTransition?.skipTransition()}));

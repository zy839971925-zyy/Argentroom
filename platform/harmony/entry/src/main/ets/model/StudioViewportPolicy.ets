// SPDX-License-Identifier: GPL-3.0-or-later
// Measured content area in vp, never a hardware model or physical screen pixels.
export interface StudioViewport {
  wide:boolean; threeColumn:boolean; compactLandscape:boolean;
  panelWidth:number; panelHeight:number; exportHeight:number; cameraSide:boolean; cameraPanelWidth:number; cameraPanelHeight:number
}
export function studioViewport(width:number,height:number,searching:boolean=false):StudioViewport {
  const w=Number.isFinite(width)&&width>0?width:390;
  const h=Number.isFinite(height)&&height>0?height:800;
  const compactLandscape=w>=580&&h<440&&w>h*1.25;
  const wide=w>760&&(h>440||searching)&&!compactLandscape;
  const threeColumn=wide&&w>1040&&h>480;
  const cameraSide=w>=580&&w>h*1.12;
  // Outer paddings and spacing are subtracted before reserving photo space.
  const available=Math.max(1,w-36-(compactLandscape?60:0));
  const panelWidth=compactLandscape?Math.min(320,Math.max(190,available*0.46)):Math.min(328,w*0.42);
  const panelHeight=Math.min(Math.max(116,h*0.31),Math.max(116,h-260));
  const exportHeight=Math.min(Math.max(132,h*0.40),Math.max(132,h-260));
  const cameraPanelWidth=Math.min(380,Math.max(230,(w-34)*0.44));
  const cameraPanelHeight=Math.min(330,Math.max(136,h*0.40));
  return {wide,threeColumn,compactLandscape,panelWidth,panelHeight,exportHeight,cameraSide,cameraPanelWidth,cameraPanelHeight};
}

// Keep the grid scrollable even with the keyboard open. Compact landscape and
// tablet windows move import / resume actions to an independently scrolling rail.
export interface LibraryViewport {
  side:boolean; railWidth:number; controlsHeight:number; columns:string; largeType:boolean
}
export function libraryViewport(width:number,height:number,fontScale:number):LibraryViewport{
  const w=Number.isFinite(width)&&width>0?width:390;
  const h=Number.isFinite(height)&&height>0?height:800;
  const largeType=fontScale>=1.5;
  const side=w>=760||(w>=540&&h<520);
  const railWidth=side?Math.min(largeType?340:304,Math.floor(w*0.42)):0;
  const available=w-32-(side?railWidth+12:0);
  const count=Math.max(1,Math.min(5,Math.floor((available+10)/(largeType?244:164))));
  const columns=count===1?'1fr':count===2?'1fr 1fr':count===3?'1fr 1fr 1fr':count===4?'1fr 1fr 1fr 1fr':'1fr 1fr 1fr 1fr 1fr';
  const controlsHeight=Math.max(60,Math.min(largeType?360:304,(h-36)*0.50));
  return {side,railWidth,controlsHeight,columns,largeType};
}

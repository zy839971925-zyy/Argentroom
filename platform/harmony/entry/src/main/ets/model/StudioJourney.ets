// SPDX-License-Identifier: GPL-3.0-or-later
import { Recipe } from 'libentry.so';

// Plain Files and Photos imports open on the source. A saved look or shutter
// intent should be visible when the user reopens a project or takes a photo.
export function opensOnInput(retainedCapture:boolean,hasProject:boolean):boolean{
  return !retainedCapture&&!hasProject;
}

// RAW input references include camera white balance even at full frame. Never
// show a cached comparison from a different crop, turn or RAW calibration.
export function referenceIdentity(r:Recipe,raw:boolean):string{
  const crop=r.cropActive?'crop:'+r.cropCenterX+':'+r.cropCenterY+':'+r.cropSizeX+':'+r.cropSizeY:'full';
  const balance=raw?':wb:'+(r.rawWhiteBalance??0)+':'+(r.rawTemperature??6504)+':'+(r.rawTint??1):'';
  return crop+balance+':turn:'+(r.manualRotation??0);
}

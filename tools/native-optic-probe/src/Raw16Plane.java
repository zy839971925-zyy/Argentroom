// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.tools.opticprobe;
import java.nio.ByteBuffer;
import java.security.MessageDigest;

/** Public RAW_SENSOR, 16-bit little endian samples only (caller checks the actual Image format).
 * Only the last active byte is guaranteed, not the padding beyond the final row. */
final class Raw16Plane {
    static byte[] digestLittleEndian(ByteBuffer input,int w,int h,int rowStride,int pixelStride) throws Exception {
        ByteBuffer bytes=input.duplicate(); int base=bytes.position();
        long lastRow=(long)(w-1)*pixelStride+2L;
        if(w<1||h<1||pixelStride<2||rowStride<lastRow||
           (long)(h-1)*rowStride+lastRow>bytes.remaining())
            throw new IllegalArgumentException("inconsistent RAW_SENSOR16 extent/stride");
        MessageDigest d=MessageDigest.getInstance("SHA-256");byte[] row=new byte[w*2];
        for(int y=0;y<h;y++){
            int start=base+y*rowStride;
            if(pixelStride==2){bytes.position(start);bytes.get(row);}
            else for(int x=0;x<w;x++){
                row[2*x]=bytes.get(start+x*pixelStride);row[2*x+1]=bytes.get(start+x*pixelStride+1);
            }
            d.update(row);
        }
        return d.digest();
    }
}

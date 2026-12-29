// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.tools.opticprobe;
import java.nio.*;
import java.util.*;
/** Independent golden array encoded by Python struct.pack('<H', 0x100+0x111*y+0x12*x) over the 3x3 mosaic. */
public final class Raw16PlaneTest {
    static final String EXPECTED="e7455fedf1c624b1e3df267642054c843a8c54f0bcd202dcb6ba971d0169a8b7";
    static void rejected(ByteBuffer buf,int w,int h,int rs,int ps)throws Exception{
        try { Raw16Plane.digestLittleEndian(buf,w,h,rs,ps);throw new AssertionError("accepted invalid plane"); }
        catch(IllegalArgumentException expected){}
    }
    static void example(int row,int pixel,boolean trailingPad)throws Exception{
        int prefix=5,needed=2*row+2*pixel+2;
        byte[] raw=new byte[prefix+(trailingPad?3*row:needed)];
        Arrays.fill(raw,(byte)0xee);
        for(int y=0;y<3;y++)for(int x=0;x<3;x++){
            int value=0x100+0x111*y+0x12*x,off=prefix+y*row+x*pixel;
            raw[off]=(byte)value;raw[off+1]=(byte)(value>>>8);
        }
        ByteBuffer view=ByteBuffer.wrap(raw);view.position(prefix);
        String actual=HexFormat.of().formatHex(Raw16Plane.digestLittleEndian(view,3,3,row,pixel));
        if(!EXPECTED.equals(actual)||view.position()!=prefix)throw new AssertionError("padding/offset contaminated digest");
        view.limit(prefix+needed-1);rejected(view,3,3,row,pixel);
    }
    public static void main(String[] args)throws Exception{
        example(10,2,false);example(16,4,false);example(10,2,true);example(16,4,true);
        rejected(ByteBuffer.allocate(32),3,2,5,2);rejected(ByteBuffer.allocate(32),3,2,8,1);
        System.out.println("RAW16 host: 4 padded/offset layouts byte-exact; 4 final-byte truncations + 2 invalid strides rejected; golden="+EXPECTED);
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Actual host JNI entry probe; tests only the Bayer fusion method. Other
// native RAW decoding entry points are intentionally NOT exercised here.
package com.argentroom.libraw;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.*;
import java.nio.file.*;
import java.util.Arrays;

public final class RawDecoder {
    private native long[] nativeFuseNightMosaics(int[] inputs,int output,int width,int height,
        int[] cfa,float[] levels,float[] noise,int reference,int band,long budget,long cancellationToken);
    private static final int W=320,H=258;
    private static final int[] CFA={0,1,1,2};
    private static final float[] NOISE={.0001f,.000002f,.0001f,.000002f,.0001f,.000002f};
    private static final float[] REFERENCE={63,64,65,66,1023};
    private static final long BUDGET=128L*1024*1024;
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static final class Scratch implements AutoCloseable {
        final RandomAccessFile file;
        Scratch() throws Exception {
            Path path=Files.createTempFile("argent-night-jni-", ".scratch");
            file=new RandomAccessFile(path.toFile(),"rw");
            Files.delete(path);
        }
        int fd() throws Exception {
            Field fd=FileDescriptor.class.getDeclaredField("fd");
            fd.setAccessible(true);return fd.getInt(file.getFD());
        }
        byte[] read() throws Exception {
            file.seek(0);byte[] b=new byte[Math.toIntExact(file.length())];file.readFully(b);return b;
        }
        @Override public void close()throws Exception{file.close();}
    }
    private static byte[] codes(int[] offset) {
        ByteBuffer b=ByteBuffer.allocate(W*H*2).order(ByteOrder.LITTLE_ENDIAN);
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            int phase=x%2+2*(y%2),hash=(x/2)*0x9e3779b9^(y/2)*0x165667b1;
            int v=280+(hash>>>24)%110+phase*3;
            if(x>=20&&x<24&&y>=20&&y<24)v=1023;
            b.putShort((short)Math.max(0,Math.min(1023,v+offset[phase])));
        }
        return b.array();
    }
    private long[] merge(int[] inputs,Scratch out,float[] levels)throws Exception{
        return nativeFuseNightMosaics(inputs,out.fd(),W,H,CFA,levels,NOISE,0,17,BUDGET,0);
    }
    private void reject(int[] inputs,float[] levels,String label)throws Exception{
        try(Scratch out=new Scratch()){
            boolean refused=false;
            try{merge(inputs,out,levels);}catch(RuntimeException expected){refused=true;System.out.println("JNI reject "+label+": "+expected.getMessage());}
            check(refused&&out.file.length()==0,label);
        }
    }
    public static void main(String[] args)throws Exception{
        check(args.length==1,"library path");
        System.load(args[0]);
        RawDecoder decoder=new RawDecoder();
        byte[] reference=codes(new int[4]);float[] perFrame={63,64,65,66,1023,
            63,64,65,66,64,64,64,67,64,63,65,67};
        try(Scratch a=new Scratch();Scratch b=new Scratch();Scratch c=new Scratch();Scratch out=new Scratch()){
            a.file.write(reference);b.file.write(codes(new int[]{1,0,-1,1}));c.file.write(codes(new int[]{1,-1,0,1}));
            int[] inputs={a.fd(),b.fd(),c.fd()};
            long[] facts=decoder.merge(inputs,out,perFrame);
            check(facts.length==8&&facts[0]>0&&facts[1]==W*H/4,"actual JNI result facts");
            check(Arrays.equals(reference,out.read()),"per-phase JNI data preserved through native fusion");
            decoder.reject(inputs,Arrays.copyOf(perFrame,16),"short per-frame array");
            decoder.reject(inputs,Arrays.copyOf(perFrame,18),"long per-frame array");
            decoder.reject(inputs,new float[26],"oversize array");
            float[] bad=perFrame.clone();bad[5]=64;decoder.reject(inputs,bad,"mismatched reference");
            bad=perFrame.clone();bad[9]=66;decoder.reject(inputs,bad,"excessive drift");
            bad=perFrame.clone();bad[9]=Float.NaN;decoder.reject(inputs,bad,"nonfinite drift");
            check(Arrays.equals(reference,a.read()),"never modify original scratch");
        }
        try(Scratch a=new Scratch();Scratch b=new Scratch();Scratch c=new Scratch();Scratch old=new Scratch();Scratch now=new Scratch()){
            for(Scratch f:new Scratch[]{a,b,c})f.file.write(reference);
            int[] inputs={a.fd(),b.fd(),c.fd()};
            decoder.merge(inputs,old,REFERENCE);
            float[] equal={63,64,65,66,1023,63,64,65,66,63,64,65,66,63,64,65,66};
            decoder.merge(inputs,now,equal);
            check(Arrays.equals(old.read(),now.read()),"legacy and explicit identical black JNI paths bit-equal");
        }
        System.out.println("ACTUAL_JNI_OK original and per-frame shapes, "+W*H+" exact output codes, six invalid array/calibration forms rejected");
    }
}

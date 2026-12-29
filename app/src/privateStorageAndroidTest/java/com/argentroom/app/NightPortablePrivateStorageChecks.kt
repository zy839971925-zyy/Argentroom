// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.content.Context
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.camera.*
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.night.*
import com.argentroom.app.look.*
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.engine.ColorSpace
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID

/** Executed by the real Android test APK in the ordinary sandbox, not Robolectric.
 * Night inputs are explicitly synthetic calibration-controlled Bayer storage
 * fixtures, never represented as a physical sensor photograph or denoise result.
 * The portable input is the independently checksum-pinned CC0 iPhone XS DNG. */
object NightPortablePrivateStorageChecks {
    private const val PUBLIC_SHA="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
    private const val BASE="Argentroom_20260102_030405_006"
    private val plan=NightBurstPlan(3,256,256,"8",11f,6,"0")
    private val io get()=cameraOriginalIo()
    private fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b)
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun sha(f:File)=checkNotNull(f.inputStream().use{cameraPayloadSha256(it,f.length()){true}})
    private fun write(f:File,bytes:ByteArray){
        check(f.createNewFile());FileOutputStream(f).use{it.write(bytes);it.fd.sync()}
    }
    private fun facts(t:Long)=NightExposureFrame(t,10_000_000,800,33_333_333,0f.toBits(),11f.toBits(),
        listOf(2f,1f,1f,2f).map(Float::toBits),List(18){if(it%2==0)0 else 1},true,true)
    private fun request()=SpCameraCaptureFiles.Request("fujifilm_velvia_100","BALANCED",.75f,true,
        appOnly=true,square=false,shotSettings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",
            ColourIntent.CLASSIC,ColorSpace.SRGB,95,FrameSpec(FilmBorder.STRIP_135),false,true,false,
            rawFraming=CameraRawFraming(2f,listOf(plan.width to plan.height),plan.focalMm,true,plan.orientation),
            shutterEvidence=CameraShutterEvidence(CapturePlanRoute.NIGHT_BURST_RAW,true,false,2f,2f,23,23,11f,null)),
        dedicatedRawOnly=true)
    private data class Tag(val id:Int,val type:Int,val count:Int,val bytes:ByteArray)
    private fun b(n:Int)=ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun shorts(id:Int,vararg x:Int)=Tag(id,3,x.size,b(x.size*2).apply{x.forEach{putShort(it.toShort())}}.array())
    private fun longs(id:Int,vararg x:Int)=Tag(id,4,x.size,b(x.size*4).apply{x.forEach{putInt(it)}}.array())
    private fun octets(id:Int,vararg x:Int)=Tag(id,1,x.size,x.map(Int::toByte).toByteArray())
    private fun rational(id:Int,vararg x:Pair<Int,Int>)=Tag(id,5,x.size,b(x.size*8).apply{x.forEach{putInt(it.first);putInt(it.second)}}.array())
    private fun doubles(id:Int,vararg x:Double)=Tag(id,12,x.size,b(x.size*8).apply{x.forEach{putDouble(it)}}.array())
    private fun codes(index:Int)=b((plan.pixels*2).toInt()).apply{
        repeat(plan.pixels.toInt()){putShort((96+(it*17+index*31)%3000).toShort())}
    }.array()
    private fun dng(index:Int):ByteArray{
        val pixels=codes(index)
        val tags=listOf(longs(256,256),longs(257,256),shorts(258,16),shorts(259,1),shorts(262,32803),
            longs(273,0),shorts(274,6),shorts(277,1),longs(278,256),longs(279,pixels.size),shorts(284,1),
            shorts(33421,2,2),octets(33422,0,1,1,2),rational(33434,1 to 100),shorts(34855,800),
            rational(37386,11 to 1),octets(50706,1,4,0,0),octets(50707,1,1,0,0),octets(50710,0,1,2),
            shorts(50711,1),shorts(50713,2,2),shorts(50714,64,64,64,64),longs(50717,4095),
            rational(50721,1 to 1,0 to 1,0 to 1,0 to 1,1 to 1,0 to 1,0 to 1,0 to 1,1 to 1),
            rational(50728,1 to 1,1 to 1,1 to 1),shorts(50778,21),
            doubles(51041,.0001,.0002,.0001,.0002,.0001,.0002)).sortedBy{it.id}
        var offset=8+2+tags.size*12+4
        val payload=(offset+tags.sumOf{if(it.bytes.size>4)it.bytes.size else 0}+7) and -8
        val out=b(payload+pixels.size)
        out.put(73.toByte());out.put(73.toByte());out.putShort(42);out.putInt(8)
        out.putShort(tags.size.toShort())
        for(t in tags){
            out.putShort(t.id.toShort());out.putShort(t.type.toShort());out.putInt(t.count)
            val value=if(t.id==273)b(4).putInt(payload).array() else t.bytes
            if(value.size<=4)out.put(value.copyOf(4)) else {
                out.putInt(offset);val returnAt=out.position()
                out.position(offset);out.put(value);offset+=value.size;out.position(returnAt)
            }
        }
        out.putInt(0);check(offset<=payload);out.position(payload);out.put(pixels)
        return out.array()
    }
    private fun newGroup(app:Context):NightBurstJournal{
        val target=SpCameraStorage.newCapture(app)
        target.recordShutter(request())
        return NightBurstVault.production.create(app,plan,target).also{it.begin();target.discardUncapturedShutter()}
    }
    private fun writeFrame(j:NightBurstJournal,index:Int,step:Int):NightBurstOriginal?=
        j.withFrameWriter(index){stage->
            val bytes=dng(index);val hash=sha(bytes)
            stage.begin();FileOutputStream(stage.part).use{it.write(bytes);it.fd.sync()}
            stage.sealVerified(RawSize(plan.width,plan.height),hash)
            if(step==0)return@withFrameWriter null // interrupted before name publication
            val f=stage.publish(keepProof=true)
            check(sha(f)==hash&&!stage.part.exists())
            if(step==1)return@withFrameWriter null // interrupted before per-frame receipt
            val original=NightBurstOriginal(index,f,hash,f.length(),facts(101L+index))
            j.seal(original);stage.confirmRetained(RawSize(plan.width,plan.height),f.length(),hash)
            check(!stage.exists());original
        }
    private fun proofDirectory(app:Context)=File(app.filesDir,"night-portable-proof").apply{check(isDirectory||mkdirs())}
    private fun fixture(app:Context)=File(app.filesDir,"shared-sources/cc0-camera-fixture.dng")
    private fun packageFile(app:Context)=File(app.filesDir,"shared-sources/cc0-proof.argentroom")
    private fun packageUri(app:Context)=FileProvider.getUriForFile(app,SharedSourceCopies.authority(app),packageFile(app))
    private fun target(app:Context,suffix:Long)=File(SpCameraStorage.directory(app),"${BASE}_$suffix.dng")
    private fun uri(app:Context,suffix:Long)=SpCameraStorage.uriFor(app,target(app,suffix))
    private fun edit()=Presets.toJsonString(ParamsState().apply{filmProfile="fujifilm_velvia_100";exposureCompensationEv=.75f})
    private fun verifyPortable(app:Context,suffix:Long,requireEdit:Boolean=true){
        val f=target(app,suffix);val u=uri(app,suffix)
        check(SpCameraStorage.isRetainedOriginal(app,u)&&sha(f)==PUBLIC_SHA)
        check(app.contentResolver.openInputStream(u)!!.use{cameraPayloadSha256(it,f.length()){true}}==PUBLIC_SHA)
        val key=checkNotNull(Recipes.keyFor(u))
        if(requireEdit){
            check(CameraPortableProject.restoreMissing(app,u))
            check(Recipes.peek(app,key)?.manualRotationDeg==270)
            val live=ParamsState();check(Recipes.load(app,key,live));check(Presets.toJsonString(live)==edit())
            check(SpCaptureShotExif.resolve(app,u,emptyMap())[ExifInterface.TAG_FOCAL_LENGTH]=="65/10")
        }else check(!Recipes.exists(app,key))
    }
    private fun metadata(f:File):Properties=Properties().apply{f.inputStream().use{load(it)}}
    private fun seed(app:Context):String{
        check(System.getProperty("java.vm.name")=="Dalvik")
        val evidence=proofDirectory(app)
        // This exact app UID must observe the original policy failure.
        val a=File(evidence,"hardlink-denied-source");val z=File(evidence,"hardlink-denied-target")
        write(a,byteArrayOf(42))
        val denied=runCatching{Os.link(a.path,z.path)}.exceptionOrNull() as? ErrnoException
        check(denied!=null&&denied.errno in setOf(OsConstants.EACCES,OsConstants.EPERM)&&!z.exists())
        check(a.readBytes().contentEquals(byteArrayOf(42)))
        val j=newGroup(app)
        val originals=(0..2).map{checkNotNull(writeFrame(j,it,2))}
        j.finish(originals,facts(100))
        check(j.recoveredComplete()==originals)
        val sealed=originals.map{NightDngContract.Sealed(it.file,it.sha256)}
        check(NightDngContract.validate(sealed,1).all{it.width==256&&it.height==256&&it.white==4095f})
        val merged=codes(9)
        val receipt=NightDngContract.NativeReceipt(sealed.map{it.sha256},1,256,256,plan.pixels/4,plan.pixels/4,
            listOf(1 to 0,0 to 0,0 to 1),sha(merged))
        val dest=File(j.directory,"merged-v2.dng")
        val derived=NightDngContract.writeNative(sealed,receipt,ByteArrayInputStream(merged),dest)
        check(sha(dest)==derived.sha256&&dest.readBytes().takeLast(merged.size).toByteArray().contentEquals(merged))
        j.recordDerivative(derived,receipt);check(j.recoveredDerivative()==derived)
        check(runCatching{NightDngContract.writeNative(sealed,receipt,ByteArrayInputStream(merged),dest)}.isFailure)
        check(sha(dest)==derived.sha256)
        // Cancel after the first row has actually been read, not before opening the writer.
        var stop=false
        val input=object:ByteArrayInputStream(merged){
            override fun read(data:ByteArray,off:Int,len:Int):Int=super.read(data,off,len).also{stop=true}
        }
        val cancelled=File(j.directory,"cancelled.dng")
        check(runCatching{NightDngContract.writeNative(sealed,receipt,input,cancelled,{stop})}.isFailure)
        check(!cancelled.exists()&&j.directory.listFiles()!!.none{it.name.startsWith(".night-derivative-")})
        // Algorithm 1 is distinct research output; use known normalized codes.
        val floats=b((plan.pixels*4).toInt()).apply{repeat(plan.pixels.toInt()){putFloat(.5f)}}.array()
        val scratch=File(j.directory,"fixture-normalized.bin");write(scratch,floats)
        val legacy=NightDngContract.write(sealed,1,NightDngContract.Sealed(scratch,sha(floats)),File(j.directory,"merged-v1.dng"))
        check(legacy.algorithm==1&&sha(legacy.file)==legacy.sha256)
        check(originals.all{sha(it.file)==it.sha256})
        val beforeName=newGroup(app);writeFrame(beforeName,0,0)
        val beforeReceipt=newGroup(app);writeFrame(beforeReceipt,0,1)
        val evidenceData=Properties().apply{
            setProperty("group",j.directory.name);setProperty("beforeName",beforeName.directory.name)
            setProperty("beforeReceipt",beforeReceipt.directory.name);setProperty("merged",derived.sha256)
        }
        FileOutputStream(File(evidence,"groups.properties")).use{evidenceData.store(it,null);it.fd.sync()}
        // Pinned real open-source camera input: do not substitute the synthetic burst file.
        val fixture=fixture(app);check(fixture.isFile&&sha(fixture)==PUBLIC_SHA)
        val pack=packageFile(app);check(pack.createNewFile())
        val m=CameraProjectCodec.Manifest("$BASE.dng",fixture.length(),PUBLIC_SHA,
            CameraProjectCodec.Edit(CameraProjectCodec.RecipeState.EDITED,edit(),270),
            mapOf(ExifInterface.TAG_FOCAL_LENGTH to "65/10"))
        FileOutputStream(pack).use{out->fixture.inputStream().use{CameraProjectCodec.write(out,m,it,{true})};out.fd.sync()}
        val u=packageUri(app)
        val normal=CameraPortableProject.restoreVerified(app,u,nextSuffix={10101})
        check(normal.source==uri(app,10101)&&normal.workingEditReady);verifyPortable(app,10101)
        // Three real conflict kinds: an old complete original, a prior .bak
        // recipe generation, and the ordinary camera's live reserved stem.
        val old=target(app,20001);write(old,byteArrayOf(73,73,42,0,5))
        val backup=File(File(SpCameraStorage.directory(app),"portable-recipes"),"${BASE}_20002.dng.json.bak")
        check(backup.parentFile!!.isDirectory);val stale="previous receipt".toByteArray();write(backup,stale)
        val camera=SpCameraCaptureFiles(SpCameraStorage.directory(app),"${BASE}_20003")
        camera.prepare();check(camera.reserveStem())
        val orphanKey=checkNotNull(Recipes.keyFor(uri(app,20005)))
        val orphan=File(Recipes.directory(app),"$orphanKey.json.bak")
        write(orphan,"old working edit generation".toByteArray())
        val seq=listOf<Long>(20001,20002,20003,20005,20004).iterator()
        val next=CameraPortableProject.restoreVerified(app,u,nextSuffix={seq.next()})
        check(next.source==uri(app,20004));verifyPortable(app,20004)
        check(old.readBytes().contentEquals(byteArrayOf(73,73,42,0,5))&&backup.readBytes().contentEquals(stale))
        check(!camera.reserveStem()&&orphan.readText()=="old working edit generation")
        // A pre-publish cancel rolls back only this new candidate, not old data.
        var current=true
        check(runCatching{CameraPortableProject.restoreVerified(app,u,{current},progress={if(it.stage==CameraProjectRestoreStage.PUBLISH)current=false},nextSuffix={30001})}.isFailure)
        check(!target(app,30001).exists())
        check(File(SpCameraStorage.directory(app),"portable-recipes").listFiles()!!.none{it.name.contains("_30001.")})
        // A real rename followed by an injected directory-sync failure must
        // preserve the exact original and its recovery receipt.
        check(runCatching{CameraPortableProject.restoreVerified(app,u,nextSuffix={30002},
            publicationSync={throw IOException("injected sync interruption after rename")})}.isFailure)
        verifyPortable(app,30002,requireEdit=false)
        check(sha(fixture)==PUBLIC_SHA)
        return "NIGHT_PORTABLE_SEED: PASS hardlink errno=${denied.errno}; complete3; native and legacy derivative; partial writer proofs; real CC0 restore/cancel/conflicts/post-rename-sync\n"
    }
    private fun killAfterPublish(app:Context):String{
        CameraPortableProject.restoreVerified(app,packageUri(app),nextSuffix={30003},afterPublish={
            verifyPortable(app,30003,requireEdit=false)
            val marker=File(proofDirectory(app),"kill-ready.properties")
            FileOutputStream(marker).use { out ->
                Properties().apply {
                    setProperty("pid",Process.myPid().toString())
                    setProperty("sha",sha(target(app,30003)))
                }.store(out,null)
                out.fd.sync()
            }
            io.syncDirectory(checkNotNull(marker.parentFile))
            // Actual interruption, no finally or working-recipe install.
            Process.killProcess(Process.myPid())
            throw AssertionError("process kill returned")
        })
        error("unexpected successful return")
    }
    private fun recover(app:Context):String{
        val props=metadata(File(proofDirectory(app),"groups.properties"))
        val vault=NightBurstVault.production
        fun find(key:String)=vault.list(app).single{it.id.toString()==props.getProperty(key)}
        val full=find("group")
        val d=checkNotNull(full.journal.recoveredDerivative())
        check(d.sha256==props.getProperty("merged")&&sha(d.file)==d.sha256)
        check(full.journal.recoveredComplete()!!.map{it.sha256}==(0..2).map{sha(dng(it))})
        for(key in listOf("beforeName","beforeReceipt")){
            val group=find(key)
            val recovered=group.journal.recoveredRetainedFiles().single()
            check(recovered.sha256==sha(dng(0))&&sha(recovered.file)==recovered.sha256)
            check(group.journal.recoveredOriginals().isEmpty()&&group.journal.recoveredComplete()==null)
            val opened=vault.openForEditor(app,group.id,0){false}
            check(SpCameraStorage.isRetainedOriginal(app,opened))
            check(app.contentResolver.openInputStream(opened)!!.use{cameraPayloadSha256(it,recovered.bytes){true}}==recovered.sha256)
            check(SpCameraStorage.retainedShutter(app,opened)?.shotSettings?.shutterEvidence?.plan==CapturePlanRoute.NIGHT_RAW_FRAME)
            check(sha(recovered.file)==recovered.sha256)
        }
        val derivative=vault.openForEditor(app,full.id,null){false}
        check(app.contentResolver.openInputStream(derivative)!!.use{cameraPayloadSha256(it,d.file.length()){true}}==d.sha256)
        verifyPortable(app,10101);verifyPortable(app,20004)
        verifyPortable(app,30002,requireEdit=false);verifyPortable(app,30002)
        val killed=metadata(File(proofDirectory(app),"kill-ready.properties"))
        check(killed.getProperty("pid").toInt()!=Process.myPid()&&killed.getProperty("sha")==PUBLIC_SHA)
        verifyPortable(app,30003,requireEdit=false);verifyPortable(app,30003)
        // Legacy v1 projects without the later identity hint remain exact.
        val oldIdentity=File(File(SpCameraStorage.directory(app),"portable-identities"),"${BASE}_10101.dng.sha")
        check(oldIdentity.length()==130L&&oldIdentity.delete())
        val manifest=packageFile(app).inputStream().use{input->
            CameraProjectCodec.read(input,{CameraProjectCodec.discardOutput()}){true}.manifest
        }
        val indexed=CameraPortableProject.restoredIndex(app)
        check(uri(app,10101) in indexed.candidates(manifest))
        val index=CameraPortableProject.RestoredIndex(app,linkedMapOf()).apply{record(manifest,uri(app,10101))}
        val duplicate=CameraPortableProject.restoreVerified(app,packageUri(app),previous=index)
        check(duplicate.alreadyRestored&&duplicate.source==uri(app,10101))
        check(sha(fixture(app))==PUBLIC_SHA)
        return "NIGHT_PORTABLE_RECOVER: PASS actual process restart; both partial paths; derivative separate; exact editing; sync-fault&kill receipts; legacy identity duplicate\n"
    }
    @JvmStatic fun run(app:Context,phase:String):String=when(phase){
        "seed"->seed(app)
        "kill"->killAfterPublish(app)
        "recover"->recover(app)
        else->error("invalid private storage proof")
    }
}

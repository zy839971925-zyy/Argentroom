// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import Argentroom

final class CameraCapturePolicyTests:XCTestCase{
    func testSessionGateUsesActualRunningAndInterruptionInsteadOfWindowSize(){
        for wanted in [false,true]{
            for running in [false,true]{
                for interrupted in [false,true]{
                    for capture in [false,true]{
                        for exposure in [false,true]{
                            for failed in [false,true]{
                                let gate=CameraSessionGate(wanted:wanted,running:running,interrupted:interrupted,
                                    capturePending:capture,exposurePending:exposure,runtimeFailure:failed)
                                let clear=wanted && !interrupted && !capture && !exposure
                                XCTAssertEqual(gate.operable,clear && running && !failed)
                                XCTAssertEqual(gate.mayStart,clear && !running && !failed)
                                XCTAssertEqual(gate.mayRetry,clear && (failed || !running))
                            }
                        }
                    }
                }
            }
        }
    }

    func testInterruptionAndMediaRecoveryMustNotRestartInflightOriginalOrDismissedCamera(){
        func gate(_ wanted:Bool,_ running:Bool,_ paused:Bool,_ shutter:Bool,_ failure:Bool=false)->CameraSessionGate{
            CameraSessionGate(wanted:wanted,running:running,interrupted:paused,capturePending:shutter,
                exposurePending:false,runtimeFailure:failure)
        }
        XCTAssertTrue(gate(true,true,false,false).operable)
        XCTAssertFalse(gate(true,true,true,false).operable) // interruption can leave isRunning true
        XCTAssertFalse(gate(true,false,true,false).mayStart)
        XCTAssertFalse(gate(true,false,false,true).mayStart) // archive callback still pending
        XCTAssertFalse(gate(true,false,false,true,true).mayRetry)
        XCTAssertTrue(gate(true,false,false,false).mayStart)
        XCTAssertFalse(gate(false,false,false,false).mayStart)
        XCTAssertFalse(gate(true,true,false,false,true).operable)
        XCTAssertTrue(gate(true,true,false,false,true).mayRetry)
    }
    func testShutterFreezesVisibleLensFormatGeometryAndExposure() {
        let size=CameraPhotoSize(width:4032,height:3024)
        let intent=CameraShutterIntent(generation:17,lensID:"main",source:"raw",maximum:size,exposure:-0.67,angle:89.8)
        XCTAssertTrue(intent.matches(generation:17,lensID:"main",source:"raw",maximum:size,exposure:-0.67))
        XCTAssertFalse(intent.matches(generation:18,lensID:"main",source:"raw",maximum:size,exposure:-0.67))
        XCTAssertFalse(intent.matches(generation:17,lensID:"tele",source:"raw",maximum:size,exposure:-0.67))
        XCTAssertFalse(intent.matches(generation:17,lensID:"main",source:"jpeg",maximum:size,exposure:-0.67))
        XCTAssertFalse(intent.matches(generation:17,lensID:"main",source:"raw",maximum:nil,exposure:-0.67))
        XCTAssertFalse(intent.matches(generation:17,lensID:"main",source:"raw",maximum:size,exposure:0))
        XCTAssertFalse(intent.matches(generation:17,lensID:"main",source:"raw",maximum:size,exposure:.nan))
        XCTAssertFalse(intent.matches(generation:17,lensID:"main",source:"raw",maximum:size,exposure:nil))
        XCTAssertEqual(intent.rotationCandidates,[89.8,90])
        for (angle,candidates) in [(360.0,[0.0]),(0,[0]),(359.8,[359.8,0]),(-1,[]),(.nan,[])]{
            let next=CameraShutterIntent(generation:17,lensID:"main",source:"raw",maximum:size,exposure:nil,angle:angle)
            XCTAssertEqual(next.rotationCandidates,candidates)
            XCTAssertEqual(next.valid,!candidates.isEmpty)
        }
    }
    func testRealAdvertisedDimensionsOnlyAndOutputMaximum(){
        let a=CameraPhotoSize(width:4032,height:3024),b=CameraPhotoSize(width:5712,height:4284),c=CameraPhotoSize(width:8064,height:6048)
        let invalid=CameraPhotoSize(width:0,height:6048),otherAspect=CameraPhotoSize(width:6400,height:8000)
        // A 12/24/48 MP capable active format still cannot request 48 MP
        // from an output configured with a 24 MP maximum. Nothing is inferred
        // from device names or from a similar (but unadvertised) pixel count.
        XCTAssertEqual(CameraPhotoSize.allowed([c,b,a,b,invalid,otherAspect],output:b),[a,b])
        XCTAssertEqual(CameraPhotoSize.allowed([c,b,a,a,otherAspect],output:c),[a,b,c])
        XCTAssertEqual(CameraPhotoSize.allowed([a],output:nil),[])
        XCTAssertEqual(CameraPhotoSize.allowed([a],output:invalid),[])
        XCTAssertEqual(CameraPhotoSize.allowed([c],output:a),[])
        XCTAssertEqual(CameraPhotoSize.allowed([CameraPhotoSize(width:4033,height:3024)],output:a),[])
        XCTAssertEqual(a.exact,"4032 × 3024")
        XCTAssertEqual(c.pixels,48_771_072)
        XCTAssertNil(CameraPhotoSize.validValue(invalid))
    }
    func testExposureLimitsFiniteAndResetWithoutPromisingActualExposure(){
        XCTAssertNil(CameraExposureRange(minimum:.nan,maximum:2,current:0))
        XCTAssertNil(CameraExposureRange(minimum:0,maximum:0,current:0))
        XCTAssertNil(CameraExposureRange(minimum:-1,maximum:1,current:.infinity))
        let range=CameraExposureRange(minimum:-1.25,maximum:0.5,current:0.4)!
        XCTAssertEqual(range.clamped(2),0.5);XCTAssertEqual(range.clamped(-3),-1.25)
        XCTAssertNil(range.clamped(.nan));XCTAssertNil(range.step(2))
        XCTAssertEqual(range.step(1),0.5);XCTAssertEqual(range.step(-1)!,0.4-1.0/3.0,accuracy:0.0001)
        XCTAssertTrue(range.canIncrease);XCTAssertTrue(range.canDecrease)
        XCTAssertNil(CameraExposureRange(minimum:-1,maximum:0.5,current:17))
        let near=CameraExposureRange(minimum:-1,maximum:0.5,current:0.5001)!
        XCTAssertEqual(near.current,0.5);XCTAssertFalse(near.canIncrease)
        XCTAssertEqual(CameraExposureRange.label(-0.001),"+0.0 EV")
    }
    func testReportedCaptureDimensionsRemainIndependentOfRequestAndOldReceiptStillOpens()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        defer{try? FileManager.default.removeItem(at:root)}
        let sources=root.appendingPathComponent("originals"),receipts=root.appendingPathComponent("receipts")
        let data=try Raster.sampleChart().jpeg()
        let requested=CameraPhotoSize(width:8064,height:6048),resolved=CameraPhotoSize(width:4032,height:3024)
        let metadata=CameraCaptureEvidence(requestedMaximum:requested,resolved:resolved,exposureTarget:-0.67,rotationDegrees:89.8)
        let entry=try CameraOriginalStore.archive(data,requested:.appleProRAW,providerRaw:false,directory:sources,receiptDirectory:receipts,capture:metadata)
        XCTAssertEqual(entry.receipt?.capture,metadata)
        XCTAssertEqual(entry.container,.jpeg);XCTAssertTrue(entry.receipt?.note?.contains("实际返回 JPEG") == true)
        XCTAssertTrue(entry.canOpen);XCTAssertFalse(entry.autoOpenMatchesShutter)
        XCTAssertTrue(metadata.description.contains("实际拍摄旋转 89.8°"))
        var oldMetadata=try XCTUnwrap(JSONSerialization.jsonObject(with:JSONEncoder().encode(metadata)) as? [String:Any])
        oldMetadata.removeValue(forKey:"rotationDegrees")
        XCTAssertNil(try JSONDecoder().decode(CameraCaptureEvidence.self,from:JSONSerialization.data(withJSONObject:oldMetadata)).rotationDegrees)
        XCTAssertTrue(metadata.description.contains("请求上限 8064 × 6048"));XCTAssertTrue(metadata.description.contains("相机实际回调 4032 × 3024"))
        XCTAssertNotEqual(metadata.requestedMaximum,metadata.resolved)
        let file=receipts.appendingPathComponent(entry.id.uuidString+".json")
        var json=try XCTUnwrap(JSONSerialization.jsonObject(with:Data(contentsOf:file)) as? [String:Any])
        // Original version-1 receipts did not contain `capture`. Their SHA
        // and source identity remain valid; the new UI must not invent values.
        json.removeValue(forKey:"capture")
        try JSONSerialization.data(withJSONObject:json).write(to:file,options:.atomic)
        let restored=try XCTUnwrap(CameraOriginalStore.list(directory:sources,receiptDirectory:receipts).first)
        XCTAssertEqual(restored.state,.sealed);XCTAssertNil(restored.receipt?.capture)
        guard case .jpeg(let same)=try CameraOriginalStore.open(restored,receiptDirectory:receipts) else{XCTFail();return}
        XCTAssertEqual(same,data);XCTAssertEqual(try Data(contentsOf:entry.url),data)
        // Invalid sensor metadata cannot destroy an otherwise valid original.
        let bad=CameraCaptureEvidence(requestedMaximum:CameraPhotoSize(width:-1,height:5),resolved:resolved,exposureTarget:.nan)
        XCTAssertFalse(bad.valid)
        let retained=try CameraOriginalStore.archive(data,requested:.jpeg,providerRaw:false,directory:sources,receiptDirectory:receipts,capture:bad)
        XCTAssertNil(retained.receipt?.capture);XCTAssertEqual(try Data(contentsOf:retained.url),data)
        XCTAssertTrue(retained.autoOpenMatchesShutter)
    }
}

import XCTest
@testable import Argentroom

final class PhotoLibraryRawTests:XCTestCase{
    func testRawPlusJPEGChoosesActualOriginal(){
        let jpeg=PhotoLibraryRaw.Resource(kind:.photo,uti:"public.jpeg",filename:"DSC0001.JPG")
        let raw=PhotoLibraryRaw.Resource(kind:.alternatePhoto,uti:"com.sony.arw-raw-image",filename:"DSC0001.ARW")
        let generated=PhotoLibraryRaw.Resource(kind:.other,uti:"com.adobe.raw-image",filename:"edited.dng")
        XCTAssertEqual(PhotoLibraryRaw.select([jpeg,generated,raw]),2)
        XCTAssertEqual(PhotoLibraryRaw.select([raw,jpeg]),0)
        XCTAssertNil(PhotoLibraryRaw.select([jpeg,generated]))
    }
    func testTypedDisplayImageWithCameraSuffixCannotDisplaceTheSensorOriginal(){
        let raw=PhotoLibraryRaw.Resource(kind:.alternatePhoto,uti:"public.data",filename:"IMG_0138.DnG")
        for uti in ["public.jpeg","public.heic","public.png"]{
            let rendered=PhotoLibraryRaw.Resource(kind:.photo,uti:uti,filename:"IMG_0138.DNG")
            XCTAssertNil(PhotoLibraryRaw.select([rendered]))
            XCTAssertEqual(PhotoLibraryRaw.select([rendered,raw]),1)
        }
    }
    func testAdvertisedRawNeverFallsBackToPickerJPEG(){
        for known in [nil,false,true] as [Bool?]{
            XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:true,hasIdentifier:false,authorizedRaw:known),.requireFiles)
            XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:true,hasIdentifier:true,authorizedRaw:known),.originalRaw(requestAccess:true))
        }
    }
    func testGenericPickerUsesDiscoveredRawWithoutRequestingNewPermission(){
        XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:false,hasIdentifier:true,authorizedRaw:true),.originalRaw(requestAccess:false))
        for known in [nil,false] as [Bool?]{
            XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:false,hasIdentifier:true,authorizedRaw:known),.pickerCurrent)
        }
        XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:false,hasIdentifier:false,authorizedRaw:true),.pickerCurrent)
    }
    func testPrimaryRawPreferredAndUnknownMimeUsesKnownExtension(){
        let primary=PhotoLibraryRaw.Resource(kind:.photo,uti:"public.data",filename:"photo.CR3")
        let alternate=PhotoLibraryRaw.Resource(kind:.alternatePhoto,uti:"public.data",filename:"photo.ARW")
        XCTAssertEqual(PhotoLibraryRaw.select([alternate,primary]),1)
    }
}

#if targetEnvironment(simulator)
import Photos

/// Opt-in integration test for a disposable, pre-authorized simulator.
/// Uses only a pinned public fixture in a newly created simulator. The
/// runner discards that simulator; no PhotoKit deletion prompts or user assets.
/// It exercises PhotoKit's actual resource storage/readback, not a fake
/// provider. Selecting a real item in the system picker is a separate UI test.
final class PhotoLibraryRawIntegrationTests:XCTestCase{
    func testSelectedPairedOriginalAndOrdinaryJPEG()async throws{
        try XCTSkipUnless(ProcessInfo.processInfo.environment["ARGENTROOM_PHOTOKIT_PAIR_TEST"]=="1",
            "Run explicitly in a disposable simulator with Photos read/write pre-granted")
        XCTAssertEqual(PHPhotoLibrary.authorizationStatus(for:.readWrite),.authorized)
        guard PHPhotoLibrary.authorizationStatus(for:.readWrite) == .authorized else{return}
        let fixture=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",
            withExtension:"dng",subdirectory:"Fixtures"))
        let source=try RawDocument.importFile(fixture)
        let expected="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        XCTAssertEqual(source.sha256,expected)
        let assets=try XCTUnwrap(Bundle.main.resourceURL?.appendingPathComponent("spektra"))
        let engine=try NativeRenderer(directory:assets)
        // The companion is generated from the exact public DNG; it is not
        // passed off as the camera's original JPEG.
        let linear=try await engine.decodeRaw(source,preview:false,pixelCeiling:12_500_000)
        let reference=try await engine.reference(linear)
        let jpeg=try reference.jpeg()

        let (pair,ordinary)=try await createPairAndControl(raw:fixture,jpeg:jpeg)
        XCTAssertEqual(PhotoLibraryRaw.authorizedOriginalExists(pair),true)
        XCTAssertEqual(PhotoLibraryRaw.authorizedOriginalExists(ordinary),false)
        XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:false,hasIdentifier:true,
            authorizedRaw:PhotoLibraryRaw.authorizedOriginalExists(pair)),.originalRaw(requestAccess:false))
        XCTAssertEqual(PhotoLibraryRaw.route(advertisedRaw:false,hasIdentifier:true,
            authorizedRaw:PhotoLibraryRaw.authorizedOriginalExists(ordinary)),.pickerCurrent)
        let recovered=try await PhotoLibraryRaw.copySelectedAsset(pair,requestAccess:false)
        XCTAssertEqual(recovered.sha256,expected)
        XCTAssertEqual(try Data(contentsOf:recovered.url),try Data(contentsOf:fixture))
        do{
            _=try await PhotoLibraryRaw.copySelectedAsset(ordinary,requestAccess:false)
            XCTFail("A JPEG-only asset must not be accepted as a RAW original")
        }catch{}
    }

    private func createPairAndControl(raw:URL,jpeg:Data)async throws->(String,String){
        var pairIdentifier:String?,ordinaryIdentifier:String?
        try await PHPhotoLibrary.shared().performChanges{
            let pair=PHAssetCreationRequest.forAsset()
            // Reproduce the JPEG-first pair that a generic picker can hide.
            pair.addResource(with:.photo,data:jpeg,options:nil)
            pair.addResource(with:.alternatePhoto,fileURL:raw,options:nil)
            pairIdentifier=pair.placeholderForCreatedAsset?.localIdentifier
            let ordinary=PHAssetCreationRequest.forAsset()
            ordinary.addResource(with:.photo,data:jpeg,options:nil)
            ordinaryIdentifier=ordinary.placeholderForCreatedAsset?.localIdentifier
        }
        return (try XCTUnwrap(pairIdentifier),try XCTUnwrap(ordinaryIdentifier))
    }
}
#endif

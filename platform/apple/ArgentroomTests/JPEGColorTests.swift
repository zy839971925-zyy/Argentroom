// Argentroom JPEG ingress acceptance test. GPL-3.0-or-later.
import XCTest
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers
@testable import Argentroom

final class JPEGColorTests: XCTestCase {
    // Left red, right midgray. EXIF 6 rotates clockwise, putting red on top.
    static func fixture(_ name: CFString) throws -> Data {
        let cs = try XCTUnwrap(CGColorSpace(name: name))
        var rgba = [UInt8]()
        for _ in 0..<48 {
            for x in 0..<96 {
                rgba += x < 48 ? [255,0,0,255] : [128,128,128,255]
            }
        }
        let provider = try XCTUnwrap(CGDataProvider(data: Data(rgba) as CFData))
        let info = CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue).union(.byteOrder32Big)
        let img = try XCTUnwrap(CGImage(width: 96, height: 48, bitsPerComponent: 8,
                                        bitsPerPixel: 32, bytesPerRow: 384, space: cs,
                                        bitmapInfo: info, provider: provider, decode: nil,
                                        shouldInterpolate: false, intent: .relativeColorimetric))
        let out = NSMutableData()
        let dst = try XCTUnwrap(CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil))
        let props: [CFString: Any] = [kCGImagePropertyOrientation: 6,
                                     kCGImageDestinationLossyCompressionQuality: 1.0]
        CGImageDestinationAddImage(dst, img, props as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(dst))
        return out as Data
    }

    private func fixture(_ name:CFString)throws->Data{try Self.fixture(name)}

    func testP3OrientationAndTransfer() throws {
        let data = try fixture(CGColorSpace.displayP3)
        XCTAssertFalse(Raster.isRawData(data))
        for edge in [96, 48] {
            for _ in 0..<20 {
                try autoreleasepool {
                    let raster = try Raster.decode(data, pixelCeiling: 4608, edgeCeiling: edge)
                    XCTAssertEqual(raster.width, edge/2)
                    XCTAssertEqual(raster.height, edge)
                    guard case let .linear(frame)? = raster.jpegInput else {
                        XCTFail("P3 profile lost or silently clipped")
                        return
                    }
                    try frame.withRenderBuffer(creative:NativeCreativeWB(),disposable:false){rgb,prepared,preparedTurn in
                        XCTAssertEqual(preparedTurn,0)
                        XCTAssertFalse(prepared)
                        let red = 3*((raster.height/4)*raster.width + raster.width/2)
                        let gray = 3*((3*raster.height/4)*raster.width + raster.width/2)
                        guard gray+2 < rgb.count else { return XCTFail("short frame") }
                        XCTAssertEqual(rgb[red], 0.63169, accuracy: 0.023)
                        XCTAssertEqual(rgb[red+1], 0.08320, accuracy: 0.009)
                        XCTAssertLessThan(rgb[red+2], 0)
                        for c in 0..<3 {
                            XCTAssertEqual(rgb[gray+c], 0.21586, accuracy: 0.012)
                        }
                    }
                }
            }
        }
    }

    func testEvictedWideGamutReferenceCannotBeRenderedAsSource() async throws {
        let data=try Self.fixture(CGColorSpace.displayP3)
        let source=try Raster.decode(data,pixelCeiling:4608,edgeCeiling:96)
        XCTAssertTrue(source.usesBorrowedLinearBuffer)
        let reference=source.referenceOnly()
        XCTAssertEqual(reference.pixels,source.pixels)
        XCTAssertEqual(reference.width,source.width);XCTAssertEqual(reference.height,source.height)
        XCTAssertNotNil(reference.image)
        XCTAssertFalse(reference.usesBorrowedLinearBuffer);XCTAssertFalse(reference.renderInputAvailable)
        let dir=try XCTUnwrap(Bundle.main.resourceURL?.appendingPathComponent("spektra"))
        let renderer=try NativeRenderer(directory:dir)
        do{_ = try await renderer.render(reference,recipe:Recipe());XCTFail("reference was rendered as source")}
        catch{XCTAssertTrue(error.localizedDescription.contains("仅供比较"))}
    }
    func testActualJPEGDevelopment() async throws {
        let dir = try XCTUnwrap(Bundle.main.resourceURL?.appendingPathComponent("spektra"))
        let renderer = try NativeRenderer(directory: dir)
        var recipe = Recipe()
        recipe.autoExposure = false
        recipe.halo = 0
        var results = [Data]()
        for name in [CGColorSpace.sRGB, CGColorSpace.displayP3] {
            let src = try Raster.decode(fixture(name), pixelCeiling: 4608, edgeCeiling: 96)
            XCTAssertNotNil(src.jpegInput)
            let result = try await renderer.render(src, recipe: recipe)
            XCTAssertEqual(result.width, 48)
            XCTAssertEqual(result.height, 96)
            XCTAssertNil(result.jpegInput)
            results.append(result.pixels)
        }
        XCTAssertNotEqual(results[0], results[1])
    }

    func testWideJPEGRenderOnlyAvoidsUnneededSDRWithoutChangingAnyPixels() async throws {
        let dir=try XCTUnwrap(Bundle.main.resourceURL?.appendingPathComponent("spektra"))
        let renderer=try NativeRenderer(directory:dir)
        let p3=try fixture(CGColorSpace.displayP3)
        let visible=try Raster.decode(p3,pixelCeiling:4608,edgeCeiling:96)
        let renderOnly=try Raster.decode(p3,pixelCeiling:4608,edgeCeiling:96,includeReference:false)
        XCTAssertEqual(visible.width,renderOnly.width);XCTAssertEqual(visible.height,renderOnly.height)
        XCTAssertNotNil(visible.image);XCTAssertTrue(renderOnly.pixels.isEmpty);XCTAssertNil(renderOnly.image)
        XCTAssertThrowsError(try renderOnly.jpeg()) // never publish an absent reference
        guard case .linear(let a)?=visible.jpegInput,case .linear(let b)?=renderOnly.jpegInput else{XCTFail("wide input lost");return}
        let x=try a.withRenderBuffer(creative:NativeCreativeWB(),disposable:false){rgb,_,_ in Data(bytes:rgb.baseAddress!,count:rgb.count*MemoryLayout<Float>.size)}
        let y=try b.withRenderBuffer(creative:NativeCreativeWB(),disposable:false){rgb,_,_ in Data(bytes:rgb.baseAddress!,count:rgb.count*MemoryLayout<Float>.size)}
        XCTAssertEqual(x,y) // actual FP32 bits, including out-of-sRGB red
        for fast in [true,false]{
            var recipe=Recipe();recipe.fast=fast;recipe.autoExposure=false
            let old=try await renderer.render(visible,recipe:recipe)
            let new=try await renderer.render(renderOnly,recipe:recipe)
            XCTAssertEqual(old.pixels,new.pixels);XCTAssertEqual(old.width,new.width);XCTAssertEqual(old.height,new.height)
        }
        let srgb=try fixture(CGColorSpace.sRGB)
        let s1=try Raster.decode(srgb,pixelCeiling:4608,edgeCeiling:96)
        let s2=try Raster.decode(srgb,pixelCeiling:4608,edgeCeiling:96,includeReference:false)
        XCTAssertEqual(s1.pixels,s2.pixels);XCTAssertNotNil(s2.image) // required actual byte input is retained
        let old=try await renderer.render(s1,recipe:Recipe()),new=try await renderer.render(s2,recipe:Recipe())
        XCTAssertEqual(old.pixels,new.pixels)
    }

    func testCreativeWhiteBalanceColorManagedJPEGAndDisposableProof() async throws {
        let dir=try XCTUnwrap(Bundle.main.resourceURL?.appendingPathComponent("spektra"))
        let renderer=try NativeRenderer(directory:dir)
        for name in [CGColorSpace.sRGB,CGColorSpace.displayP3] {
            let image=try fixture(name)
            let visible=try Raster.decode(image,pixelCeiling:4608,edgeCeiling:96)
            let reference=visible.pixels
            var neutral=Recipe();neutral.creativeWhiteBalance=NativeCreativeWB();neutral.autoExposure=false
            var warm=neutral;warm.creativeWhiteBalance=NativeCreativeWB(temperature:35,tint:-20)
            let before=try await renderer.render(visible,recipe:neutral)
            let adjusted=try await renderer.render(visible,recipe:warm)
            XCTAssertNotEqual(before.pixels,adjusted.pixels)
            XCTAssertEqual(visible.pixels,reference)
            let after=try await renderer.render(visible,recipe:neutral)
            XCTAssertEqual(before.pixels,after.pixels)
            let dedicated=try Raster.decode(image,pixelCeiling:4608,edgeCeiling:96,includeReference:false)
            try await renderer.prepareCreative(dedicated,recipe:warm)
            try await renderer.prepareCreative(dedicated,recipe:warm)
            let prepared=try await renderer.render(dedicated,recipe:warm)
            XCTAssertEqual(adjusted.pixels,prepared.pixels)
            if dedicated.usesBorrowedLinearBuffer{
                do{_ = try await renderer.render(dedicated,recipe:neutral);XCTFail("prepared mismatched input reused")}
                catch{}
                let disposable=try Raster.decode(image,pixelCeiling:4608,edgeCeiling:96,includeReference:false)
                let once=try await renderer.render(disposable,recipe:warm,disposable:true)
                XCTAssertEqual(once.pixels,adjusted.pixels)
                XCTAssertFalse(disposable.renderInputAvailable)
                do{_ = try await renderer.render(disposable,recipe:warm);XCTFail("consumed input reused")}
                catch{}
            }
        }
        let legacy=Raster.sampleChart()
        let base=try await renderer.render(legacy,recipe:Recipe())
        var w=Recipe();w.creativeWhiteBalance=NativeCreativeWB(temperature:35,tint:-20)
        let dormant=try await renderer.render(legacy,recipe:w)
        XCTAssertEqual(base.pixels,dormant.pixels)
    }

}

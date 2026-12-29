// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import Argentroom

final class NativeOpticalRevisionTests:XCTestCase{
    private func fixture()throws->String{
        let file=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"android-optical-legacy",withExtension:"json",subdirectory:"Fixtures"))
        return try String(contentsOf:file,encoding:.utf8)
    }
    func testFreshAndHistoricallyAbsentRecipeAreDifferentExplicitVersions()throws{
        let fresh=Recipe()
        XCTAssertEqual(fresh.printOptics,.fresh)
        var serialized=try XCTUnwrap(JSONSerialization.jsonObject(with:JSONEncoder().encode(fresh)) as? [String:Any])
        serialized.removeValue(forKey:"printOptics")
        let historical=try JSONDecoder().decode(Recipe.self,from:JSONSerialization.data(withJSONObject:serialized))
        XCTAssertNil(historical.printOptics)
        XCTAssertEqual(historical.resolvedPrintOptics,NativePrintOptics())
        historical.withNativeOptions{
            XCTAssertEqual($0.lens_blur_model,0);XCTAssertEqual($0.print_midgray_model,0)
            XCTAssertEqual($0.film_gamma,1);XCTAssertEqual($0.print_gamma,1)
        }
        fresh.withNativeOptions{
            XCTAssertEqual($0.lens_blur_model,1);XCTAssertEqual($0.print_midgray_model,1)
        }
        var invalid=fresh;invalid.printOptics?.midgrayModel=2
        XCTAssertThrowsError(try StudioLookStore.validate(invalid))
    }
    func testAndroidActualManifestVersionedProjectionAndOnlyExplicitTokens()throws{
        let original=try fixture().replacingOccurrences(of:"\"lensBlur\":0,\"diffusion\"",with:"\"lensBlur\":12.25,\"diffusion\"")
        let parent=Data(original.utf8)
        let info=try CameraProjectTransfer.projection(parent)
        var current=try CameraProjectTransfer.mappedRecipe(info)
        XCTAssertEqual(current.printOptics,NativePrintOptics(lensMicrometers:12.25))
        // Film-only EV change from a historic projection must not enable
        // the dormant stored radius or add either revision token.
        current.filmEV=1.75
        let ev=try CameraProjectTransfer.derivedManifest(parent,current:current,uprightWidth:4032,uprightHeight:3024)
        XCTAssertEqual(String(decoding:ev,as:UTF8.self),original.replacingOccurrences(of:"\"exposureCompensationEv\":0.5",with:"\"exposureCompensationEv\":1.75"))
        current.filmEV=0.5
        current.printOptics?.activateLens();current.printOptics?.midgrayModel=1
        current.printOptics?.filmGamma=0.75;current.printOptics?.paperGamma=1.25
        let updated=try CameraProjectTransfer.derivedManifest(parent,current:current,uprightWidth:4032,uprightHeight:3024)
        let reopened=try CameraProjectTransfer.mappedRecipe(CameraProjectTransfer.projection(updated))
        XCTAssertEqual(reopened.printOptics,current.printOptics)
        XCTAssertEqual(reopened.rawSettings,current.rawSettings)
        XCTAssertEqual(try CameraProjectTransfer.sourceIdentity(updated).0,try CameraProjectTransfer.sourceIdentity(parent).0)
        let expected=original.replacingOccurrences(of:"\"paperGrade\":\"2\"}",with:"\"paperGrade\":\"2\",\"lensBlurModelVersion\":1}")
            .replacingOccurrences(of:"\"extendedDynamicRange\":false}",with:"\"extendedDynamicRange\":false,\"midgrayReferenceModelVersion\":1}")
            .replacingOccurrences(of:"\"filmGammaFactor\":1",with:"\"filmGammaFactor\":0.75")
            .replacingOccurrences(of:"\"printGammaFactor\":1",with:"\"printGammaFactor\":1.25")
        XCTAssertEqual(String(decoding:updated,as:UTF8.self),expected)
        reopened.withNativeOptions{
            XCTAssertEqual($0.enlarger_lens_blur_um,12.25)
            XCTAssertEqual($0.lens_blur_model,1);XCTAssertEqual($0.print_midgray_model,1)
            XCTAssertEqual($0.film_gamma,0.75);XCTAssertEqual($0.print_gamma,1.25)
        }
        var legacy=reopened;legacy.printOptics=nil;legacy.filmEV=1.75
        XCTAssertThrowsError(try CameraProjectTransfer.derivedManifest(updated,current:legacy,uprightWidth:4032,uprightHeight:3024))
        let unknown=Data(expected.replacingOccurrences(of:"\"midgrayReferenceModelVersion\":1",with:"\"midgrayReferenceModelVersion\":9").utf8)
        let unknownInfo=try CameraProjectTransfer.projection(unknown)
        XCTAssertEqual(unknownInfo.has_unmapped_optics,1)
        var preview=try CameraProjectTransfer.mappedRecipe(unknownInfo);preview.filmEV=1.75
        XCTAssertNil(preview.printOptics)
        XCTAssertThrowsError(try CameraProjectTransfer.derivedManifest(unknown,current:preview,uprightWidth:4032,uprightHeight:3024))
    }
    @MainActor func testResetPreservesHistoricalRevisionAndDormantPrintControls()throws{
        let model=StudioModel()
        model.recipe.film="kodak_portra_400";model.recipe.outputRoute = .directScan
        model.recipe.printOptics=NativePrintOptics(lensMicrometers:12.25,filmGamma:0.75,paperGamma:1.25)
        model.resetAdjustments()
        XCTAssertEqual(model.recipe.printOptics,NativePrintOptics(lensMicrometers:12.25,filmGamma:1,paperGamma:1.25))
        model.recipe.outputRoute = .paperPrint
        model.resetAdjustments()
        XCTAssertEqual(model.recipe.printOptics,NativePrintOptics(lensMicrometers:12.25))
        model.recipe.printOptics=nil;model.resetAdjustments();XCTAssertNil(model.recipe.printOptics)
    }
}

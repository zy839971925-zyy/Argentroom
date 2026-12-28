// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import UIKit

// A real, bounded interaction with the independent iPadOS document picker.
// The picker AX cell includes the date column. A normalized coordinate on
// that cell can miss its actual name/thumbnail action even while the cell is
// marked hittable. Use the visible file-title element and system cell actions;
// NEVER replace selection with an app/test URL, directly read the fixture, or
// treat merely finding the filename as a successful import.
@MainActor
func completeActualFilesSelection(_ app:XCUIApplication,grid:XCUIElement,
                                  fileName:String,cell:()->XCUIElement)->Bool{
    func closed(_ seconds:Double)->Bool{
        XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:grid)],timeout:seconds) == .completed
    }
    func confirmIfPresented()->Bool{
        if !grid.exists{return closed(3)}
        let choose=["Open","Choose","打开","选取"].map{app.buttons[$0]}.first{$0.exists && $0.isHittable && $0.isEnabled}
        guard let choose else{return false}
        choose.tap();return closed(10)
    }
    func activateVisibleFile()->Bool{
        if closed(1){return true}
        let selected=cell()
        guard selected.waitForExistence(timeout:8),selected.isHittable,selected.isEnabled else{return false}
        let title=selected.staticTexts.containing(NSPredicate(format:"label CONTAINS[c] %@",fileName)).firstMatch
        // Accessibility action on a visible label is a real user gesture,
        // not a screen-space assumption about row widths or date columns.
        if title.exists && title.isHittable{
            title.tap()
            if closed(8)||confirmIfPresented(){return true}
        }
        if selected.exists && selected.isHittable && selected.isEnabled {
            selected.tap()
            if closed(8)||confirmIfPresented(){return true}
        }
        // Some versions make the actual Files cell a focus/select action
        // first. A normal double tap is still a real selection attempt.
        if title.exists && title.isHittable{
            title.doubleTap()
            if closed(8)||confirmIfPresented(){return true}
        }else if selected.exists && selected.isHittable && selected.isEnabled{
            selected.doubleTap()
            if closed(8)||confirmIfPresented(){return true}
        }
        return false
    }
    // Prefer a list with a separate, identifiable filename title. If already
    // in list mode, the Icons menu button does not exist; keep the current UI.
    let icons=app.buttons["DOC.itemCollectionMenuButton.Icons"].firstMatch
    if icons.exists && icons.isHittable{
        icons.tap()
        let list=app.buttons["List"].firstMatch
        if list.waitForExistence(timeout:4),list.isHittable{list.tap()}
    }
    return activateVisibleFile() || closed(15)
}

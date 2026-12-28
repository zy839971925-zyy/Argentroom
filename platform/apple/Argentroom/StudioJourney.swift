// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation

/// Library, photo inspection and darkroom are intentionally separate surfaces.
/// The current immutable source/recipe lives in StudioModel, not in a view.
enum StudioSurface: String, Equatable {
    case library, viewer, darkroom
    var back: StudioSurface {
        switch self {case .library:return .library
        case .viewer:return .library
        case .darkroom:return .viewer}
    }
}


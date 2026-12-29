// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import ImageIO

/// Only the library uses this visual hint. No film processing, RAW demosaic,
/// writes, network access or modification of the verified document store.
/// Serialize the ImageIO calls so a scroll cannot create a decoder per cell.
actor CameraLibraryThumbnail {
    static let shared=CameraLibraryThumbnail()
    struct Key:Equatable,Sendable {
        let id:UUID
        let url:URL
        let size:Int
        let modified:Date
        let sha:String?
        let jpeg:Bool
        init?(_ entry:CameraArchiveEntry){
            guard entry.canOpen,entry.bytes>0,entry.bytes<=512*1024*1024 else{return nil}
            id=entry.id;url=entry.url;size=entry.bytes;modified=entry.fileModified ?? entry.modified
            sha=entry.receipt?.sha256;jpeg=entry.container == .jpeg
        }
        func unchanged()->Bool {
            guard let info=try? URL(fileURLWithPath:url.path).resourceValues(forKeys:[
                .isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey,.contentModificationDateKey]) else{return false}
            return info.isRegularFile==true && info.isSymbolicLink != true &&
                info.fileSize==size && info.contentModificationDate==modified
        }
    }
    func load(_ key:Key)->CGImage? {
        autoreleasepool{
            guard !Task.isCancelled,key.unchanged(),
                  let src=CGImageSourceCreateWithURL(key.url as CFURL,[kCGImageSourceShouldCache:false] as CFDictionary),
                  CGImageSourceGetCount(src)>0 else{return nil}
            // DNG/TIFF candidates may only contribute an embedded thumbnail.
            // Even a JPEG must have a bounded, declared raster and JPEG UTI.
            if key.jpeg {
                guard let kind=CGImageSourceGetType(src),kind as String=="public.jpeg",
                      let info=CGImageSourceCopyPropertiesAtIndex(src,0,nil) as? [CFString:Any],
                      let w=info[kCGImagePropertyPixelWidth] as? Int,
                      let h=info[kCGImagePropertyPixelHeight] as? Int,
                      w>0,h>0,w<=65535,h<=65535,w*h<=100_000_000 else{return nil}
            }
            let options:[CFString:Any]=[
                kCGImageSourceCreateThumbnailFromImageIfAbsent:key.jpeg,
                kCGImageSourceCreateThumbnailWithTransform:true,
                kCGImageSourceThumbnailMaxPixelSize:320,
                kCGImageSourceShouldCacheImmediately:true
            ]
            guard !Task.isCancelled,let image=CGImageSourceCreateThumbnailAtIndex(src,0,options as CFDictionary),
                  image.width<=320,image.height<=320,!Task.isCancelled,key.unchanged() else{return nil}
            return image
        }
    }
}

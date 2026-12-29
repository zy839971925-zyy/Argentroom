// A true UIKit zoomable photographic surface; no bitmap re-render while panning.
import SwiftUI
import UIKit

struct PhotoViewport: UIViewRepresentable {
    let image: UIImage
    let identity: UUID
    let accessibilityTitle: String
    var reference: UIImage? = nil
    var splitFraction: Double = 0.5
    var holdReference:UIImage?=nil
    struct ZoomRequest {
        let id=UUID()
        let scale:CGFloat
    }
    var zoomRequest:ZoomRequest?=nil
    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIScrollView {
        let scroll=CanvasScrollView()
        scroll.backgroundColor = .black
        scroll.minimumZoomScale=1;scroll.maximumZoomScale=8
        scroll.bouncesZoom=true;scroll.showsVerticalScrollIndicator=false
        scroll.showsHorizontalScrollIndicator=false
        scroll.contentInsetAdjustmentBehavior = .never
        scroll.delegate=context.coordinator
        let view=context.coordinator.photo
        view.contentMode = .scaleAspectFit
        view.clipsToBounds=true
        view.isAccessibilityElement=true;view.accessibilityTraits = .image
        context.coordinator.installWipe()
        scroll.addSubview(view)
        context.coordinator.scroll=scroll
        scroll.boundsDidChange={ [weak coordinator=context.coordinator] anchor in
            coordinator?.layout(reset:false,anchor:anchor)
        }
        view.accessibilityCustomActions=[
            UIAccessibilityCustomAction(name:"放大至适屏的 2 倍",target:context.coordinator,selector:#selector(Coordinator.inspect)),
            UIAccessibilityCustomAction(name:"适合窗口",target:context.coordinator,selector:#selector(Coordinator.fit))
        ]
        let tap=UITapGestureRecognizer(target:context.coordinator,action:#selector(Coordinator.zoomTap(_:)))
        tap.numberOfTapsRequired=2
        scroll.addGestureRecognizer(tap)
        let hold=UILongPressGestureRecognizer(target:context.coordinator,action:#selector(Coordinator.holdOriginal(_:)))
        hold.minimumPressDuration=0.28;hold.allowableMovement=10;hold.numberOfTouchesRequired=1
        hold.cancelsTouchesInView=false
        scroll.addGestureRecognizer(hold)
        return scroll
    }
    func updateUIView(_ uiView:UIScrollView,context:Context) {
        let c=context.coordinator
        let samePhoto=c.identity==identity
        let changedSize=c.photo.image?.size != image.size
        if !samePhoto{c.endHold()}
        c.photo.image=image;c.photo.accessibilityLabel=accessibilityTitle
        c.updateHoldReference(holdReference,title:accessibilityTitle)
        if !samePhoto || changedSize || c.photo.bounds.isEmpty {
            c.identity=identity;c.layout(reset:!samePhoto)
        }
        c.updateWipe(reference:reference,fraction:splitFraction)
        if samePhoto,let command=zoomRequest,command.id != c.lastCommand {
            c.lastCommand=command.id
            c.zoom(to:command.scale)
        }else if !samePhoto{c.lastCommand=zoomRequest?.id}
    }
    static func dismantleUIView(_ uiView:UIScrollView,coordinator:Coordinator){coordinator.endHold()}
    static func compatible(_ first:UIImage?,_ second:UIImage?)->Bool{
        guard let a=first?.size,let b=second?.size,a.width>0,a.height>0,b.width>0,b.height>0 else{return false}
        return abs((a.width/a.height)/(b.width/b.height)-1)<0.005
    }
    // Same image coordinates and zoom system; no bitmap compositing, no render
    // call, no new encoded file merely for a comparison.
    static func wipeGeometry(bounds:CGRect,fraction:Double,zoom:CGFloat)->(CGRect,CGRect){
        let amount=CGFloat(fraction.isFinite ? min(1,max(0,fraction)):0.5)
        let x=bounds.width*amount
        let thickness=min(bounds.width,1/max(1,zoom))
        return (CGRect(x:0,y:0,width:x,height:bounds.height),
                CGRect(x:x-thickness/2,y:0,width:thickness,height:bounds.height))
    }
    private final class CanvasScrollView: UIScrollView {
        var boundsDidChange:((StudioZoomAnchor?)->Void)?
        private var previous=CGSize.zero
        private var beforeResize:StudioZoomAnchor?
        override var bounds:CGRect {
            willSet {
                guard newValue.size != bounds.size,!bounds.isEmpty,beforeResize==nil else{return}
                // Sample the old center *before* UIScrollView clamps its
                // offset for a rotated or resized window.
                beforeResize=StudioZoomAnchor.resolve(viewport:bounds.size,content:contentSize,offset:contentOffset)
            }
        }
        override func layoutSubviews(){
            super.layoutSubviews()
            if bounds.size != previous{
                let anchor=beforeResize
                previous=bounds.size;beforeResize=nil;boundsDidChange?(anchor)
            }
        }
    }
    final class Coordinator: NSObject,UIScrollViewDelegate {
        weak var scroll:UIScrollView?
        let photo=UIImageView()
        private let referenceView=UIImageView()
        private let referenceMask=CAShapeLayer()
        private let divider=CALayer()
        private let heldOriginal=UIImageView()
        private var holdSource:UIImage?
        private var holding=false
        private var primaryTitle=""
        private var fraction=0.5
        var identity:UUID?
        var lastCommand:UUID?
        @objc func inspect()->Bool {zoom(to:2);return true}
        @objc func fit()->Bool {zoom(to:1);return true}
        func zoom(to scale:CGFloat){
            guard let s=scroll,!photo.bounds.isEmpty else{return}
            let target=min(s.maximumZoomScale,max(1,scale))
            let visible=StudioZoomAnchor.resolve(viewport:s.bounds.size,content:s.contentSize,offset:s.contentOffset)
            let center=CGPoint(x:CGFloat(visible.x)*photo.bounds.width,y:CGFloat(visible.y)*photo.bounds.height)
            let size=CGSize(width:s.bounds.width/target,height:s.bounds.height/target)
            let animated = !UIAccessibility.isReduceMotionEnabled
            if target==1 {s.setZoomScale(1,animated:animated)}
            else{s.zoom(to:CGRect(x:center.x-size.width/2,y:center.y-size.height/2,
                                  width:size.width,height:size.height),animated:animated)}
        }
        private var changing=false
        func installWipe(){
            referenceView.contentMode = .scaleAspectFit
            referenceView.isUserInteractionEnabled=false
            referenceView.accessibilityElementsHidden=true
            referenceView.layer.mask=referenceMask
            referenceView.isHidden=true
            divider.backgroundColor=UIColor.white.withAlphaComponent(0.88).cgColor
            divider.isHidden=true
            photo.addSubview(referenceView);photo.layer.addSublayer(divider)
            heldOriginal.contentMode = .scaleAspectFit
            heldOriginal.backgroundColor = .black
            heldOriginal.isUserInteractionEnabled=false;heldOriginal.accessibilityElementsHidden=true
            heldOriginal.isHidden=true;photo.addSubview(heldOriginal)
        }
        func updateHoldReference(_ image:UIImage?,title:String){
            primaryTitle=title;holdSource=image
            if image==nil{endHold()}
            if holding{
                heldOriginal.image=image
                heldOriginal.frame=photo.bounds
                photo.accessibilityLabel="输入原片参考"
            }
        }
        func endHold(){
            holding=false;heldOriginal.isHidden=true;heldOriginal.image=nil
            photo.accessibilityLabel=primaryTitle
        }
        @objc func holdOriginal(_ recognizer:UILongPressGestureRecognizer){
            switch recognizer.state {
            case .began:
                guard let holdSource else{return}
                holding=true;heldOriginal.image=holdSource;heldOriginal.frame=photo.bounds
                heldOriginal.isHidden=false;divider.isHidden=true;photo.accessibilityLabel="输入原片参考"
            case .ended,.cancelled,.failed:
                endHold();divider.isHidden=referenceView.isHidden
            default:break
            }
        }
        func updateWipe(reference:UIImage?,fraction:Double){
            self.fraction=fraction
            let enabled=PhotoViewport.compatible(photo.image,reference)
            referenceView.image=enabled ? reference:nil
            referenceView.isHidden = !enabled
            divider.isHidden = !enabled || holding
            updateWipeGeometry()
        }
        private func updateWipeGeometry(){
            heldOriginal.frame=photo.bounds
            guard !referenceView.isHidden else{return}
            let bounds=photo.bounds
            let (left,line)=PhotoViewport.wipeGeometry(bounds:bounds,fraction:fraction,zoom:scroll?.zoomScale ?? 1)
            CATransaction.begin();CATransaction.setDisableActions(true)
            referenceView.frame=bounds
            referenceMask.frame=referenceView.bounds
            referenceMask.path=UIBezierPath(rect:left).cgPath
            divider.frame=line
            CATransaction.commit()
        }
        func layout(reset:Bool,anchor:StudioZoomAnchor?=nil){
            guard !changing,let s=scroll,let image=photo.image,s.bounds.width>0,s.bounds.height>0 else{return}
            changing=true;defer{changing=false}
            let oldZoom=reset ? 1:s.zoomScale
            let normalized=anchor ?? StudioZoomAnchor.resolve(viewport:s.bounds.size,content:s.contentSize,offset:s.contentOffset)
            s.setZoomScale(1,animated:false)
            let factor=min(s.bounds.width/max(1,image.size.width),s.bounds.height/max(1,image.size.height))
            let size=CGSize(width:image.size.width*factor,height:image.size.height*factor)
            photo.frame=CGRect(origin:.zero,size:size);s.contentSize=size
            s.contentInset=centeredInsets(s)
            if oldZoom>1 {
                s.setZoomScale(oldZoom,animated:false);s.contentInset=centeredInsets(s)
                let minX = -s.contentInset.left,minY = -s.contentInset.top
                let maxX=max(minX,s.contentSize.width-s.bounds.width+s.contentInset.right)
                let maxY=max(minY,s.contentSize.height-s.bounds.height+s.contentInset.bottom)
                s.contentOffset=CGPoint(x:min(maxX,max(minX,CGFloat(normalized.x)*s.contentSize.width-s.bounds.width/2)),
                                        y:min(maxY,max(minY,CGFloat(normalized.y)*s.contentSize.height-s.bounds.height/2)))
            }else{s.contentOffset=CGPoint(x:-s.contentInset.left,y:-s.contentInset.top)}
            updateWipeGeometry()
            updateZoomLabel(s)
        }
        private func updateZoomLabel(_ s:UIScrollView){
            photo.accessibilityValue=String(format:"适屏 %.1f 倍",Double(s.zoomScale))
        }
        private func centeredInsets(_ s:UIScrollView)->UIEdgeInsets{
            let x=max(0,(s.bounds.width-s.contentSize.width)/2)
            let y=max(0,(s.bounds.height-s.contentSize.height)/2)
            return UIEdgeInsets(top:y,left:x,bottom:y,right:x)
        }
        func viewForZooming(in scrollView:UIScrollView)->UIView?{photo}
        func scrollViewDidZoom(_ scrollView:UIScrollView){
            if !changing{scrollView.contentInset=centeredInsets(scrollView);updateWipeGeometry();updateZoomLabel(scrollView)}
        }
        @objc func zoomTap(_ recognizer:UITapGestureRecognizer){
            guard let s=scroll else{return}
            let animated = !UIAccessibility.isReduceMotionEnabled
            if s.zoomScale>1.01 {s.setZoomScale(1,animated:animated);return}
            let point=recognizer.location(in:photo);let scale=min(2,s.maximumZoomScale)
            s.zoom(to:CGRect(x:point.x-s.bounds.width/(scale*2),y:point.y-s.bounds.height/(scale*2),
                             width:s.bounds.width/scale,height:s.bounds.height/scale),animated:animated)
        }
    }
}

struct DarkroomPressStyle:ButtonStyle{
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func makeBody(configuration:Configuration)->some View{
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.975:1)
            .opacity(configuration.isPressed ? 0.86:1)
            .animation(reduceMotion ? nil:.spring(response:0.24,dampingFraction:0.83),value:configuration.isPressed)
    }
}

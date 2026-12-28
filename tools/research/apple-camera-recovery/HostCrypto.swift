import Foundation
// Explicit Linux host boundary, not CryptoKit or the Apple provider API.
@_silgen_name("ar_sha_create") private func ar_sha_create()->OpaquePointer?
@_silgen_name("ar_sha_update") private func ar_sha_update(_ context:OpaquePointer,_ data:UnsafeRawPointer?,_ length:Int)->Int32
@_silgen_name("ar_sha_final") private func ar_sha_final(_ context:OpaquePointer,_ data:UnsafeMutablePointer<UInt8>)->Int32
@_silgen_name("ar_sha_free") private func ar_sha_free(_ context:OpaquePointer)
protocol Digest:Collection where Element==UInt8 {}
extension Array:Digest where Element==UInt8{}
struct SHA256{
    class State{
        let ref:OpaquePointer
        init(){guard let r=ar_sha_create()else{fatalError("OpenSSL SHA256 init")};ref=r}
        deinit{ar_sha_free(ref)}
    }
    private let state=State()
    mutating func update(data:Data){
        let ok=data.withUnsafeBytes{ar_sha_update(state.ref,$0.baseAddress,$0.count)}
        precondition(ok==1)
    }
    mutating func finalize()->[UInt8]{
        var bytes=[UInt8](repeating:0,count:32)
        precondition(bytes.withUnsafeMutableBufferPointer{ar_sha_final(state.ref,$0.baseAddress!)}==1)
        return bytes
    }
    static func hash(data:Data)->[UInt8]{var d=Self();d.update(data:data);return d.finalize()}
}

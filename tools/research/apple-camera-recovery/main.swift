import Foundation
import Glibc
func check(_ condition:@autoclosure()->Bool,_ label:String){precondition(condition(),label)}
func fail(_ label:String,_ body:()throws->Void){do{try body();fatalError(label)}catch{print("expected refusal",label,error.localizedDescription)}}
// Actual two independent Linux processes, no deferred cleanup or
// publication in the first process after this exact file-sync boundary.
if CommandLine.arguments.count==4 && CommandLine.arguments[1]=="--crash"{
    let root=URL(fileURLWithPath:CommandLine.arguments[3],isDirectory:true)
    let raw=try Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[2]))
    let preset=CameraDevelopIntent(film:"kodak_portra_400",filmEV:1.2,frame:CameraFramePreset(format:"120_645",fog:0.8,leaks:0.3))
    _=try CameraOriginalStore.archive(raw,requested:.bayerRAW,providerRaw:true,directory:root.appendingPathComponent("originals"),
        receiptDirectory:root.appendingPathComponent("receipts"),develop:preset,beforeReceiptPublication:{Glibc._exit(77)})
    fatalError("publication should not return")
}
if CommandLine.arguments.count==4 && CommandLine.arguments[1]=="--recover"{
    let root=URL(fileURLWithPath:CommandLine.arguments[3],isDirectory:true)
    let raw=try Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[2]))
    let preset=CameraDevelopIntent(film:"kodak_portra_400",filmEV:1.2,frame:CameraFramePreset(format:"120_645",fog:0.8,leaks:0.3))
    let receipts=root.appendingPathComponent("receipts"),originals=root.appendingPathComponent("originals")
    let entry=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first!
    check(entry.state == .pending && entry.receipt?.develop == preset,"prior process pending full creative witness")
    guard case .raw(let doc)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{fatalError("RAW")}
    check(doc.sha256=="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6","prior process real SHA")
    check(try! Data(contentsOf:doc.url)==raw,"actual snapshot after earlier process exit")
    let re=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first!
    check(re.state == .sealed && re.receipt==entry.receipt,"same receipt promoted after actual separate process")
    print("PASS real separate process _exit(77) at source sync/final publication boundary, second process restored exact public DNG and frozen intent")
    // Normal Swift teardown is not required for proof, the temp directory
    // is disposable host evidence; no user original is deleted.
    try? FileManager.default.removeItem(at:doc.url.deletingLastPathComponent())
    try? FileManager.default.removeItem(at:root)
    exit(0)
}
let fm=FileManager.default,root=fm.temporaryDirectory.appendingPathComponent("ar-recovery-"+UUID().uuidString,isDirectory:true)
defer{try? fm.removeItem(at:root)}
func dir(_ id:String)->(URL,URL){(root.appendingPathComponent(id+"-originals"),root.appendingPathComponent(id+"-receipts"))}
let raw=try Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[1]))
let jpeg=try Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[2]))
let preset=CameraDevelopIntent(film:"kodak_portra_400",filmEV:1.2,frame:CameraFramePreset(format:"120_645",fog:0.8,leaks:0.3))
let expectedSHA="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
let (originals,receipts)=dir("raw")
fail("actual publication interruption"){_=try CameraOriginalStore.archive(raw,requested:.bayerRAW,providerRaw:true,directory:originals,receiptDirectory:receipts,develop:preset,beforeReceiptPublication:{throw StudioError.native("interrupted before final rename")})}
let entry=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first!
check(entry.state == .pending && entry.canOpen && !entry.autoOpenMatchesShutter,"pending is not sealed")
check(entry.receipt?.develop == preset && entry.receipt?.sha256==expectedSHA,"same exact original and preset")
let pending=receipts.appendingPathComponent(entry.id.uuidString+".pending.json"),final=receipts.appendingPathComponent(entry.id.uuidString+".json")
let witness=try Data(contentsOf:pending)
check(!fm.fileExists(atPath:final.path),"not prematurely sealed")
var changed=raw;changed[changed.count-1]^=1;try changed.write(to:entry.url,options:.atomic)
fail("same-size source mutation"){_=try CameraOriginalStore.open(entry,receiptDirectory:receipts)}
check(try! Data(contentsOf:entry.url)==changed && (try! Data(contentsOf:pending))==witness,"source/pending untouched")
check(!fm.fileExists(atPath:final.path),"mutation no promotion")
try raw.write(to:entry.url,options:.atomic)
guard case .raw(let snapshot)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{fatalError("RAW snapshot")}
check(snapshot.sha256==expectedSHA && (try! Data(contentsOf:snapshot.url))==raw,"actual independent RAW snapshot")
let promoted=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first!
check(promoted.state == .sealed && promoted.receipt==entry.receipt,"only exact receipt promoted")
check(!fm.fileExists(atPath:pending.path) && (try! Data(contentsOf:final))==witness,"exact receipt bytes")
guard case .raw(let again)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{fatalError("reopen")}
check(again.sha256==expectedSHA,"stale recovery row matches promoted record")
let (jOriginals,jReceipts)=dir("jpeg")
fail("real JPEG interruption"){_=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:jOriginals,receiptDirectory:jReceipts,develop:preset,beforeReceiptPublication:{throw StudioError.native("interrupted")})}
let j=try CameraOriginalStore.list(directory:jOriginals,receiptDirectory:jReceipts).first!
let jp=jReceipts.appendingPathComponent(j.id.uuidString+".pending.json"),jf=jReceipts.appendingPathComponent(j.id.uuidString+".json")
let jWitness=try Data(contentsOf:jp)
try Data([0,1,2]).write(to:jf)
fail("corrupt final cannot fall through pending"){_=try CameraOriginalStore.open(j,receiptDirectory:jReceipts)}
check((try! CameraOriginalStore.list(directory:jOriginals,receiptDirectory:jReceipts).first!).state == .unavailable,"corrupt final label")
try fm.removeItem(at:jf);try Data([0,1,2]).write(to:jp,options:.atomic)
fail("corrupt pending"){_=try CameraOriginalStore.open(j,receiptDirectory:jReceipts)}
check((try! CameraOriginalStore.list(directory:jOriginals,receiptDirectory:jReceipts).first!).state == .unavailable,"corrupt pending label")
try fm.removeItem(at:jp)
let unsealed=try CameraOriginalStore.list(directory:jOriginals,receiptDirectory:jReceipts).first!
check(unsealed.state == .unsealed,"legacy row")
try jWitness.write(to:jp,options:.atomic)
fail("stale unsealed row must not bypass new hash"){_=try CameraOriginalStore.open(unsealed,receiptDirectory:jReceipts)}
guard case .jpeg(let restored)=try CameraOriginalStore.open(j,receiptDirectory:jReceipts)else{fatalError("JPEG")}
check(restored==jpeg && (try! Data(contentsOf:j.url))==jpeg && (try! Data(contentsOf:jf))==jWitness,"exact JPEG recover")
let old=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:jOriginals,receiptDirectory:jReceipts)
check(old.state == .sealed && old.receipt?.develop==nil,"old ordinary no preset")
let badRoot=root.appendingPathComponent("receipt-is-file");try Data([1]).write(to:badRoot)
fail("unavailable metadata storage still retains source"){_=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:jOriginals,receiptDirectory:badRoot,develop:preset)}
let oldFiles=try CameraOriginalStore.list(directory:jOriginals,receiptDirectory:jReceipts)
check(oldFiles.filter{$0.state == .unsealed}.count==1,"unsealed archive remains when metadata unavailable")
check(try! Data(contentsOf:oldFiles.first{$0.state == .unsealed}!.url)==jpeg,"actual fallback bytes")
print("PASS real Foundation archive/actual RAW snapshot file I/O, OpenSSL SHA witness, "+String(raw.count)+"B DNG and "+String(jpeg.count)+"B JPEG; pending promotion, same-size mutation, final/pending corruption, stale legacy, old receipts, metadata unavailable preservation")

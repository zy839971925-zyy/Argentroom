import Foundation
func check(_ value:@autoclosure ()->Bool,_ reason:String){if !value(){fatalError(reason)}}
let catalogData=try Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[1]))
let catalog=try JSONSerialization.jsonObject(with:catalogData) as! [String:Any]
let stocks=catalog["stocks"] as! [String:[String:Any]]
let films=Set(stocks.filter{$0.value["kind"] as? String=="film"}.map(\.key))
check(films.count==125,"catalog film count")
var combinations=0
for stock in films.sorted(){
 for frame in [nil]+CameraFramePreset.formatIDs.sorted().map({Optional(CameraFramePreset(format:$0,fog:0.8,leaks:0.3))}){
  for ev in [-4.0,-1.2,0,1.2,4]{
   var draft=CameraDevelopIntent(film:stock,filmEV:ev,frame:frame)
   let snapshot=CameraShutterIntent(generation:1,lensID:"wide",source:"bayerRAW",maximum:nil,exposure:-0.5,angle:90,develop:draft)
   check(snapshot.valid,"valid shutter")
   check(snapshot.matches(generation:1,lensID:"wide",source:"bayerRAW",maximum:nil,exposure:-0.5),"matching source state")
   let bytes=draft.preferenceBytes()!
   check(CameraDevelopIntent.restoredPreference(bytes,availableFilms:films)==draft,"exact preference round trip")
   draft.filmEV=ev==4 ? 0:4
   check(snapshot.develop?.filmEV==ev,"snapshot independent of later draft")
   check(snapshot.exposure == -0.5,"sensor independent")
   combinations+=1
  }
 }
}
var rejected=0
let invalid:[CameraDevelopIntent]=[
 .init(version:2), .init(film:""),.init(film:"../private"),.init(film:String(repeating:"a",count:97)),
 .init(filmEV:.nan),.init(filmEV:.infinity),.init(filmEV:-4.01),.init(filmEV:4.01),
 .init(frame:.init(format:"fake")),.init(frame:.init(format:"135",fog:-0.1)),
 .init(frame:.init(format:"135",leaks:4.01)),.init(frame:.init(format:"135",leaks:.nan))
]
for value in invalid{
 check(!value.valid && value.preferenceBytes()==nil,"invalid settings admission")
 let shot=CameraShutterIntent(generation:1,lensID:"wide",source:"bayerRAW",maximum:nil,exposure:0,angle:0,develop:value)
 check(!shot.valid,"invalid creative shutter")
 rejected+=1
}
let unknown=CameraDevelopIntent(film:"future_stock")
check(unknown.valid && !unknown.canRestore(availableFilms:films),"unknown stock no guessed substitution")
check(CameraDevelopIntent.restoredPreference(unknown.preferenceBytes()!,availableFilms:films)==nil,"unknown preference not selected")
struct OldReceipt:Codable{let sha:String;let develop:CameraDevelopIntent?}
for json in [
  #"{"sha":"original"}"#,
  #"{"sha":"original","develop":null}"#,
  #"{"sha":"original","develop":"broken"}"#,
  #"{"sha":"original","develop":{"version":1,"film":"fujifilm_velvia_100","filmEV":0,"frame":"bad"}}"#,
  #"{"sha":"original","develop":{"version":3,"film":"fujifilm_velvia_100","filmEV":0}}"#
]{
 let value=try JSONDecoder().decode(OldReceipt.self,from:Data(json.utf8))
 check(value.sha=="original","old source identity preserved")
 if json.contains("broken")||json.contains("bad")||json.contains("version"){ check(value.develop?.valid==false,"unresolved explicit marker") }
 else{check(value.develop==nil,"old optional absent")}
}
let invalidBytes=Data(repeating:32,count:8193)
check(CameraDevelopIntent.restoredPreference(invalidBytes,availableFilms:films)==nil,"preference bounded")
print("actual Swift policy: \(combinations) complete catalog/frame/EV snapshots round-trip, \(rejected) invalid shutters rejected; old/null/malformed/future optional record and size bound")

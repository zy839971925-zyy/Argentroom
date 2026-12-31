// SPDX-License-Identifier: GPL-3.0-or-later
import 'dart:io';
import 'package:flutter/services.dart';
import 'package:flutter/painting.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:argentroom_proof_table/main.dart';
void main() {
 TestWidgetsFlutterBinding.ensureInitialized();
 testWidgets('Repeated cold/return view with a real RAW pair never retains prior photo buffers', (t) async {
  t.view.physicalSize=const Size(816,500);t.view.devicePixelRatio=1;
  addTearDown(t.view.resetPhysicalSize);addTearDown(t.view.resetDevicePixelRatio);
  final files=Directory(Platform.environment['ARGENTROOM_LIFETIME_FIXTURES']!);
  final watch=PaintingBinding.instance.imageCache;
  final ids={'kodak_portra_400':'KODAK PORTRA 400','ilford_hp5_plus_400':'ILFORD HP5 PLUS 400'};
  final writes=<String>[];var opens=0,closes=0,dirty=0;
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(host,(c) async {
    if(c.method=='read') { opens++;return {'current':ids.keys.first,'dark':false,'reduced':true,'lang':'en','plates':[
      for(final s in ids.entries) {'id':s.key,'name':s.value,'png':File('${files.path}/${s.key}.png').readAsBytesSync()}]}; }
    if(c.method=='apply')writes.add(c.arguments as String);
    if(c.method=='close')closes++;
    return null;
  });
  addTearDown(()=>TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(host,null));
  // Seed a genuinely unrelated decoded image; clearing the whole global cache would fail.
  final unrelated=MemoryImage(File('${files.path}/kodak_portra_400.png').readAsBytesSync());
  await t.pumpWidget(Directionality(textDirection:TextDirection.ltr,child:Image(image:unrelated)));
  await t.runAsync(()async{await Future<void>.delayed(const Duration(milliseconds:250));});await t.pumpAndSettle();
  await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
  expect(watch.statusForKey(unrelated).tracked,isTrue);
  for(var i=0;i<5;i++){
   final keys=<ImageProvider>{};
   await t.pumpWidget(ProofApp(key:ValueKey(i)));await t.pumpAndSettle();
   await t.tap(find.byWidgetPredicate((w)=>w is ChoiceChip && (w.label as Text).data=='ILFORD HP5 PLUS 400'));await t.pumpAndSettle();
   await t.runAsync(()async{await Future<void>.delayed(const Duration(milliseconds:250));});await t.pumpAndSettle();
   for(final v in t.widgetList<Image>(find.byType(Image))) {keys.add(v.image);}
   expect(keys.length,2); expect(keys.where((k)=>watch.statusForKey(k).tracked).length,2);
   expect(writes,isEmpty);
   if(i<4){ final back=find.byType(BackButton);await t.tap(back); }
   else {final apply=find.byKey(const Key('apply'));await t.ensureVisible(apply);await t.tap(apply);}
   await t.pumpAndSettle();await t.pumpWidget(const SizedBox.shrink());await t.pumpAndSettle();
   final retained=keys.where((k)=>watch.statusForKey(k).tracked).length;
   print('round=${i+1} retained_proof_keys=$retained liveImages=${watch.liveImageCount} pending=${watch.pendingImageCount} global_cache_bytes=${watch.currentSizeBytes}');
   dirty+=retained; expect(watch.statusForKey(unrelated).tracked,isTrue);
  }
  expect(opens,5); expect(closes,4);expect(writes,[ids.keys.last]); expect(dirty,0);
 });
}

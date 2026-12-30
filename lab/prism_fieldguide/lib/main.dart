// SPDX-License-Identifier: GPL-3.0-or-later
import 'package:flutter/services.dart';
import 'package:flutter/scheduler.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

const port = MethodChannel('app.argentroom/field-guide');
void main() => runApp(const FieldGuideApp());

const tips = [
  ('在取景器选择 RAW', '保留传感器原片', '选择支持 RAW 的镜头。拍摄后从左下角打开编辑，回到同一张原片调整显影。', 'Select RAW in the finder', 'Keep the sensor original', 'Choose a RAW-capable lens. After the shot, tap the lower-left thumbnail to edit the same original.'),
  ('从相册导入 JPEG', '保留照片已有的影调', 'JPEG 已在相机内处理过，不是线性 RAW。用同一张照片比较胶片，先调曝光，再调阴影。', 'Import JPEG from the gallery', 'Keep the existing tones', 'JPEG has already been processed by the camera; it is not linear RAW. Compare stocks on the same photo, then adjust exposure and shadows.'),
  ('打开取景辅助', '只影响取景，不烘焙到 RAW', '在相机的取景辅助中打开胶片预览。先选胶片，再拍照；准确的成片以显影结果为准。', 'Open finder aids', 'Preview without altering RAW', 'Enable live film look among finder aids. Select a stock before shooting; the developed photo remains the reference.'),
];

class FieldGuideApp extends StatelessWidget {
  const FieldGuideApp({super.key});
  @override
  Widget build(BuildContext context) => prism.PrismApp(
    debugShowCheckedModeBanner: false,
    supportedLocales: const [Locale('en'), Locale('zh')],
    localizationsDelegates: const [GlobalWidgetsLocalizations.delegate],
    theme: prism.ThemeData(brightness: Brightness.dark),
    home: const Guide(),
  );
}
class Guide extends StatefulWidget {
  const Guide({super.key});
  @override
  State<Guide> createState()=>_GuideState();
}
class _GuideState extends State<Guide> {
  int selected=0;
  final timings=<int>[];
  void record(List<FrameTiming> batch){
    // Return aggregated timings only, and only in the throw-away debug host.
    for(final frame in batch){ if(timings.length<240) timings.add(frame.rasterDuration.inMicroseconds); }
    if(timings.isEmpty) return;
    final sorted=[...timings]..sort();
    port.invokeMethod<void>('timing', {'frames':sorted.length,'raster_p50_us':sorted[(sorted.length-1)~/2],
      'raster_p95_us':sorted[((sorted.length-1)*.95).round()]}).catchError((Object _){});
  }
  bool measuring=false;
  @override void dispose(){
    if(measuring) SchedulerBinding.instance.removeTimingsCallback(record);
    super.dispose();
  }
  bool? hostReduce;
  String? hostLanguage;
  @override void initState() {
    super.initState();
    port.invokeMapMethod<String,dynamic>('environment').then((env) {
      if (env!=null && mounted) setState((){
        hostReduce=env['reduce'] as bool?;hostLanguage=env['lang'] as String?;
        if(env['measure']==true && !measuring){measuring=true;SchedulerBinding.instance.addTimingsCallback(record);}
      });
    }).catchError((Object _) { /* Widget tests and stand-alone hosts use system defaults. */ });
  }
  @override Widget build(BuildContext context) {
    final zh=(hostLanguage??Localizations.localeOf(context).languageCode)=='zh';
    final source=MediaQuery.of(context);
    final reduced=source.disableAnimations || hostReduce==true;
    final labels=['RAW','JPEG',zh?'取景':'Finder'];
    final t=tips[selected];
    const cream=Color(0xfff2e5d4),accent=Color(0xffe5b977);
    final title=zh?'暗房速查':'Field guide';
    // PrismApp is built on WidgetsApp, not MaterialApp. Provide our own text
    // surface; otherwise WidgetsApp's diagnostic monospace/underline leaks into every tip.
    return DefaultTextStyle(style:const TextStyle(inherit:false,fontFamily:'sans-serif',fontSize:16,
      height:1.35,color:cream,fontWeight:FontWeight.w400,decoration:TextDecoration.none),
      child:MediaQuery(data:source.copyWith(disableAnimations:reduced),child:ColoredBox(color:const Color(0xff181715),child:SafeArea(child:
      LayoutBuilder(builder:(context,area) {
        // The upstream optical slider has a deliberately fixed-height track.
        // Large text gets the exact same destinations as full-size wrapping rows.
        final roomy=area.maxWidth>350 && source.textScaler.scale(15)<23;
        return ListView(padding:const EdgeInsets.fromLTRB(24,16,24,32),children:[
          Align(alignment:AlignmentDirectional.centerStart,child:
            Semantics(button:true,label:zh?'返回设置':'Back to settings',child:
              GestureDetector(onTap:()=>SystemNavigator.pop(),behavior:HitTestBehavior.opaque,child:
                const SizedBox(width:56,height:52,child:Center(child:ExcludeSemantics(child:Text('‹',style:TextStyle(fontSize:38,color:cream)))))))),
          const SizedBox(height:20),
          Semantics(header:true,child:Text(title,style:const TextStyle(fontSize:38,height:1.14,color:cream,fontWeight:FontWeight.w600))),
          const SizedBox(height:28),
          if(roomy) Padding(padding:const EdgeInsets.symmetric(vertical:12),
            child:prism.SegmentedControl<int>(segments:[for(var i=0;i<3;i++)(i,labels[i])],value:selected,onChanged:(i)=>setState(()=>selected=i)))
          else for(var i=0;i<3;i++) Semantics(button:true,selected:i==selected,child:
            GestureDetector(onTap:()=>setState(()=>selected=i),behavior:HitTestBehavior.opaque,child:
             Container(alignment:AlignmentDirectional.centerStart,constraints:const BoxConstraints(minHeight:52),
              padding:const EdgeInsets.symmetric(horizontal:14,vertical:9),child:Text(labels[i],style:TextStyle(fontSize:18,color:i==selected?accent:cream))))),
          const SizedBox(height:26),
          AnimatedSwitcher(duration:reduced?Duration.zero:const Duration(milliseconds:170),child:
            Container(key:ValueKey(selected),width:double.infinity,decoration:BoxDecoration(
              color:const Color(0xff282522),borderRadius:BorderRadius.circular(24)),
              padding:const EdgeInsets.fromLTRB(22,24,22,25),child:
               Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
                 Text(zh?t.$1:t.$4,style:const TextStyle(fontSize:16,color:accent)),
                 const SizedBox(height:12),
                 Semantics(header:true,child:Text(zh?t.$2:t.$5,style:const TextStyle(fontSize:25,color:cream,height:1.16,fontWeight:FontWeight.w600))),
                 const SizedBox(height:16),
                 Text(zh?t.$3:t.$6,style:const TextStyle(fontSize:17,height:1.45,color:cream))]))),
        ]);
      }),
    ))));
  }
}

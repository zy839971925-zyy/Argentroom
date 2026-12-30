import 'package:argentroom_fieldguide/main.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/segmented_control.dart';
void main(){
  testWidgets('Actual Prism strip selects the JPEG guide; accessibility rows select the same content at 2x', (t) async {
    t.view.physicalSize=const Size(420,800);t.view.devicePixelRatio=1;
    addTearDown(t.view.resetPhysicalSize);addTearDown(t.view.resetDevicePixelRatio);
    addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
    await t.pumpWidget(const FieldGuideApp());await t.pumpAndSettle();
    expect(find.byType(SegmentedControl<int>),findsOneWidget);
    await t.tap(find.text('JPEG').first);await t.pumpAndSettle();
    expect(find.text('Keep the existing tones'),findsOneWidget);
    t.platformDispatcher.textScaleFactorTestValue=2;await t.pumpAndSettle();
    expect(find.byType(SegmentedControl<int>),findsNothing);
    await t.tap(find.text('Finder').first);await t.pumpAndSettle();
    expect(find.text('Preview without altering RAW'),findsOneWidget);
    expect(t.takeException(),isNull);
  });
}

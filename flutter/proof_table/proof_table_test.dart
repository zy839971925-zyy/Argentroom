// SPDX-License-Identifier: GPL-3.0-or-later
import 'dart:typed_data';
import 'dart:ui' show SemanticsAction;

import 'package:argentroom_proof_table/main.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

final png = Uint8List.fromList(const <int>[
  137,
  80,
  78,
  71,
  13,
  10,
  26,
  10,
  0,
  0,
  0,
  13,
  73,
  72,
  68,
  82,
  0,
  0,
  0,
  2,
  0,
  0,
  0,
  2,
  8,
  6,
  0,
  0,
  0,
  114,
  182,
  13,
  36,
  0,
  0,
  0,
  17,
  73,
  68,
  65,
  84,
  120,
  156,
  99,
  104,
  206,
  181,
  248,
  15,
  194,
  12,
  48,
  6,
  0,
  75,
  16,
  8,
  157,
  98,
  152,
  203,
  54,
  0,
  0,
  0,
  0,
  73,
  69,
  78,
  68,
  174,
  66,
  96,
  130,
]);
ProofData data(bool reduced) => ProofData(
  [Plate('a', 'Alpha', png), Plate('b', 'Beta', png)],
  'a',
  true,
  reduced,
  'en',
  {},
);
void main() {
  test('expired, duplicate and oversized session data never mounts', () {
    expect(ProofData.read(null), isNull);
    final row = {'id': 'a', 'name': 'a', 'png': png};
    expect(
      ProofData.read({
        'plates': [row, row],
      }),
      isNull,
    );
    expect(
      ProofData.read({
        'plates': [
          row,
          {'id': 'b', 'name': 'b', 'png': Uint8List(300001)},
        ],
      }),
      isNull,
    );
  });
  for (final reduced in [false, true]) {
    testWidgets(
      'compare is non-destructive, Apply is explicit; reduced=$reduced',
      (tester) async {
        final writes = <String>[];
        var cancelled = 0;
        await tester.pumpWidget(
          MaterialApp(
            home: MediaQuery(
              data: MediaQueryData(
                size: const Size(430, 800),
                textScaler: TextScaler.linear(reduced ? 2 : 1),
                disableAnimations: reduced,
              ),
              child: ProofDesk(
                data(reduced),
                onApply: (id) async {
                  writes.add(id);
                },
                onClose: () async {
                  cancelled++;
                },
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        expect(
          tester.widget<FilledButton>(find.byKey(const Key('apply'))).onPressed,
          isNull,
        );
        if (reduced) {
          // Large type and reduced motion use the labelled, wrapping controls.
          await tester.tap(find.widgetWithText(ChoiceChip, 'Beta'));
        } else {
          // A screen reader must be able to inspect a stock by its real name
          // without immediately applying it, just like a sighted touch user.
          final choice = find.semantics.byPredicate(
            (node) =>
                node.label == 'Beta' &&
                node.getSemanticsData().hasAction(SemanticsAction.tap),
          );
          expect(choice, findsOne);
          tester.semantics.tap(choice);
        }
        await tester.pumpAndSettle();
        expect(writes, isEmpty);
        await tester.ensureVisible(find.byKey(const Key('apply')));
        await tester.tap(find.byKey(const Key('apply')));
        await tester.pumpAndSettle();
        expect(writes, ['b']);
        await tester.ensureVisible(find.text('Cancel').last);
        await tester.tap(find.text('Cancel').last);
        await tester.pumpAndSettle();
        expect(cancelled, 1);
        expect(writes, ['b']);
      },
    );
  }
}

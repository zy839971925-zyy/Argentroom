// SPDX-License-Identifier: GPL-3.0-or-later

import 'package:material_ui/material_ui.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

/// A spring selector when real film names fit; named, wrapping chips otherwise.
/// The glass lens paints labels more than once, so expose one actionable node
/// per film, independent of its paint layers and its drag recognizer.
class ProofFilmSelector extends StatelessWidget {
  const ProofFilmSelector({
    super.key,
    required this.names,
    required this.selected,
    required this.reduceMotion,
    required this.onChanged,
  });
  final List<String> names;
  final int selected;
  final bool reduceMotion;
  final ValueChanged<int>? onChanged;

  bool _namesFit(BuildContext context, double width) {
    const padding = 32.0;
    final slot = (width - 8) / names.length - padding;
    if (slot <= 0) return false;
    final measure = TextPainter(
      textDirection: Directionality.of(context),
      textScaler: MediaQuery.textScalerOf(context),
      maxLines: 1,
    );
    try {
      for (final name in names) {
        measure.text = TextSpan(
          text: name,
          style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
        );
        measure.layout();
        if (measure.width > slot) return false;
      }
      return true;
    } finally {
      measure.dispose();
    }
  }

  @override
  Widget build(BuildContext context) {
    final media = MediaQuery.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        if (reduceMotion ||
            media.accessibleNavigation ||
            media.navigationMode == NavigationMode.directional ||
            media.textScaler.scale(15) >= 23 ||
            !_namesFit(context, box.maxWidth)) {
          return Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              for (var i = 0; i < names.length; i++)
                ChoiceChip(
                  label: Text(names[i]),
                  selected: selected == i,
                  onSelected: onChanged == null ? null : (_) => onChanged!(i),
                ),
            ],
          );
        }
        return Stack(
          children: [
            ExcludeSemantics(
              child: prism.SegmentedControl<int>(
                segments: [
                  for (var i = 0; i < names.length; i++) (i, names[i]),
                ],
                value: selected,
                onChanged: (i) => onChanged?.call(i),
              ),
            ),
            Positioned.fill(
              child: Row(
                children: [
                  for (var i = 0; i < names.length; i++)
                    Expanded(
                      child: Semantics(
                        container: true,
                        button: true,
                        inMutuallyExclusiveGroup: true,
                        selected: selected == i,
                        enabled: onChanged != null,
                        label: names[i],
                        onTap: onChanged == null ? null : () => onChanged!(i),
                        child: const SizedBox.expand(),
                      ),
                    ),
                ],
              ),
            ),
          ],
        );
      },
    );
  }
}

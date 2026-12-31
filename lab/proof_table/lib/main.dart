// SPDX-License-Identifier: GPL-3.0-or-later

import 'package:material_ui/material_ui.dart';
import 'package:flutter/services.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

const host = MethodChannel('app.argentroom/proof-table');
void main() => runApp(const ProofApp());

class Plate {
  const Plate(this.id, this.name, this.png);
  final String id;
  final String name;
  final Uint8List png;
}

class ProofData {
  const ProofData(
    this.plates,
    this.current,
    this.dark,
    this.reduced,
    this.lang,
    this.words,
  );
  final List<Plate> plates;
  final String current;
  final bool dark, reduced;
  final String lang;
  final Map<String, String> words;
  static ProofData? read(Map<dynamic, dynamic>? value) {
    if (value == null) return null;
    final rows = value['plates'];
    if (rows is! List || rows.length < 2 || rows.length > 4) return null;
    final plates = <Plate>[];
    for (final row in rows) {
      if (row is! Map ||
          row['id'] is! String ||
          row['name'] is! String ||
          row['png'] is! Uint8List)
        return null;
      final bytes = row['png'] as Uint8List;
      if (bytes.isEmpty ||
          bytes.length > 300000 ||
          plates.any((p) => p.id == row['id']))
        return null;
      plates.add(Plate(row['id'], row['name'], bytes));
    }
    return ProofData(
      plates,
      value['current'] as String? ?? '',
      value['dark'] == true,
      value['reduced'] == true,
      value['lang'] as String? ?? 'en',
      Map<String, String>.from(value['words'] as Map? ?? const {}),
    );
  }
}

class ProofApp extends StatefulWidget {
  const ProofApp({super.key});
  @override
  State<ProofApp> createState() => _ProofAppState();
}

class _ProofAppState extends State<ProofApp> {
  bool loaded = false;
  ProofData? data;
  @override
  void initState() {
    super.initState();
    host
        .invokeMapMethod<dynamic, dynamic>('read')
        .then((raw) {
          if (mounted)
            setState(() {
              data = ProofData.read(raw);
              loaded = true;
            });
        })
        .catchError((Object _) {
          if (mounted) setState(() => loaded = true);
        });
  }

  @override
  Widget build(BuildContext context) {
    final d = data;
    final lang = d?.lang.split('-').first;
    // Both hosts use the same system or manually chosen theme. Paper remains neutral.
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      locale: lang == null ? null : Locale(lang),
      supportedLocales: const [
        Locale('en'),
        Locale('zh'),
        Locale('de'),
        Locale('fr'),
        Locale('ja'),
        Locale('es'),
        Locale('pt'),
        Locale('ko'),
      ],
      localizationsDelegates: GlobalMaterialLocalizations.delegates,
      builder: (context, child) => prism.Theme(
        data: prism.ThemeData(brightness: Theme.of(context).brightness),
        child: child ?? const SizedBox.shrink(),
      ),
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xff8e663d)),
        useMaterial3: true,
      ),
      darkTheme: ThemeData(
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xffcca570),
          brightness: Brightness.dark,
        ),
        useMaterial3: true,
      ),
      themeMode: d == null
          ? ThemeMode.system
          : (d.dark ? ThemeMode.dark : ThemeMode.light),
      home: d == null
          ? Scaffold(
              body: SafeArea(
                child: Center(
                  child: !loaded
                      ? const CircularProgressIndicator()
                      : Builder(
                          builder: (ctx) => TextButton.icon(
                            onPressed: () => host.invokeMethod<void>('close'),
                            icon: const Icon(Icons.arrow_back),
                            label: Text(
                              MaterialLocalizations.of(ctx).backButtonTooltip,
                            ),
                          ),
                        ),
                ),
              ),
            )
          : ProofDesk(
              d,
              onApply: (id) => host.invokeMethod<void>('apply', id),
              onClose: () => host.invokeMethod<void>('close'),
            ),
    );
  }
}

class ProofDesk extends StatefulWidget {
  const ProofDesk(
    this.data, {
    super.key,
    required this.onApply,
    required this.onClose,
  });
  final ProofData data;
  final Future<void> Function(String) onApply;
  final Future<void> Function() onClose;
  @override
  State<ProofDesk> createState() => _ProofDeskState();
}

class _ProofDeskState extends State<ProofDesk> {
  late int picked;
  bool committing = false;
  @override
  void initState() {
    super.initState();
    final i = widget.data.plates.indexWhere((p) => p.id == widget.data.current);
    picked = i < 0 ? 0 : i;
  }

  Future<void> apply() async {
    final p = widget.data.plates[picked];
    if (committing || p.id == widget.data.current) return;
    setState(() => committing = true);
    try {
      await widget.onApply(p.id);
    } on PlatformException {
      await widget.onClose();
    } finally {
      if (mounted) setState(() => committing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final d = widget.data, p = d.plates[picked], media = MediaQuery.of(context);
    final reduced = media.disableAnimations || d.reduced;
    final title = d.words['title'] ?? 'Proof table';
    Widget sampleFor(Plate plate) => Semantics(
      image: true,
      label: plate.name,
      child: ColoredBox(
        color: const Color(0xff131313),
        child: SizedBox.expand(
          child: Image.memory(
            plate.png,
            key: ValueKey(plate.id),
            fit: BoxFit.contain,
            excludeFromSemantics: true,
            gaplessPlayback: false,
            filterQuality: FilterQuality.low,
          ),
        ),
      ),
    );
    final reference = d.plates.firstWhere(
      (plate) => plate.id == d.current,
      orElse: () => d.plates.first,
    );
    return Scaffold(
      appBar: AppBar(
        leading: BackButton(onPressed: widget.onClose),
        title: Text(title),
      ),
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, bounds) {
            final large = media.textScaler.scale(15) >= 23;
            final split =
                bounds.maxWidth >= 560 && !large && p.id != reference.id;
            final sample = sampleFor(p);
            final candidate = reduced
                ? sample
                : AnimatedSwitcher(
                    duration: const Duration(milliseconds: 150),
                    switchInCurve: Curves.easeOutCubic,
                    switchOutCurve: Curves.easeInCubic,
                    child: KeyedSubtree(key: ValueKey(p.id), child: sample),
                  );
            return ListView(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
              children: [
                Text(
                  d.words['note'] ??
                      'Screen proofs, not full-resolution prints',
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
                ),
                const SizedBox(height: 12),
                SizedBox(
                  height: (bounds.maxHeight * .46).clamp(108, 480).toDouble(),
                  child: split
                      ? Row(
                          children: [
                            Expanded(child: sampleFor(reference)),
                            const SizedBox(width: 4),
                            Expanded(child: candidate),
                          ],
                        )
                      : candidate,
                ),
                const SizedBox(height: 12),
                Semantics(
                  liveRegion: true,
                  header: true,
                  child: Text(
                    split ? '${reference.name}  /  ${p.name}' : p.name,
                    style: Theme.of(context).textTheme.titleLarge,
                  ),
                ),
                const SizedBox(height: 8),
                if (!large && !reduced && bounds.maxWidth >= 340)
                  Semantics(
                    label: title,
                    child: prism.SegmentedControl<int>(
                      segments: [
                        for (var i = 0; i < d.plates.length; i++)
                          (i, (i + 1).toString().padLeft(2, '0')),
                      ],
                      value: picked,
                      onChanged: (i) {
                        if (!committing) setState(() => picked = i);
                      },
                    ),
                  )
                else
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: [
                      for (var i = 0; i < d.plates.length; i++)
                        ChoiceChip(
                          label: Text(d.plates[i].name),
                          selected: picked == i,
                          onSelected: committing
                              ? null
                              : (_) => setState(() => picked = i),
                        ),
                    ],
                  ),
                const SizedBox(height: 18),
                FilledButton.icon(
                  key: const Key('apply'),
                  onPressed: committing || p.id == d.current ? null : apply,
                  icon: const Icon(Icons.check),
                  label: Text(d.words['use'] ?? 'Use this film'),
                ),
                TextButton(
                  onPressed: committing ? null : widget.onClose,
                  child: Text(
                    MaterialLocalizations.of(context).cancelButtonLabel,
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

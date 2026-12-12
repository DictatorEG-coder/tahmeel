import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';

import 'core/strings.dart';
import 'core/theme.dart';
import 'engine/engine_api.dart';
import 'ui/downloads_page.dart';
import 'ui/home_page.dart';
import 'ui/reader_page.dart';
import 'ui/settings_page.dart';
import 'ui/tools_page.dart';

class TahmeelApp extends StatelessWidget {
  const TahmeelApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: S.appName,
    debugShowCheckedModeBanner: false,
    locale: const Locale('ar'),
    supportedLocales: const [Locale('ar')],
    localizationsDelegates: const [
      GlobalMaterialLocalizations.delegate,
      GlobalWidgetsLocalizations.delegate,
      GlobalCupertinoLocalizations.delegate,
    ],
    theme: buildTheme(NzPalette.light, Brightness.light),
    darkTheme: buildTheme(NzPalette.dark, Brightness.dark),
    themeMode: ThemeMode.system,
    home: const Shell(),
  );
}

class Shell extends StatefulWidget {
  const Shell({super.key});

  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  int _index = 0;
  StreamSubscription<String>? _readerSubscription;
  StreamSubscription<bool>? _engineUpdateSubscription;

  @override
  void initState() {
    super.initState();
    EngineApi.instance.askNotifications();
    _readerSubscription = EngineApi.instance.onOpenReaderPath.listen((_) {
      if (mounted) setState(() => _index = 4);
    });
    _engineUpdateSubscription = EngineApi.instance.onEngineUpdateTap.listen((_) {
      if (mounted) setState(() => _index = 3);
    });
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) unawaited(EngineApi.instance.consumeLaunchAction());
    });
  }

  @override
  void dispose() {
    _readerSubscription?.cancel();
    _engineUpdateSubscription?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = context.nz;
    return Scaffold(
      body: IndexedStack(
        index: _index,
        children: [
          HomePage(onStarted: () => setState(() => _index = 1), onOpenSettings: () => setState(() => _index = 3)),
          const DownloadsPage(),
          const ToolsPage(),
          SettingsPage(active: _index == 3),
          const ReaderPage(),
        ],
      ),
      bottomNavigationBar: NavigationBarTheme(
        data: NavigationBarThemeData(
          backgroundColor: p.bg,
          indicatorColor: p.raise,
          surfaceTintColor: Colors.transparent,
          labelTextStyle: WidgetStateProperty.resolveWith(
            (s) => TextStyle(
              fontSize: 11.5,
              fontFamily: 'IBMPlexSansArabic',
              color: s.contains(WidgetState.selected) ? p.accent : p.mute,
              fontWeight: s.contains(WidgetState.selected) ? FontWeight.w600 : FontWeight.w400,
            ),
          ),
          iconTheme: WidgetStateProperty.resolveWith(
            (s) => IconThemeData(color: s.contains(WidgetState.selected) ? p.accent : p.mute, size: 22),
          ),
        ),
        child: NavigationBar(
          selectedIndex: _index,
          onDestinationSelected: (i) => setState(() => _index = i),
          destinations: const [
            NavigationDestination(
              icon: Icon(Icons.home_outlined),
              selectedIcon: Icon(Icons.home_rounded),
              label: S.home,
            ),
            NavigationDestination(
              icon: Icon(Icons.download_outlined),
              selectedIcon: Icon(Icons.download_rounded),
              label: S.downloads,
            ),
            NavigationDestination(
              icon: Icon(Icons.build_outlined),
              selectedIcon: Icon(Icons.build_rounded),
              label: S.tools,
            ),
            NavigationDestination(
              icon: Icon(Icons.settings_outlined),
              selectedIcon: Icon(Icons.settings_rounded),
              label: S.settings,
            ),
            NavigationDestination(
              icon: Icon(Icons.menu_book_outlined),
              selectedIcon: Icon(Icons.menu_book_rounded),
              label: S.reader,
            ),
          ],
        ),
      ),
    );
  }
}

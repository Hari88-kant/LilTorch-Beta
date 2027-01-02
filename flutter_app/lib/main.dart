import 'package:flutter/material.dart';
import 'package:liltorch_native/liltorch_native.dart';
import 'app_controller.dart';
import 'models/app_models.dart';
import 'screens/chat_screen.dart';
import 'screens/metrics_screen.dart';
import 'screens/models_screen.dart';
import 'screens/settings_screen.dart';
import 'screens/workspace_screen.dart';
import 'theme/liltorch_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(LilTorchApp(runtime: NativeRuntime()));
}

class LilTorchApp extends StatefulWidget {
  const LilTorchApp({super.key, required this.runtime});

  final LocalRuntime runtime;

  @override
  State<LilTorchApp> createState() => _LilTorchAppState();
}

class _LilTorchAppState extends State<LilTorchApp> with WidgetsBindingObserver {
  late final AppController _controller;
  int _tab = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _controller = AppController(runtime: widget.runtime);
    _controller.initialize();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.detached) {
      _controller.handleLifecyclePaused();
    } else if (state == AppLifecycleState.resumed) {
      _controller.handleLifecycleResumed();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<ThemePreference>(
      valueListenable: _controller.themeNotifier,
      builder: (context, pref, _) {
        final platformBrightness =
            WidgetsBinding.instance.platformDispatcher.platformBrightness;
        final theme = buildLilTorchTheme(pref, platformBrightness);
        return MaterialApp(
          title: 'LilTorch',
          debugShowCheckedModeBanner: false,
          theme: theme,
          home: Builder(
            builder: (innerContext) {
              final imeOpen = MediaQuery.viewInsetsOf(innerContext).bottom > 0;
              final tokens = LilTorchSurfaceTokens.of(innerContext);
              final pages = [
                ListenableBuilder(
                  listenable: _controller,
                  builder: (_, _) => ChatScreen(
                    controller: _controller,
                    onOpenModels: () => setState(() => _tab = 1),
                  ),
                ),
                ListenableBuilder(
                  listenable: _controller,
                  builder: (_, _) => ModelsScreen(controller: _controller),
                ),
                ListenableBuilder(
                  listenable: _controller,
                  builder: (_, _) => WorkspaceScreen(controller: _controller),
                ),
                ListenableBuilder(
                  listenable: _controller,
                  builder: (_, _) => MetricsScreen(controller: _controller),
                ),
                ListenableBuilder(
                  listenable: _controller,
                  builder: (_, _) => SettingsScreen(controller: _controller),
                ),
              ];
              return Scaffold(
                body: IndexedStack(index: _tab, children: pages),
                bottomNavigationBar: imeOpen
                    ? null
                    : Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Divider(
                            height: 1,
                            thickness: 1,
                            color: tokens.hairlineBorder,
                          ),
                          NavigationBar(
                            selectedIndex: _tab,
                            elevation: 0,
                            backgroundColor:
                                Theme.of(innerContext).colorScheme.surface,
                            indicatorColor:
                                LilTorchPalette.indigo.withValues(alpha: 0.28),
                            onDestinationSelected: (i) =>
                                setState(() => _tab = i),
                            destinations: const [
                              NavigationDestination(
                                icon: Icon(Icons.chat_bubble_outline_rounded),
                                label: 'Chat',
                              ),
                              NavigationDestination(
                                icon: Icon(Icons.storage_rounded),
                                label: 'Models',
                              ),
                              NavigationDestination(
                                icon: Icon(Icons.folder_copy_outlined),
                                label: 'Docs',
                              ),
                              NavigationDestination(
                                icon: Icon(Icons.speed_rounded),
                                label: 'Metrics',
                              ),
                              NavigationDestination(
                                icon: Icon(Icons.settings_outlined),
                                label: 'Settings',
                              ),
                            ],
                          ),
                        ],
                      ),
              );
            },
          ),
        );
      },
    );
  }
}

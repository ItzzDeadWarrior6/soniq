part of 'licence.dart';

// Same colours as the Android sign-in and licence screens (LicenceUi.kt).
const _blue = Color(0xFF8FBCFF), _onBlue = Color(0xFF07152E), _fill = Color(0xFF111214);
const _line = Color(0xFF2A2C31), _muted = Color(0xFF9A9CA3), _red = Color(0xFFD9736F);
const _amber = Color(0xFFE7B65C), _green = Color(0xFF5CD69C);

TextStyle _t(double size, [int weight = 400, Color color = Colors.white]) => TextStyle(
      fontFamily: 'Figtree',
      fontSize: size,
      color: color,
      fontWeight: FontWeight.values[weight ~/ 100 - 1],
      fontVariations: [FontVariation('wght', weight.toDouble())],
    );

class LicenceGate extends StatefulWidget {
  const LicenceGate({super.key, required this.child});
  final Widget child;
  @override
  State<LicenceGate> createState() => _LicenceGateState();
}

class _LicenceGateState extends State<LicenceGate> with WindowListener {
  final _email = TextEditingController(), _password = TextEditingController(), _key = TextEditingController();
  late final Timer _timer;
  bool _checked = false, _busy = false, _success = false;
  bool _register = false, _remember = true, _visible = false, _amberNote = false;
  String? _note;

  @override
  void initState() {
    super.initState();
    windowManager.addListener(this);
    Licence.verify().whenComplete(() {
      if (mounted) setState(() => _checked = true);
    });
    _timer = Timer.periodic(const Duration(seconds: 30), (_) async {
      await Licence.verify();
      if (mounted) setState(() {});
    });
  }

  @override
  void dispose() {
    windowManager.removeListener(this);
    _timer.cancel();
    super.dispose();
  }

  // Close is intercepted app-wide, and the app's own handler isn't mounted on these screens.
  @override
  void onWindowClose() async {
    if (Licence.active.value) return;
    await windowManager.setPreventClose(false);
    await windowManager.close();
  }

  void _say(String? note, {bool amber = false}) => setState(() {
        _note = note;
        _amberNote = amber;
      });

  Future<void> _run(Future<void> Function() action, {bool activating = false}) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _note = null;
    });
    try {
      await action();
      await Licence.verify();
      if (activating) {
        if (Licence.active.value) {
          _success = true;
          _key.clear();
        } else {
          _say('This licence is not active.');
        }
      }
    } on HttpException catch (e) {
      final message = e.message.substring(e.message.indexOf(':') + 2);
      if (activating && e.message.startsWith('400')) {
        _say('Invalid key. It is wrong or already used.');
      } else if (!activating && e.message.startsWith('401')) {
        _say('Wrong email or password. Please try again.');
      } else {
        _say(message);
      }
    } catch (_) {
      _say("Can't reach SONIQ. Check your connection and retry.", amber: true);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _signIn() {
    if (!RegExp(r'^\S+@\S+\.\S+$').hasMatch(_email.text.trim())) return _say('Enter a valid email address.');
    if (_password.text.length < 8) return _say('Use at least 8 characters for the password.');
    _run(() async {
      await Licence.signIn(_register ? 'register' : 'login', _email.text.trim(), _password.text, remember: _remember);
      _password.clear();
    });
  }

  void _activate() {
    if (_key.text.length == 14) _run(() => Licence.activate(_key.text), activating: true);
  }

  void _buy() {
    const url = '$_server/premium';
    Platform.isWindows ? Process.run('rundll32', ['url.dll,FileProtocolHandler', url]) : Process.run('xdg-open', [url]);
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<bool>(
        valueListenable: Licence.active,
        builder: (context, active, _) {
          if (active && !_busy && !_success) return widget.child;
          return MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: ThemeData(brightness: Brightness.dark, fontFamily: 'Figtree', colorScheme: const ColorScheme.dark(primary: _blue, onPrimary: _onBlue)),
            home: Scaffold(
              backgroundColor: Colors.black,
              body: DecoratedBox(
                decoration: const BoxDecoration(
                  gradient: RadialGradient(center: Alignment.topCenter, radius: 0.95, colors: [Color(0xFF0A1B36), Colors.black]),
                ),
                child: Column(children: [
                  const SizedBox(height: 32, child: WindowCaption(brightness: Brightness.dark, backgroundColor: Colors.transparent)),
                  Expanded(
                    child: Center(
                      child: SingleChildScrollView(
                        padding: const EdgeInsets.symmetric(horizontal: 28, vertical: 16),
                        child: SizedBox(
                          width: 380,
                          child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: _page(active)),
                        ),
                      ),
                    ),
                  ),
                ]),
              ),
            ),
          );
        },
      );

  List<Widget> _page(bool active) {
    if (!_checked) return const [Center(child: CircularProgressIndicator())];
    if (_success && active) return _done();
    return Licence.signedIn ? _licence() : _login();
  }

  List<Widget> _head(String title, String subtitle, double logo) => [
        Image.asset('assets/brand/soniq-logo.png', height: logo),
        Text('SONIQ', textAlign: TextAlign.center, style: _t(26, 700)),
        const SizedBox(height: 20),
        Text(title, textAlign: TextAlign.center, style: _t(28, 800)),
        Text(subtitle, textAlign: TextAlign.center, style: _t(15, 400, _muted)),
      ];

  Widget _card(String text, Color color) => Container(
        margin: const EdgeInsets.only(top: 18),
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: color.withValues(alpha: 0.14),
          border: Border.all(color: color.withValues(alpha: 0.4)),
          borderRadius: BorderRadius.circular(14),
        ),
        child: Row(children: [
          Icon(Icons.error_outline, color: color, size: 20),
          const SizedBox(width: 12),
          Expanded(child: Text(text, style: _t(14, 400, color))),
        ]),
      );

  OutlineInputBorder _border(Color color) => OutlineInputBorder(borderRadius: BorderRadius.circular(16), borderSide: BorderSide(color: color));

  InputDecoration _decor(String hint, [IconData? icon, Widget? trailing]) => InputDecoration(
        hintText: hint,
        hintStyle: _t(16, 400, _muted),
        filled: true,
        fillColor: _fill,
        prefixIcon: icon == null ? null : Icon(icon, color: _muted, size: 20),
        suffixIcon: trailing,
        contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 18),
        enabledBorder: _border(_line),
        focusedBorder: _border(_blue),
      );

  Widget _label(String text) => Padding(padding: const EdgeInsets.only(top: 14, bottom: 6), child: Text(text, style: _t(13, 500)));

  Widget _primary(String text, VoidCallback? onTap) => Padding(
        padding: const EdgeInsets.only(top: 16),
        child: FilledButton(
          onPressed: _busy ? null : onTap,
          style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(56), shape: const StadiumBorder()),
          child: _busy ? const SizedBox.square(dimension: 20, child: CircularProgressIndicator(strokeWidth: 2)) : Text(text, style: _t(17, 700, onTap == null ? _muted : _onBlue)),
        ),
      );

  Widget _link(String text, VoidCallback onTap, [Color color = _blue]) =>
      TextButton(onPressed: _busy ? null : onTap, child: Text(text, style: _t(15, color == _blue ? 700 : 400, color)));

  List<Widget> _login() => [
        ..._head(_register ? 'Create your account' : 'Welcome back', _register ? 'Your music, on every device' : 'Sign in to keep listening', 104),
        if (_note != null) _card(_note!, _amberNote ? _amber : _red),
        _label('Email'),
        TextField(controller: _email, style: _t(16), textInputAction: TextInputAction.next, decoration: _decor('you@example.com', Icons.email_outlined)),
        _label('Password'),
        TextField(
          controller: _password,
          style: _t(16),
          obscureText: !_visible,
          onSubmitted: (_) => _signIn(),
          decoration: _decor(
            'At least 8 characters',
            Icons.lock_outline,
            IconButton(
              tooltip: _visible ? 'Hide password' : 'Show password',
              icon: Icon(_visible ? Icons.visibility_outlined : Icons.visibility_off_outlined, color: _muted),
              onPressed: () => setState(() => _visible = !_visible),
            ),
          ),
        ),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          title: Text('Remember me', style: _t(15)),
          value: _remember,
          onChanged: (v) => setState(() => _remember = v),
        ),
        _primary(_register ? 'Create account' : 'Log in', _signIn),
        _link(_register ? 'I already have an account' : 'New to SONIQ? Create an account', () => setState(() {
              _register = !_register;
              _note = null;
            })),
      ];

  List<Widget> _licence() {
    final expired = Licence.until > 0 && Licence.until * 1000 < DateTime.now().millisecondsSinceEpoch;
    return [
      ..._head('Activate your licence', 'One time on this PC. Signed in as\n${Licence.email}', 88),
      if (_note != null)
        _card(_note!, _amberNote ? _amber : _red)
      else if (Licence.offline)
        _card('No connection. SONIQ needs the internet to check your licence.', _amber)
      else if (expired)
        _card('Licence expired. Renew to keep listening.', _amber),
      _label('Licence key'),
      TextField(
        controller: _key,
        textAlign: TextAlign.center,
        style: _t(22, 700).copyWith(letterSpacing: 3),
        decoration: _decor('XXXX-XXXX-XXXX'),
        onChanged: (_) => setState(() => _note = null),
        onSubmitted: (_) => _activate(),
        inputFormatters: [
          TextInputFormatter.withFunction((old, value) {
            var raw = value.text.toUpperCase().replaceAll(RegExp('[^A-Z0-9]'), '');
            if (raw.length > 12) raw = raw.substring(0, 12);
            final text = raw.replaceAllMapped(RegExp(r'.{4}(?=.)'), (m) => '${m[0]}-');
            return TextEditingValue(text: text, selection: TextSelection.collapsed(offset: text.length));
          }),
        ],
      ),
      const SizedBox(height: 8),
      Row(children: [
        for (var i = 0; i < 3; i++)
          Expanded(child: Container(height: 3, margin: const EdgeInsets.symmetric(horizontal: 4), color: _key.text.replaceAll('-', '').length >= (i + 1) * 4 ? _blue : _line)),
      ]),
      if (Licence.offline && _key.text.length != 14)
        _primary('Retry', () => _run(() async {}))
      else
        _primary('Activate licence', _key.text.length == 14 ? _activate : null),
      _link('Buy or renew a key', _buy),
      _link('Log out', () => _run(Licence.logout), _muted),
    ];
  }

  List<Widget> _done() {
    final date = DateTime.fromMillisecondsSinceEpoch(Licence.until * 1000);
    return [
      const Icon(Icons.check_circle, color: _green, size: 112),
      const SizedBox(height: 20),
      Text('Licence activated', textAlign: TextAlign.center, style: _t(28, 800)),
      Text("You won't be asked again on this PC", textAlign: TextAlign.center, style: _t(15, 400, _muted)),
      const SizedBox(height: 16),
      Text(date.year >= 2100 ? 'Expires: never' : 'Expires: ${date.day}/${date.month}/${date.year}', textAlign: TextAlign.center, style: _t(15, 700)),
      _primary('Start listening', () => setState(() => _success = false)),
    ];
  }
}

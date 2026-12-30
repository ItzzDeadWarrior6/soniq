import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:media_kit/media_kit.dart';
import 'package:window_manager/window_manager.dart';

part 'licence_ui.dart';

const _server = 'https://soniq.vampiremart.store';

/// Locked until the server says otherwise.
class Licence {
  static final active = ValueNotifier<bool>(false);
  static final _players = <Player>[];
  static const _store = FlutterSecureStorage();
  static String? _access;
  static Future<void>? _checking;
  static String? _refresh;
  static bool _remember = true;
  static bool signedIn = false, offline = false;
  static String email = '';
  static int until = 0; // seconds

  static Future<void> logout() async {
    try {
      await _send('/v1/logout', {});
    } catch (_) {}
    _access = _refresh = null;
    signedIn = false;
    until = 0;
    await _store.delete(key: 'soniq_refresh');
    _set(false);
  }

  static void guard(Player player) {
    _players.add(player);
    player.stream.playing.listen((playing) {
      if (playing && !active.value) player.pause();
    });
  }

  static void _set(bool value) {
    active.value = value;
    if (value) return;
    for (final p in _players) {
      p.pause().catchError((_) {});
    }
  }

  static Future<Map<String, dynamic>> _send(String path, [Map<String, Object>? body]) async {
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 10);
    try {
      final req = await client.openUrl(body == null ? 'GET' : 'POST', Uri.parse('$_server$path'));
      if (_access != null) req.headers.set('authorization', 'Bearer $_access');
      if (body != null) req.add(utf8.encode(jsonEncode(body)));
      final res = await req.close().timeout(const Duration(seconds: 15));
      final json = jsonDecode(await res.transform(utf8.decoder).join()) as Map<String, dynamic>;
      if (res.statusCode != 200) throw HttpException('${res.statusCode}: ${json['error']}');
      return json;
    } finally {
      client.close();
    }
  }

  static Future<void> _save(Map<String, dynamic> session) async {
    _access = session['access'] as String;
    _refresh = session['refresh'] as String;
    signedIn = true;
    if (_remember) {
      await _store.write(key: 'soniq_refresh', value: _refresh);
    } else {
      await _store.delete(key: 'soniq_refresh');
    }
  }

  static Future<void> signIn(String path, String email, String password, {bool remember = true}) async {
    _access = null;
    _remember = remember;
    await _save(await _send('/v1/$path', {'email': email, 'password': password, 'device': '${Platform.operatingSystem} ${Platform.localHostname}'}));
  }

  static Future<void> activate(String key) => _send('/v1/activate', {'key': key});

  // One check at a time: refresh tokens rotate, so parallel refreshes would fail.
  static Future<void> verify() => _checking ??= _verify().whenComplete(() => _checking = null);

  static Future<void> _verify() async {
    try {
      Map<String, dynamic> me;
      try {
        if (_access == null) throw const HttpException('401');
        me = await _send('/v1/me');
      } on HttpException catch (e) {
        final token = _refresh ?? await _store.read(key: 'soniq_refresh');
        signedIn = token != null;
        if (!e.message.startsWith('401') || token == null) rethrow;
        _access = null;
        await _save(await _send('/v1/refresh', {'refresh': token}));
        me = await _send('/v1/me');
      }
      signedIn = true;
      offline = false;
      email = '${me['email'] ?? email}';
      until = (me['premiumUntil'] as num).toInt();
      _set(me['premium'] == true && until * 1000 > DateTime.now().millisecondsSinceEpoch);
    } on HttpException catch (e) {
      if (e.message.startsWith('401')) {
        _access = _refresh = null;
        signedIn = false;
        await _store.delete(key: 'soniq_refresh');
      }
      _set(false);
    } catch (_) {
      offline = true;
      _set(false);
    }
  }
}


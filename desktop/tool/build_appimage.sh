#!/usr/bin/env bash
# Run from desktop/ after "flutter build linux --release". Needs VERSION.
set -eo pipefail
RUNNER_TEMP="${RUNNER_TEMP:-/tmp}"
export VERSION="${VERSION:?set VERSION}"
echo "Building AppImage for version $VERSION"
TOOLS="$RUNNER_TEMP/appimage-tools"
mkdir -p "$TOOLS" AppDir/usr/bin
cp -a build/linux/x64/release/bundle/. AppDir/usr/bin/
wget -q -O "$TOOLS/linuxdeploy" https://github.com/linuxdeploy/linuxdeploy/releases/download/continuous/linuxdeploy-x86_64.AppImage
wget -q -O "$TOOLS/linuxdeploy-plugin-gtk.sh" https://raw.githubusercontent.com/linuxdeploy/linuxdeploy-plugin-gtk/master/linuxdeploy-plugin-gtk.sh
wget -q -O "$TOOLS/appimagetool" https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage
chmod +x "$TOOLS/linuxdeploy" "$TOOLS/linuxdeploy-plugin-gtk.sh" "$TOOLS/appimagetool"
export PATH="$TOOLS:$PATH"
export ARCH=x86_64
# hotkey_manager_linux links libkeybinder-3.0.so.0 at runtime
# (same reason nfpm deb/rpm declare it as a dependency): force
# it into the image so global hotkeys work on distros that
# don't ship keybinder3. Resolved via ldconfig with the
# Ubuntu multiarch path as fallback.
KEYBINDER_LIB="$(ldconfig -p 2>/dev/null | awk '/libkeybinder-3.0.so.0 / && !f {print $NF; f=1}')"
if [ -z "$KEYBINDER_LIB" ]; then
  KEYBINDER_LIB="/usr/lib/x86_64-linux-gnu/libkeybinder-3.0.so.0"
fi
echo "Using keybinder lib: $KEYBINDER_LIB"
ls -la "$KEYBINDER_LIB"
"$TOOLS/linuxdeploy" --appimage-extract-and-run \
  --appdir AppDir \
  -d linux/packaging/soniq-appimage.desktop \
  -i linux/packaging/soniq.png \
  --plugin gtk \
  --library "$KEYBINDER_LIB"
# linuxdeploy should have vendored keybinder via --library
# above (or via the hotkey plugin's NEEDED entry); verify so
# a silently-missing lib never ships. Fall back to a manual
# copy if the deploy step didn't place it.
if ! ls AppDir/usr/lib/libkeybinder-3.0.so* >/dev/null 2>&1; then
  echo "::warning::linuxdeploy did not vendor libkeybinder, copying manually"
  cp -a "$KEYBINDER_LIB" AppDir/usr/lib/
fi
echo "--- vendored keybinder:"
ls -la AppDir/usr/lib/libkeybinder*
# Dart dlopens UNVERSIONED names first (media_kit: libmpv.so,
# sqflite: libsqlite3.so) but linuxdeploy vendors only SONAMEs.
# Without these, the opens hit host -devel symlinks => a second
# copy of the lib (loader dedups by file, not name) => SIGSEGV.
# Same inode => one instance everywhere.
ln -sf libmpv.so.2 AppDir/usr/lib/libmpv.so
ln -sf libsqlite3.so.0 AppDir/usr/lib/libsqlite3.so
# WebKit2GTK helpers: libwebkit2gtk-4.1.so.0 spawns
# WebKitNetworkProcess/WebKitWebProcess/WebKitGPUProcess from a
# compile-time absolute path (/usr/lib/x86_64-linux-gnu/
# webkit2gtk-4.1 on Ubuntu). linuxdeploy bundles the .so (via the
# webview plugin's NEEDED chain) but NOT the helper executables,
# so off-Ubuntu the spawn fails with "No such file or directory"
# and WebKit SIGTRAPs the whole app. WEBKIT_EXEC_PATH was removed
# upstream, so ship the helpers and byte-patch the path (below).
WEBKIT_SRC="/usr/lib/x86_64-linux-gnu/webkit2gtk-4.1"
WEBKIT_DST="AppDir/usr/lib/webkit2gtk-4.1"
if [ ! -d "$WEBKIT_SRC" ]; then
  echo "::error::WebKit helper dir missing: $WEBKIT_SRC"
  exit 1
fi
mkdir -p "$WEBKIT_DST"
cp -a "$WEBKIT_SRC"/. "$WEBKIT_DST/"
find "$WEBKIT_DST" -type f -perm -111 -print0 | while IFS= read -r -d '' elf; do
  if grep -q ELF <<< "$(file "$elf")"; then
    patchelf --set-rpath '$ORIGIN/..' "$elf" 2>/dev/null || true
  fi
done
# The injected bundle (and any other .so in the helper tree) is a
# plain shared object, not an executable, so the -perm -111 pass
# above skipped it: its dependencies (libwebkit2gtk, JSC, ...)
# then failed to resolve ("libwebkit2gtkinjectedbundle.so: cannot
# open shared object file"). Point them at usr/lib too.
find "$WEBKIT_DST" -type f -name '*.so*' -print0 | while IFS= read -r -d '' so; do
  patchelf --set-rpath '$ORIGIN:$ORIGIN/..:$ORIGIN/../..' "$so" 2>/dev/null || true
done
# WebKitWebProcess looks for the injected bundle directly under the helper root
# rather than the injected-bundle/ subdirectory.
if [ -f "$WEBKIT_DST/injected-bundle/libwebkit2gtkinjectedbundle.so" ]; then
  ln -sf injected-bundle/libwebkit2gtkinjectedbundle.so "$WEBKIT_DST/libwebkit2gtkinjectedbundle.so"
fi
echo "--- vendored webkit helpers:"
ls -la "$WEBKIT_DST"
# GIO TLS modules: the gtk plugin copies libgio but not the
# $libdir/gio/modules dir holding glib-networking's
# libgiognutls.so. Without it WebKit reports "TLS is not
# available" on the first HTTPS request off-Debian (masked on
# Ubuntu by the host fallback path).
GIO_SRC="/usr/lib/x86_64-linux-gnu/gio/modules"
GIO_DST="AppDir/usr/lib/gio/modules"
if [ ! -d "$GIO_SRC" ]; then
  echo "::error::GIO modules dir missing: $GIO_SRC (is glib-networking installed?)"
  exit 1
fi
mkdir -p "$GIO_DST"
cp -a "$GIO_SRC"/. "$GIO_DST/"
find "$GIO_DST" -name '*.so' -print0 | while IFS= read -r -d '' so; do
  patchelf --set-rpath '$ORIGIN/../..' "$so" 2>/dev/null || true
done
# Never ship the libproxy GIO module: it loads the HOST's
# libproxy backend, which on newer distros (Fedora 44: glib 2.88)
# needs glib symbols (g_once_init_leave_pointer) the bundled,
# older glib does not have -> "Failed to load module
# libgiolibproxy.so". Direct connections are used instead.
rm -f "$GIO_DST"/libgiolibproxy.so
# Same class of clash: the bundled OpenSSL 3.0 / nghttp2 shadow
# the host's through LD_LIBRARY_PATH and break the HOST's libcurl
# ("version OPENSSL_3.2.0 not found (required by libcurl.so.4)",
# "undefined symbol nghttp2_option_set_no_rfc9113_..."). TLS and
# HTTP/2 libraries are ABI-stable and present on every distro
# that ships OpenSSL 3, so use the host's, never a bundled copy.
# GPU stack: Mesa/GL/EGL/GBM/DRM/Wayland must come from the HOST so
# they match its kernel driver. A bundled (Ubuntu 22.04) copy next
# to a rolling-release Mesa (Arch) is the classic AppImage black
# window: the app starts, the GL context never presents a frame.
for pat in 'libGL.so*' 'libGLX*.so*' 'libGLdispatch.so*' 'libEGL.so*' \
           'libGLESv2.so*' 'libgbm.so*' 'libdrm*.so*' \
           'libwayland-*.so*' 'libvulkan.so*' 'libxcb-dri*.so*' \
           'libglapi.so*' 'libLLVM*.so*'; do
  find AppDir/usr/lib -maxdepth 1 -name "$pat" -print -delete
done
for pat in 'libssl.so*' 'libcrypto.so*' 'libnghttp2.so*' 'libcurl.so*'; do
  find AppDir/usr/lib -maxdepth 1 -name "$pat" -print -delete
done
echo "--- vendored GIO modules:"
ls -la "$GIO_DST"
# Byte-patch the hardcoded helper path inside the bundled
# libwebkit: the /tmp replacement must fit (NUL-padded when
# shorter). Fails the job if the string is absent or the
# replacement is too long, so a broken image never ships.
python3 - "AppDir/usr/lib/libwebkit2gtk-4.1.so*" "/usr/lib/x86_64-linux-gnu/webkit2gtk-4.1" "/tmp/.soniq-webkit/webkit2gtk-4.1" <<'PY'
import glob, os, sys
lib_pattern, old, new = sys.argv[1], sys.argv[2].encode(), sys.argv[3].encode()
if len(new) > len(old):
    sys.exit(f"FATAL: replacement {new!r} longer than original {old!r}")
padded = new + b'\x00' * (len(old) - len(new))
total = 0
for path in glob.glob(lib_pattern):
    if os.path.islink(path):
        continue
    data = open(path, 'rb').read()
    count = data.count(old)
    if count:
        open(path, 'wb').write(data.replace(old, padded))
        print(f"Patched {count} occurrence(s) in {path}")
        total += count
if total == 0:
    sys.exit(f"FATAL: hardcoded WebKit path {old!r} not found in {lib_pattern}")
PY
# Custom AppRun wrapper: keep linuxdeploy's generated AppRun as
# AppRun.real and symlink the patched /tmp helper path at the
# bundled helpers before launch. Also export the bundled GIO
# module dir and disable WebKit's bubblewrap sandbox (its fresh
# mount namespace cannot see the AppImage FUSE mount, so helpers
# spawned inside it can't reach the bundle; standard practice for
# AppImage-packaged WebKitGTK). No `set -e`: wrapper failures
# must fall through to the real AppRun, never block launch.
mv AppDir/AppRun AppDir/AppRun.real
cat > AppDir/AppRun <<'EOF'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
if [ -d "$HERE/usr/lib/webkit2gtk-4.1" ]; then
  mkdir -p /tmp/.soniq-webkit
  ln -snf "$HERE/usr/lib/webkit2gtk-4.1" /tmp/.soniq-webkit/webkit2gtk-4.1
  export WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1
fi
if [ -d "$HERE/usr/lib/gio/modules" ]; then
  export GIO_MODULE_DIR="$HERE/usr/lib/gio/modules"
fi
# Host GTK modules (canberra, PackageKit) are built against the
# host GTK, not the bundled one: loading them only prints
# "Failed to load module" and can crash. WebKit's dmabuf
# renderer fails to set up its compositor on several Mesa
# stacks ("Failed to setup compositor shaders").
unset GTK_MODULES
export WEBKIT_DISABLE_DMABUF_RENDERER=1
# Modern glibc (Arch, Fedora, openSUSE) strictly validates chunk sizes in free().
# Bundled GLib 2.72's slice allocator causes `free(): invalid size` aborts when
# plugins (desktop_webview_window) free GList/slice structures via g_free().
export G_SLICE=always-malloc

# Proprietary NVIDIA on Wayland: GTK's Wayland GL path commonly
# presents nothing (black window). XWayland is reliable there.
if [ -n "$WAYLAND_DISPLAY" ] && [ -z "$GDK_BACKEND" ] \
   && [ -e /proc/driver/nvidia/version ]; then
  export GDK_BACKEND=x11
fi

# Handle legacy OpenGL (< 3.0 / missing glBlitFramebuffer) or explicit flags
USE_SOFTWARE=0
for arg in "$@"; do
  case "$arg" in
    --no-enable-impeller|--disable-impeller|--enable-software-rendering|--software)
      USE_SOFTWARE=1
      ;;
  esac
done

if [ "$KATMUSIC_DISABLE_IMPELLER" = "1" ] || [ "$KATMUSIC_FORCE_SOFTWARE" = "1" ]; then
  USE_SOFTWARE=1
fi

if [ "$USE_SOFTWARE" = "0" ] && command -v glxinfo >/dev/null 2>&1; then
  GL_VER="$(glxinfo 2>/dev/null | grep -i "OpenGL version string:" | head -n1 | sed -E 's/.*OpenGL version string: ([0-9]+\.[0-9]+).*/\1/')"
  if [ -n "$GL_VER" ]; then
    MAJOR="$(echo "$GL_VER" | cut -d. -f1)"
    if [ "$MAJOR" -lt 3 ] 2>/dev/null; then
      USE_SOFTWARE=1
    fi
  fi
fi

if [ "$USE_SOFTWARE" = "1" ]; then
  export LIBGL_ALWAYS_SOFTWARE=1
fi

exec "$HERE/AppRun.real" "$@"
EOF
chmod +x AppDir/AppRun
echo "--- AppRun wrapper:"
cat AppDir/AppRun
"$TOOLS/appimagetool" --appimage-extract-and-run \
  AppDir "SONIQ-${VERSION}-x86_64.AppImage"
ls -la "SONIQ-${VERSION}-x86_64.AppImage"

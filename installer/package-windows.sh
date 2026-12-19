#!/usr/bin/env bash
# Builds the Windows setup program and the portable zip of MedStore Pro.
#
#   installer/package-windows.sh            (run from the project folder, after "mvn -B package")
#
# Optional: MYSQL_DIR (see below) for the "This PC only" mode.
# Needs: a JDK 17+ with jpackage (JAVA_HOME or PATH), and WiX Toolset 3 (candle.exe, light.exe)
# on PATH for the setup program. Output goes to target/dist/.
#
# The installed app is the launcher (with a private Java runtime) plus the desktop app jar.
# The launcher copies the jar into %LOCALAPPDATA%\MedStore and installs signed updates from the server.
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$(pwd)"
VERSION="${1:-$(sed -n 's#^    <version>\(.*\)</version>#\1#p' pom.xml | head -1)}"
NAME="MedStore Pro"
UPGRADE_UUID="5b1c2f0e-8d3a-4e7b-9c41-6a2f0d9e7b13"   # never change: lets new setups replace old installs

JPACKAGE="jpackage"
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/jpackage" -o -x "$JAVA_HOME/bin/jpackage.exe" ]; then
  JPACKAGE="$JAVA_HOME/bin/jpackage"
fi

for jar in launcher/target/medstore-launcher.jar desktop/target/medstore-desktop.jar; do
  [ -f "$jar" ] || { echo "Missing $jar: run 'mvn -B package' first" >&2; exit 1; }
done

WORK="$ROOT/target/installer"
DIST="$ROOT/target/dist"
rm -rf "$WORK" "$DIST"
mkdir -p "$WORK/input" "$DIST"
cp launcher/target/medstore-launcher.jar desktop/target/medstore-desktop.jar "$WORK/input/"

# "This PC only" mode needs MySQL next to the app (app\mysql). MYSQL_DIR = a trimmed MySQL folder
# (bin\mysqld.exe, bin\mysqladmin.exe, the DLLs, share\english, share\charsets, lib\private, LICENSE).
if [ -n "${MYSQL_DIR:-}" ]; then
  [ -f "$MYSQL_DIR/bin/mysqld.exe" ] || { echo "MYSQL_DIR has no bin/mysqld.exe" >&2; exit 1; }
  cp -r "$MYSQL_DIR" "$WORK/input/mysql"
  echo "Including MySQL from $MYSQL_DIR"
else
  echo "WARNING: MYSQL_DIR not set: the \"This PC only\" mode will not be available in this build" >&2
fi

# Modules for the private runtime. Native commands (javaw.exe) are kept: the launcher uses them to start the app.
# Modules this JDK does not have (some were merged into java.base in newer JDKs) are left out.
WANTED="java.se jdk.unsupported jdk.crypto.ec jdk.crypto.mscapi jdk.charsets jdk.localedata jdk.zipfs jdk.accessibility jdk.net jdk.management"
JAVA="${JPACKAGE%jpackage}java"
AVAILABLE="$("$JAVA" --list-modules | sed 's/@.*//' | tr -d '\r')"
MODULES=""
for m in $WANTED; do
  if grep -qx "$m" <<<"$AVAILABLE"; then MODULES="${MODULES:+$MODULES,}$m"; else echo "(skipping module $m: not in this JDK)"; fi
done
echo "Runtime modules: $MODULES"
COMMON=(
  --name "$NAME"
  --app-version "$VERSION"
  --vendor "Lucky"
  --description "MedStore Pro - pharmacy and medical-store management (software created by Lucky)"
  --copyright "Copyright (c) 2026 Lucky. All rights reserved."
  --icon "$ROOT/installer/medstore.ico"
  --input "$WORK/input"
  --main-jar medstore-launcher.jar
  --main-class com.medstore.launcher.Launcher
  --add-modules "$MODULES"
  --jlink-options "--strip-debug --no-man-pages --no-header-files"
)

echo "== Portable app ($VERSION)"
"$JPACKAGE" --type app-image --dest "$WORK/image" "${COMMON[@]}"
[ -f "$WORK/image/$NAME/runtime/bin/javaw.exe" ] || { echo "The runtime has no javaw.exe" >&2; exit 1; }
( cd "$WORK/image" && powershell -NoProfile -Command \
    "Compress-Archive -Path '$NAME' -DestinationPath '$(cygpath -w "$DIST")\\MedStore-Pro-$VERSION-portable.zip' -Force" )

echo "== Setup program ($VERSION)"
"$JPACKAGE" --type exe --dest "$WORK/exe" "${COMMON[@]}" \
  --win-per-user-install --win-dir-chooser --win-menu --win-menu-group "$NAME" --win-shortcut \
  --win-shortcut-prompt --win-upgrade-uuid "$UPGRADE_UUID" \
  --about-url "https://github.com/LuckyKrishnani/medstore-pro"
mv "$WORK/exe/"*.exe "$DIST/MedStore-Pro-Setup-$VERSION.exe"

ls -l "$DIST"

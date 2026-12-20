#!/usr/bin/env bash
# Signs the desktop app of a GitHub release so every installed copy updates itself.
# Run it on the release PC (the only place the private release key exists), after GitHub
# Actions has published the release:
#
#   tools/publish-update.sh 2.2.0
#
# It downloads medstore-desktop.jar from release v2.2.0, signs it with
# %USERPROFILE%\.medstore-release\release-private.key (tools/ReleaseTool.java), and adds to the release:
#   medstore-desktop-2.2.0.jar, 2.2.0.release.json   (for cloud servers: install-server.sh copies them in)
#   latest.release.json                              ("This PC only" installs check this one)
# Needs: Java 17+, the common module built at this version (mvn -B package), and a GitHub login in git.
set -euo pipefail

cd "$(dirname "$0")/.."
VER="${1:?usage: tools/publish-update.sh 2.2.0}"
TAG="v$VER"
REPO="LuckyKrishnani/medstore-pro"
API="https://api.github.com/repos/$REPO"
JAVA="java"
[ -n "${JAVA_HOME:-}" ] && JAVA="$JAVA_HOME/bin/java"
COMMON="common/target/medstore-common-$VER.jar"
[ -f "$COMMON" ] || { echo "Build first (mvn -B package): $COMMON is missing" >&2; exit 1; }

OUT="dist/update-$VER"
rm -rf "$OUT"; mkdir -p "$OUT"
echo "== Downloading medstore-desktop.jar from $TAG"
curl -fsSL --retry 5 --retry-all-errors -o "$OUT/medstore-desktop.jar" "https://github.com/$REPO/releases/download/$TAG/medstore-desktop.jar"

NOTES="release-notes/$VER-en.txt"
if [ ! -f "$NOTES" ]; then
  NOTES="$OUT/notes-en.txt"
  echo "MedStore Pro $VER. What's new: https://github.com/$REPO/releases/tag/$TAG" > "$NOTES"
fi

echo "== Signing"
"$JAVA" -cp "$COMMON" tools/ReleaseTool.java make "$OUT/medstore-desktop.jar" "$VER" - "$NOTES" - - "$OUT"
cp "$OUT/$VER.release.json" "$OUT/latest.release.json"

echo "== Uploading to the GitHub release"
TOKEN="$(printf "protocol=https\nhost=github.com\n\n" | GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git credential fill | sed -n 's/^password=//p')"
[ -n "$TOKEN" ] || { echo "No GitHub login found in git" >&2; exit 1; }
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json")
REL="$(curl -fsS "${AUTH[@]}" "$API/releases/tags/$TAG")"
RID="$(printf '%s' "$REL" | grep -m1 '"id":' | grep -o '[0-9]\+')"
[ -n "$RID" ] || { echo "Release $TAG not found" >&2; exit 1; }

for f in "medstore-desktop-$VER.jar" "$VER.release.json" "latest.release.json"; do
  # Replace an asset of the same name (re-running the script is safe).
  OLD="$(printf '%s' "$REL" | tr -d '\n' | grep -o '"id": *[0-9]*, *"node_id": *"[^"]*", *"name": *"'"$f"'"' | grep -o '"id": *[0-9]*' | grep -o '[0-9]*' || true)"
  [ -n "$OLD" ] && curl -fsS -X DELETE "${AUTH[@]}" "$API/releases/assets/$OLD" >/dev/null
  TYPE="application/json"; case "$f" in *.jar) TYPE="application/java-archive";; esac
  curl -fsS "${AUTH[@]}" -H "Content-Type: $TYPE" --data-binary @"$OUT/$f" \
    "https://uploads.github.com/repos/$REPO/releases/$RID/assets?name=$f" | grep -o '"state": *"[a-z]*"' | sed "s/^/  $f: /"
done
echo "Done. Installed copies will update to $VER at their next start."

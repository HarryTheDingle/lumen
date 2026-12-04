#!/usr/bin/env bash
# ios/sidestore.sh: publishes Lumen for SideStore, which signs and renews it on the iPhone and iPad itself.
#
#   ios/sidestore.sh "What's new, one line"
#
# The version is the TV's (lumen3's versionName in tv/build.gradle.kts), so both apps read the same; an iPhone and
# iPad update between TV releases adds a fourth number (3.6.0.1, 3.6.0.2…) so SideStore still sees it as newer.
# LUMEN_IOS_VERSION=… sets it yourself.
#
# Builds the engine and app optimised (Release), unsigned (SideStore signs it with its own Apple ID), as an IPA;
# puts it on a GitHub pre-release "ios-v<version>" of this repo; and adds the version to the SideStore source,
# kept in ios/sidestore/source.json and served from the "ios-source" pre-release:
#
#   https://github.com/HarryTheDingle/lumen/releases/download/ios-source/source.json
#
# (Pre-releases, never "Latest": the TV's updater reads the latest release, and skips tags that aren't versions.)
set -euo pipefail
cd "$(dirname "$0")"
NOTES="${1:-}"
REPO=HarryTheDingle/lumen
TV="$(awk '/create\("lumen3"\)/{f=1} f && /versionName/{gsub(/[^0-9.]/,"",$3); print $3; exit}' ../tv/build.gradle.kts)"
VERSION="${LUMEN_IOS_VERSION:-$TV}"
if [ -z "${LUMEN_IOS_VERSION:-}" ]; then
  n=0
  while gh release view "ios-v$VERSION" --repo "$REPO" >/dev/null 2>&1; do n=$((n + 1)); VERSION="$TV.$n"; done
fi
TAG="ios-v$VERSION"
BUILD="$(git rev-list --count HEAD)"
OUT="$(mktemp -d)"
step() { printf '\n\033[1m%s\033[0m\n' "$*"; }

if gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then echo "$TAG is already published: use a higher version"; exit 1; fi

step "Engine"
(cd .. && JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}" ./gradlew -q :engine:assembleLumosEngineReleaseXCFramework)

step "App $VERSION ($BUILD)"
xcodegen generate --quiet
TMDB_KEY="$(sed -n 's/^tmdbKey=//p' ../tv/lumen-keystore.properties 2>/dev/null | head -1 | tr -d '\r" ')"
xcodebuild -project Lumen.xcodeproj -scheme Lumen -configuration Release -destination 'generic/platform=iOS' \
  -derivedDataPath "$OUT/build" -quiet build \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
  MARKETING_VERSION="$VERSION" CURRENT_PROJECT_VERSION="$BUILD" LUMEN_TMDB_KEY="$TMDB_KEY"
mkdir -p "$OUT/Payload"
cp -R "$OUT/build/Build/Products/Release-iphoneos/Lumen.app" "$OUT/Payload/"
(cd "$OUT" && zip -qry Lumen.ipa Payload)
SIZE="$(stat -f%z "$OUT/Lumen.ipa")"
echo "  Lumen.ipa, $((SIZE / 1048576)) MB"

step "Release $TAG"
gh release create "$TAG" "$OUT/Lumen.ipa" --repo "$REPO" --prerelease --latest=false \
  --title "Lumen for iPhone and iPad $VERSION" --notes "${NOTES:-Lumen $VERSION for iPhone and iPad, through SideStore.}"

step "Source"
python3 -I - "sidestore/source.json" "$VERSION" "$BUILD" "$SIZE" "https://github.com/$REPO/releases/download/$TAG/Lumen.ipa" "$NOTES" <<'EOF'
import json, sys, datetime
path, version, build, size, url, notes = sys.argv[1:7]
src = json.load(open(path))
app = src["apps"][0]
v = {"version": version, "buildVersion": build, "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
     "localizedDescription": notes or f"Lumen {version}", "downloadURL": url, "size": int(size), "minOSVersion": "26.0"}
app["versions"] = [v] + [x for x in app.get("versions", []) if x["version"] != version]
# (the older fields, for older SideStore and AltStore builds)
app.update({"version": version, "versionDate": v["date"], "versionDescription": v["localizedDescription"], "downloadURL": url, "size": int(size)})
json.dump(src, open(path, "w"), indent=2)
open(path, "a").write("\n")
EOF
gh release view ios-source --repo "$REPO" >/dev/null 2>&1 || gh release create ios-source --repo "$REPO" --prerelease --latest=false \
  --title "Lumen for iPhone and iPad: SideStore source" --notes "Add this source in SideStore: https://github.com/$REPO/releases/download/ios-source/source.json"
gh release upload ios-source sidestore/source.json Lumen/Assets.xcassets/AppIcon.appiconset/icon-1024.png --repo "$REPO" --clobber
rm -rf "$OUT"
echo "  https://github.com/$REPO/releases/download/ios-source/source.json"
echo "  (commit ios/sidestore/source.json: it keeps the versions published)"

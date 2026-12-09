#!/bin/bash
# Builds Pairlink.app (an unsigned, "ad-hoc signed" Mac app) and zips it.
# Run from the mac/ folder:  ./scripts/bundle.sh
set -euo pipefail
cd "$(dirname "$0")/.."

swift build -c release --arch arm64 --arch x86_64
BIN="$(swift build -c release --arch arm64 --arch x86_64 --show-bin-path)/Pairlink"

APP="build/Pairlink.app"
rm -rf build
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN" "$APP/Contents/MacOS/Pairlink"

cat > "$APP/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Pairlink</string>
  <key>CFBundleDisplayName</key><string>Pairlink</string>
  <key>CFBundleIdentifier</key><string>app.pairlink.mac</string>
  <key>CFBundleExecutable</key><string>Pairlink</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>0.1</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSMinimumSystemVersion</key><string>13.0</string>
  <key>LSUIElement</key><true/>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSLocalNetworkUsageDescription</key><string>Pairlink talks to your phone over your home Wi-Fi.</string>
  <key>NSBonjourServices</key>
  <array><string>_pairlink._tcp</string></array>
</dict>
</plist>
PLIST

# "Ad-hoc" signing: no Apple developer account needed. It just gives the app a valid seal.
codesign --force --deep --sign - "$APP"

cd build
ditto -c -k --keepParent Pairlink.app Pairlink-mac.zip
echo "Built: $(pwd)/Pairlink-mac.zip"

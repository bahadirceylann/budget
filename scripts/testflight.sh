#!/bin/zsh
# iOS uygulamasını arşivler ve App Store Connect'e (TestFlight) yükler.
# Xcode'da Apple hesabının açık olması ve App Store Connect'te tr.kisiselerp.app kimlikli uygulamanın bulunması gerekir.
set -euo pipefail
cd "$(dirname "$0")/../iosApp"
OUT="$HOME/Library/Caches/Budget"
xcodegen -q
xcodebuild -project Budget.xcodeproj -scheme Budget -configuration Release -destination "generic/platform=iOS" \
  -archivePath "$OUT/Budget.xcarchive" -allowProvisioningUpdates archive
xcodebuild -exportArchive -archivePath "$OUT/Budget.xcarchive" -exportOptionsPlist ExportOptions.plist \
  -exportPath "$OUT/export" -allowProvisioningUpdates
echo "Yüklendi. App Store Connect › TestFlight'ta işlenmesi birkaç dakika sürer."

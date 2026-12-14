#!/bin/bash
# Uygulamayı paketler, ~/Applications'a kurar ve masaüstüne kısayol koyar.
# Kullanım: ./scripts/install-mac.sh
set -euo pipefail
cd "$(dirname "$0")/.."

./gradlew :app:createDistributable -q

SRC="app/build/compose/binaries/main/app/Budget.app"
DEST="$HOME/Applications/Budget.app"
LINK="$HOME/Desktop/Budget.app"

# Açıksa kapat (veriler her değişiklikte zaten kaydediliyor)
pkill -f "Budget.app/Contents/MacOS" 2>/dev/null || true
pkill -f "Kişisel ERP.app/Contents/MacOS" 2>/dev/null || true
pkill -f "Kisisel ERP.app/Contents/MacOS" 2>/dev/null || true

# Eski adla (Kişisel ERP) kurulmuş kopyayı ve kısayolunu kaldır; veriler ayrı klasörde durduğu için etkilenmez
rm -rf "$HOME/Applications/Kişisel ERP.app"
[ -L "$HOME/Desktop/Kişisel ERP.app" ] && rm "$HOME/Desktop/Kişisel ERP.app"

mkdir -p "$HOME/Applications"
rm -rf "$DEST"
ditto "$SRC" "$DEST"
# Finder/Dock simgesinin hemen yenilenmesi için
touch "$DEST"

if [ -L "$LINK" ] || [ ! -e "$LINK" ]; then
  ln -sfn "$DEST" "$LINK"
fi

echo "Kuruldu: $DEST"
echo "Masaüstü kısayolu: $LINK"

#!/system/bin/sh
# Tucam Magisk boot service: accorde automatiquement MANAGE_EXTERNAL_STORAGE et crée /sdcard/CAMERA/LOG

MODDIR=${0%/*}
PKG="com.android.camera"

# Attendre la fin du démarrage système
COUNT=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$COUNT" -lt 60 ]; do
  sleep 1
  COUNT=$((COUNT + 1))
done

# Attendre que PackageManager et le stockage /sdcard soient montés
sleep 4

LOG_DIR="/sdcard/CAMERA/LOG"
if [ -d "/sdcard" ]; then
  mkdir -p "$LOG_DIR" 2>/dev/null || true
  chmod 0777 "/sdcard/CAMERA" "$LOG_DIR" 2>/dev/null || true
fi

if pm path "$PKG" >/dev/null 2>&1; then
  cmd appops set --user 0 "$PKG" ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null || true
  cmd appops set --user 0 "$PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
  appops set "$PKG" ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null || true
  appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true
  pm grant "$PKG" android.permission.CAMERA 2>/dev/null || true
  pm grant "$PKG" android.permission.RECORD_AUDIO 2>/dev/null || true
fi

#!/system/bin/sh

ui_print "- Installation de Tucam Camera (Xiaomi Mi Note 10 / tucana)"

if [ "$ARCH" != "arm64" ]; then
  abort "! Tucam nécessite une architecture arm64-v8a (tucana)."
fi

mask_conflicting_camera() {
  PKG_NAME="$1"
  # Vérifier les emplacements AOSP/MIUI courants (/system, /system_ext, /product)
  for REL in \
    "priv-app/$PKG_NAME" \
    "app/$PKG_NAME" \
    "system_ext/priv-app/$PKG_NAME" \
    "system_ext/app/$PKG_NAME" \
    "product/priv-app/$PKG_NAME" \
    "product/app/$PKG_NAME"
  do
    if [ -d "/system/$REL" ] || [ -d "/$REL" ]; then
      TARGET="$MODPATH/system/$REL"
      mkdir -p "$TARGET"
      touch "$TARGET/.replace"
      ui_print "  * Masquage de la caméra système : /$REL"
    fi
  done
}

ui_print "- Recherche des applications caméra conflictuelles..."
mask_conflicting_camera "Aperture"
mask_conflicting_camera "Camera2"
mask_conflicting_camera "MiuiCamera"

ui_print "- Application des permissions système priv-app & 10 moteurs C++ (libtucana_*.so)..."
set_perm_recursive "$MODPATH" 0 0 0755 0644
if [ -d "$MODPATH/system/priv-app/Tucam/lib/arm64" ]; then
  set_perm_recursive "$MODPATH/system/priv-app/Tucam/lib/arm64" 0 0 0755 0755
fi

ui_print "- Installation terminée ! Redémarrez pour activer Tucam (com.android.camera)."

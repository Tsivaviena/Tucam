# Tucam — Caméra Système sur mesure pour Xiaomi Mi Note 10 (`tucana`)

Application appareil photo minimaliste en **Kotlin + Jetpack Compose** (inspirée d'iOS, OxygenOS et HyperOS) conçue spécifiquement pour le **Xiaomi Mi Note 10 (`tucana`)** sous **Android 16 (ROM custom AOSP)**.

---

## Fonctionnalités matérielles (`tucana`)

- **Modes Auto (`NUIT`, `PORTRAIT`, `PHOTO`, `VIDÉO`)** : utilise la caméra logique `ID 10` avec les tags Xiaomi `xiaomi.smoothTransition.enabled` et `xiaomi.satIsZooming` pour des transitions invisibles entre `0.6x`, `1x`, `2x` et `5x`, et une molette semi-circulaire iOS graduée au glissement.
- **Mode PRO & verrouillage physique direct** :
  - `ID 3` : Ultra Grand-Angle (`0.6x`) — JPEG / RAW DNG
  - `ID 0` : Capteur Principal (`1x`) — JPEG / RAW DNG
  - `ID 2` : Téléobjectif `2x` — **JPEG uniquement** (RAW matériel bloqué par sécurité)
  - `ID 5` : Téléobjectif `5x` — **JPEG uniquement** (RAW matériel bloqué par sécurité)
  - `ID 4` : Macro — JPEG / RAW DNG
  - `ID 1` : Caméra Selfie — JPEG / RAW DNG
- **Qualité maximale** :
  - `xiaomi.mfnr.enabled` (réduction de bruit multi-images)
  - `xiaomi.hdr.enabled` & `xiaomi.hdr.hdrChecker.enabled`
  - `xiaomi.supernight.enabled` en mode `NUIT`
  - `xiaomi.bokeh.enabled` en mode `PORTRAIT`
  - Vrai mode **108 MP (`12032×9024`)** via `xiaomi.quadcfa.enabled` + `xiaomi.remosaic.enabled`
- **Paramètres** : choix du format de sortie en mode PRO (`JPEG`, `RAW DNG`, `RAW + JPEG`), qualité vidéo (`4K 60fps`, `4K 30fps`, `1080p 60fps`), grille des tiers et état du Mode Turbo.
- **Passerelle Mode Turbo (C++ JNI optionnel)** : fonctionne à 100 % sans aucune bibliothèque externe, et active automatiquement l'histogramme de luminance et le *focus peaking* si `libtucana_turbo.so` est présent.

---

## 1. Compiler avec GitHub Actions

1. Poussez ce dépôt sur GitHub (`main` ou `master`).
2. Le workflow `.github/workflows/android.yml` compile automatiquement l'APK et prépare le dossier prêt pour `priv-app`.
3. Dans l'onglet **Actions** de votre dépôt GitHub, ouvrez le dernier workflow réussi et téléchargez l'artifact **`Tucam-tucana-android16`**.

---

## 2. Installer proprement dans `/system` (`priv-app`) sans erreur ni bootloop

Sous Android 16 avec partitions dynamiques (`EROFS` / `ext4` en lecture seule), la méthode la plus propre et sans risque de bootloop consiste soit à utiliser un **module Magisk/KernelSU** (recommandé, réversible à 100 %), soit à l'intégrer lors de la **compilation de votre ROM AOSP**.

### Méthode A — Module Magisk / KernelSU (Recommandée, sans risque sur partition système read-only)

Créez un dossier de module avec l'arborescence suivante :

```text
tucam-system-module/
├── module.prop
├── system.prop
└── system/
    └── system_ext/
        ├── priv-app/
        │   └── Tucam/
        │       ├── Tucam.apk
        │       └── lib/
        │           └── arm64/
        │               └── (optionnel) libtucana_turbo.so
        └── etc/
            └── permissions/
                └── privapp-permissions-tucam.xml
```

1. **Permissions de fichiers impératives** (si copiées manuellement ou via script `customize.sh`) :
   - Dossiers (`Tucam/`, `lib/`, `arm64/`) : `chmod 0755` (`chown root:root`)
   - Fichiers (`Tucam.apk`, `privapp-permissions-tucam.xml`, `*.so`) : `chmod 0644` (`chown root:root`)
2. **Contenu de `system.prop`** (copiez `system-privapp/tucam-aux.prop`) :
   ```ini
   vendor.camera.aux.packagelist=com.aistudio.tucam.xqmzkt
   persist.vendor.camera.privapp.list=com.aistudio.tucam.xqmzkt
   ```
   > **Pourquoi ?** Sur les ROMs AOSP, la HAL caméra Qualcomm/Xiaomi masque les capteurs auxiliaires (`2`, `3`, `4`, `5`, `10`) aux applications non listées dans `vendor.camera.aux.packagelist`.
3. **Liste blanche `priv-app`** : placez `system-privapp/privapp-permissions-tucam.xml` dans `/system/system_ext/etc/permissions/` (ou `/system/etc/permissions/` si vous mettez `Tucam/` dans `/system/priv-app/`). Sans ce fichier, Android 16 bloque le démarrage si une app privilégiée demande des permissions protégées.
4. **Test préalable en utilisateur normal** : avant même de la passer en `priv-app`, vous pouvez installer `Tucam.apk` comme une application classique (`adb install Tucam.apk`) pour vérifier l'interface et les réglages.

### Méthode B — Intégration directe dans les sources AOSP 16

1. Copiez `Tucam.apk`, `system-privapp/privapp-permissions-tucam.xml` et `system-privapp/Android.bp` dans `packages/apps/Tucam/` (ou `vendor/xiaomi/tucana/prebuilt/Tucam/`).
2. Ajoutez `Tucam` et `privapp-permissions-tucam.xml` à `PRODUCT_PACKAGES` dans `device/xiaomi/tucana/device.mk`.
3. Ajoutez `com.aistudio.tucam.xqmzkt` à `vendor.camera.aux.packagelist` et `persist.vendor.camera.privapp.list` dans `vendor.prop`.

---

## 3. Ajouter plus tard le Mode Turbo C++ (`libtucana_turbo.so`)

Tucam cherche automatiquement `libtucana_turbo.so` dans le dossier `lib/arm64/` de l'APK (par exemple `/system/system_ext/priv-app/Tucam/lib/arm64/libtucana_turbo.so`) sans planter s'il est absent.

Signature JNI attendue dans votre code C++ :

```cpp
#include <jni.h>
#include <cstdint>

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TurboNativeBridge_nativeAnalyzeLuma(
    JNIEnv* env, jclass /* clazz */,
    jobject yPlaneBuffer, jint width, jint height, jint rowStride,
    jintArray outHistogram64, jfloatArray outPeakingPointsXY) {
    // 1. Lire env->GetDirectBufferAddress(yPlaneBuffer)
    // 2. Remplir 64 bins dans outHistogram64
    // 3. Écrire jusqu'à 300 paires normalisées (x, y dans [0..1]) dans outPeakingPointsXY
    // 4. Retourner le nombre de points écrits
    return 0;
}
```

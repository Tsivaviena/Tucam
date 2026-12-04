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
2. Le workflow `.github/workflows/android.yml` compile automatiquement deux APK :
   - `Tucam/Tucam.apk` : avec le package **`org.lineageos.aperture`** (remplacement direct d'Aperture / LineageOS Cam — déjà autorisé sur la plupart des ROMs AOSP pour tous les capteurs auxiliaires).
   - `test/Tucam-test.apk` : avec le package **`com.aistudio.tucam.xqmzkt`** pour tester l'application côte-à-côte comme une application normale.
3. Dans l'onglet **Actions** de votre dépôt GitHub, téléchargez l'artifact **`Tucam-tucana-android16`**.

---

## 2. Utilisation en application normale (sans XML ni root) ou en `/system/priv-app`

- **Installation standard (APK normal)** : vous pouvez installer `Tucam.apk` (`org.lineageos.aperture`) ou `Tucam-test.apk` comme une application classique sans toucher au système ni ajouter de XML. Si la ROM restreint les capteurs auxiliaires en mode utilisateur, Tucam bascule automatiquement sur le capteur principal (`ID 0`) sans jamais planter.
- **Installation système `/system/priv-app` (AOSP / Magisk / KernelSU)** : si vous souhaitez un statut privilégié complet, utilisez l'arborescence ci-dessous :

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
   vendor.camera.aux.packagelist=org.lineageos.aperture,com.aistudio.tucam.xqmzkt
   persist.vendor.camera.privapp.list=org.lineageos.aperture,com.aistudio.tucam.xqmzkt
   ```
   > **Note** : avec le package `org.lineageos.aperture`, la majorité des ROMs LineageOS / AOSP autorisent déjà nativement les capteurs `0, 1, 2, 3, 4, 5, 10` sans modification supplémentaire.
3. **Liste blanche `priv-app`** : placez `system-privapp/privapp-permissions-tucam.xml` dans `/system/system_ext/etc/permissions/` (ou `/system/etc/permissions/`).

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

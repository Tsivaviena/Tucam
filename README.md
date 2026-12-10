# Tucam — Module Magisk pour Xiaomi Mi Note 10 (`tucana`)

Application appareil photo **100 % inspirée de MIUI Camera** en **Kotlin + Jetpack Compose + C++ (`arm64-v8a`)**, compilée sous un **APK unique (`com.android.camera`)** et empaquetée dans un **module Magisk prêt à flasher**.

---

## Fonctionnalités clés (`tucana`)

- **Interface & fluidité 100 % MIUI** : carrousel centré (`PRO`, `VIDÉO`, `PHOTO`, `PORTRAIT`, `NUIT`, `108MP`, `MACRO`), sélecteur capsule (`0.6`, `1x`, `2`, `5`) avec **zoom continu SAT `0.6x → 50x`** et arc gradué au glissement.
- **Vrai 108 MP (`12032×9024`) avec cascade 4 niveaux** :
  1. `JPEG 12032×9024` avec session `OPMODE_QCFA` (`0x8009`).
  2. `YUV_420_888 12032×9024` converti nativement en JPEG pleine résolution via `libtucana_turbo.so`.
  3. Repli automatique `27 MP HD (6016×4512)` ou `12 MP (4032×3024)` si la ROM bloque le flux remosaic.
- **Portrait zéro pixelisation** : shader AGSL gaussien séparable 2 passes en prévisualisation + bokeh natif C++ (`libtucana_turbo.so`) en virgule flottante avec *bloom* et dithering spatial sur les captures.
- **Paramètres épurés** : thème (`Clair` / `Sombre` / `Système`), format de sortie (`JPEG` / `RAW` / `RAW + JPEG`) et qualité vidéo (`1080p 30`, `1080p 60`, `4K 30`).

---

## 1. Compiler sur GitHub Actions

1. Poussez ce dépôt sur GitHub (ou lancez le workflow manuellement depuis l'onglet **Actions**).
2. Le workflow `.github/workflows/android.yml` :
   - exécute les tests unitaires,
   - compile l'APK unique `Tucam.apk` (`com.android.camera`) avec sa bibliothèque native `libtucana_turbo.so` (`arm64-v8a`),
   - assemble automatiquement le module Magisk **`Tucam-Magisk-tucana.zip`**.
3. Téléchargez l'artifact **`Tucam-Magisk-tucana`** depuis la page du workflow.

---

## 2. Flasher le module dans Magisk

1. Ouvrez **Magisk** (ou KernelSU / APatch) sur votre Mi Note 10 (`tucana`).
2. Allez dans **Modules → Installer depuis le stockage** et sélectionnez **`Tucam-Magisk-tucana.zip`**.
3. Lors du flash, `customize.sh` :
   - installe `Tucam.apk` (`com.android.camera`) et `libtucana_turbo.so` dans `/system/priv-app/Tucam`,
   - injecte les permissions `priv-app` et `system.prop` (`vendor.camera.aux.packagelist=com.android.camera`),
   - masque automatiquement les anciennes caméras AOSP/MIUI conflictuelles (`Aperture`, `Camera2`, `MiuiCamera`) si présentes sur votre ROM.
4. **Redémarrez** le téléphone.

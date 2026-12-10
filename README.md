# Tucam v3.0 — Module Magisk pour Xiaomi Mi Note 10 (`tucana`)

Application appareil photo **100 % inspirée de MIUI Camera** en **Kotlin + Jetpack Compose + 10 moteurs C++ modulaires (`arm64-v8a`)**, compilée sous un **APK unique (`com.android.camera`)** et empaquetée dans un **module Magisk prêt à flasher**.

---

## Fonctionnalités clés (`tucana`)

- **10 moteurs natifs C++ dédiés (`arm64-v8a`)** :
  - `libtucana_core.so`, `libtucana_yuv.so`, `libtucana_align.so`, `libtucana_remosaic.so`, `libtucana_bokeh.so`, `libtucana_tele.so`, `libtucana_night.so`, `libtucana_hdr.so`, `libtucana_luma.so`, `libtucana_sat.so`.
- **Zoom continu `0.6x → 50x` sans blocage capteur 10** : routage physique direct (`0.6x = ID 3`, `1x = ID 0`, `2x = ID 2`, `5x..50x = ID 5` avec OIS activé), bornes bidirectionnelles complètes et transition fluide sans écran figé.
- **Vrai 108 MP (`12032×9024`) avec pipeline hybride 4 niveaux** :
  1. `JPEG 12032×9024` avec session publique `SessionConfiguration(OPMODE_QCFA)`.
  2. `YUV_420_888 12032×9024` converti nativement en JPEG pleine résolution.
  3. **Super-Résolution Hybride 108 MP** : rafale de 3 trames `27 MP HD (6016×4512)` alignées (`libtucana_align.so`) et fusionnées par bandes Catmull-Rom en `12032×9024` (`libtucana_remosaic.so`).
  4. Repli automatique `27 MP HD` ou `12 MP` en dernier recours.
- **Portrait zéro pixelisation** : shader AGSL gaussien séparable 2 passes en prévisualisation + bokeh natif C++ (`libtucana_bokeh.so`) haute résolution.
- **Paramètres style MIUI / HyperOS** : cartes groupées opaques (sans effet vitré), badges colorés, thème (`Clair` / `Sombre` / `Système`), format de sortie (`JPEG` / `RAW` / `RAW + JPEG`), qualité vidéo et statut des 10 moteurs natifs.

---

## 1. Compiler sur GitHub Actions

1. Poussez ce dépôt sur GitHub (ou lancez le workflow manuellement depuis l'onglet **Actions**).
2. Le workflow `.github/workflows/android.yml` :
   - exécute les tests unitaires,
   - compile l'APK unique `Tucam.apk` (`com.android.camera`) avec ses 10 bibliothèques natives `libtucana_*.so` (`arm64-v8a`),
   - assemble automatiquement le module Magisk **`Tucam-Magisk-tucana.zip`**.
3. Téléchargez l'artifact **`Tucam-Magisk-tucana`** depuis la page du workflow.

---

## 2. Flasher le module dans Magisk

1. Ouvrez **Magisk** (ou KernelSU / APatch) sur votre Mi Note 10 (`tucana`).
2. Allez dans **Modules → Installer depuis le stockage** et sélectionnez **`Tucam-Magisk-tucana.zip`**.
3. Lors du flash, `customize.sh` :
   - installe `Tucam.apk` (`com.android.camera`) et les 10 bibliothèques `libtucana_*.so` dans `/system/priv-app/Tucam/lib/arm64`,
   - injecte les permissions `priv-app` et `system.prop` (`vendor.camera.aux.packagelist=com.android.camera`),
   - masque automatiquement les anciennes caméras AOSP/MIUI conflictuelles (`Aperture`, `Camera2`, `MiuiCamera`) si présentes sur votre ROM.
4. **Redémarrez** le téléphone.

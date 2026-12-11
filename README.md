# Tucam v3.2 — Module Magisk Pure Kotlin & Inspecteur HAL (`tucana`)

Application appareil photo **MIUI / HyperOS** en **100 % Kotlin + Jetpack Compose** (sans bibliothèques `.so` personnalisées) compilée sous un **APK unique (`com.android.camera`)** et empaquetée dans un **module Magisk prêt à flasher**.

---

## Fonctionnalités clés (`tucana`)

- **Base 100 % Kotlin propre** : aucune compilation C++/NDK externe pour éliminer toute boîte noire ou erreur de chargement natif.
- **Sélection directe des objectifs (`0.6 · 1x · 2 · 5`) + molette continue (`0.6x → 50x`)** :
  - Appui direct sur `0.6`, `1x`, `2` ou `5` pour forcer l'ouverture du capteur physique correspondant (`3`, `0`, `2`, `5`).
  - Appui sur la focale active ou glissement latéral pour ouvrir la molette courbe continue.
- **Inspecteur Live HAL, Lens & Crash (`/sdcard/CAMERA/LOG`)** :
  - Audit complet au lancement des propriétés système (`vendor.camera.*`, `persist.vendor.camera.*`), de `cameraIdList`, des IDs `0..15` et sous-capteurs logiques (`physicalCameraIds`), des tailles `JPEG`/`YUV`/`RAW`/`Video` et des vendor tags Xiaomi/QTI.
  - Journal temps réel de chaque ouverture de capteur, session Camera2, bascule de lentille, capture et refus/timeout, plus capture automatique de tout crash fatal dans `tucam_crash_*.log`.
- **Pipeline 108 MP (`12032×9024`) par streaming Kotlin** : QCFA matériel ou encodage JFIF par bandes à faible empreinte mémoire.
- **Paramètres style HyperOS / iOS** : cartes opaques sobres, thème (`Clair` / `Sombre` / `Système`), sortie PRO (`JPEG` / `RAW` / `RAW + JPEG`), qualité vidéo et état du journal `/sdcard/CAMERA/LOG`.

---

## 1. Compiler sur GitHub Actions

1. Poussez ce dépôt sur GitHub (ou lancez le workflow depuis l'onglet **Actions**).
2. Le workflow `.github/workflows/android.yml` exécute les tests unitaires, compile `Tucam.apk` (`com.android.camera`) et assemble **`Tucam-Magisk-tucana.zip`**.
3. Téléchargez l'artifact **`Tucam-Magisk-tucana`**.

---

## 2. Flasher le module dans Magisk

1. Ouvrez **Magisk** (ou KernelSU / APatch) sur votre Mi Note 10 (`tucana`).
2. Allez dans **Modules → Installer depuis le stockage** et sélectionnez **`Tucam-Magisk-tucana.zip`**.
3. Lors du flash et du démarrage (`customize.sh` + `service.sh`) :
   - installe `Tucam.apk` (`com.android.camera`) dans `/system/priv-app/Tucam`,
   - attribue automatiquement `MANAGE_EXTERNAL_STORAGE` via `appops` pour écrire dans `/sdcard/CAMERA/LOG`,
   - injecte les permissions `priv-app` et `system.prop`, et masque les caméras conflictuelles (`Aperture`, `Camera2`, `MiuiCamera`).
4. **Redémarrez** le téléphone et consultez `/sdcard/CAMERA/LOG`.

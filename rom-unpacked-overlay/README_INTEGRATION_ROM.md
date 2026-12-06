# Intégration de Tucam dans une ROM Android unpackée (Xiaomi Mi Note 10 / tucana - Android 16)

Ce dossier `rom-unpacked-overlay/` contient les deux arborescences prêtes à copier-coller selon votre partition cible (`system/` **OU** `system_ext/`), avec les fichiers de permissions XML, l'allowlist HAL Qualcomm/Xiaomi (`tucam-aux.prop`) et toutes les bibliothèques natives `arm64-v8a`.

> **IMPORTANT — Choisissez UNE SEULE partition cible :**
> Ne copiez **JAMAIS** `system/priv-app/Tucam/` et `system/system_ext/priv-app/Tucam/` en même temps dans votre ROM, sous peine de conflit au démarrage !
> - **Option A (`/system`)** — Recommandée si votre ROM dispose déjà d'un HAL MIUI (`com.android.camera`) : copiez `system/priv-app/Tucam/`, `system/etc/permissions/privapp-permissions-tucam.xml` et `system/etc/default-permissions/default-permissions-tucam.xml` (contient la variante **`com.android.camera`**).
> - **Option B (`/system_ext`)** — Recommandée sur LineageOS / AOSP utilisant Aperture : copiez `system/system_ext/priv-app/Tucam/`, `system/system_ext/etc/permissions/privapp-permissions-tucam.xml` et `system/system_ext/etc/default-permissions/default-permissions-tucam.xml` (contient la variante **`org.lineageos.aperture`**).

> **Astuce :** L'artefact GitHub Actions **`Tucam-tucana-android16`** fournit ce dossier `rom-unpacked-overlay/` **déjà compilé et peuplé** avec les `Tucam.apk` et **toutes les bibliothèques natives `arm64-v8a` extraites dans `lib/arm64/`** (`libtucana_turbo.so`, `libxeno_native.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`, etc.).

---

## 1. Arborescence complète prête à copier-coller

```text
rom-unpacked-overlay/
├── README_INTEGRATION_ROM.md
├── tucam-aux.prop
└── system/
    ├── etc/                                         # Option A (/system)
    │   ├── default-permissions/
    │   │   └── default-permissions-tucam.xml
    │   └── permissions/
    │       └── privapp-permissions-tucam.xml
    ├── priv-app/
    │   └── Tucam/
    │       ├── Android.bp
    │       ├── Tucam.apk                            # package = com.android.camera
    │       └── lib/
    │           └── arm64/
    │               ├── libtucana_turbo.so
    │               ├── libxeno_native.so
    │               ├── libandroidx.graphics.path.so
    │               └── libdatastore_shared_counter.so
    └── system_ext/                                  # Option B (/system_ext)
        ├── etc/
        │   ├── default-permissions/
        │   │   └── default-permissions-tucam.xml
        │   └── permissions/
        │       └── privapp-permissions-tucam.xml
        └── priv-app/
            └── Tucam/
                ├── Android.bp
                ├── Tucam.apk                        # package = org.lineageos.aperture
                └── lib/
                    └── arm64/
                        ├── libtucana_turbo.so
                        ├── libxeno_native.so
                        ├── libandroidx.graphics.path.so
                        └── libdatastore_shared_counter.so
```

*(Selon votre outil d'unpack, `system_ext` peut se trouver soit dans `system/system_ext/...`, soit directement à la racine `system_ext/...` si la partition est montée séparément.)*

---

## 2. Étapes d'intégration SANS risque de bootloop ni crash

### Étape 1 — Supprimer l'ancienne caméra en conflit
Android refuse de démarrer ou provoque un crash système si deux APK système déclarent le même `package`. Avant de copier `Tucam/` :
- **Si vous choisissez Option A (`system/`, package `com.android.camera`)** : supprimez `system/priv-app/MiuiCamera/`, `system/product/priv-app/MiuiCamera/` ou `system/system_ext/priv-app/MiuiCamera/` s'ils existent *(gardez `/system/lib64/libcamera_*_jni.xiaomi.so` intacts si présents)*.
- **Si vous choisissez Option B (`system_ext/`, package `org.lineageos.aperture`)** : supprimez `system/system_ext/priv-app/Aperture/` et `system/product/priv-app/Aperture/` s'ils existent.
- *(Optionnel)* Supprimez `Camera2/` pour éviter deux icônes Caméra dans le lanceur.

### Étape 2 — Copier-coller les fichiers de votre option choisie
Copiez **uniquement** :
- Pour **Option A** : `system/priv-app/Tucam/` + `system/etc/permissions/privapp-permissions-tucam.xml` + `system/etc/default-permissions/default-permissions-tucam.xml`
- Pour **Option B** : `system/system_ext/priv-app/Tucam/` + `system/system_ext/etc/permissions/privapp-permissions-tucam.xml` + `system/system_ext/etc/default-permissions/default-permissions-tucam.xml`

Vérifiez que **`lib/arm64/*.so`** est bien présent à côté de `Tucam.apk` (indispensable en `priv-app` si les `.so` ne sont pas chargés directement depuis le ZIP).

### Étape 3 — Permissions UNIX obligatoires (sinon bootloop ou crash)
Avant de repacker l'image (`system.img`, `system_ext.img` ou `super.img`), remplacez `<TARGET>` par `system` (Option A) ou `system/system_ext` (Option B) :

```bash
# Dossiers en 0755 (rwxr-xr-x)
chmod 0755 <TARGET>/priv-app/Tucam
chmod 0755 <TARGET>/priv-app/Tucam/lib
chmod 0755 <TARGET>/priv-app/Tucam/lib/arm64

# Fichiers (APK, .so, XML) en 0644 (rw-r--r--)
chmod 0644 <TARGET>/priv-app/Tucam/Tucam.apk
chmod 0644 <TARGET>/priv-app/Tucam/lib/arm64/*.so
chmod 0644 <TARGET>/etc/permissions/privapp-permissions-tucam.xml
chmod 0644 <TARGET>/etc/default-permissions/default-permissions-tucam.xml
```

### Étape 4 — Contextes SELinux (`file_contexts`)
- Lors du repack (`mkfs.erofs`, `mke2fs`, CRB, SuperR), assurez-vous que vos `file_contexts` attribuent bien `u:object_r:system_file:s0` à `/system/priv-app(/.*)?`, `/system/etc(/.*)?`, `/system_ext/priv-app(/.*)?` et `/system_ext/etc(/.*)?`.
- Si vous copiez les fichiers à chaud via TWRP/OrangeFox ou `adb root`, exécutez impérativement :
  ```bash
  restorecon -RF /system/priv-app/Tucam /system/etc/permissions/privapp-permissions-tucam.xml /system/etc/default-permissions/default-permissions-tucam.xml
  # ou pour Option B :
  restorecon -RF /system_ext/priv-app/Tucam /system_ext/etc/permissions/privapp-permissions-tucam.xml /system_ext/etc/default-permissions/default-permissions-tucam.xml
  ```

### Étape 5 — Whitelist HAL Qualcomm / Xiaomi (`tucam-aux.prop`)
Pour garantir l'accès direct aux 6 capteurs (`0, 1, 2, 3, 4, 5, 6, 10`) sur `tucana`, ajoutez ou complétez dans **`vendor/build.prop`** (ou `system/etc/build.prop` / `system_ext/etc/build.prop`) :

```ini
vendor.camera.aux.packagelist=com.android.camera,org.lineageos.aperture,org.codeaurora.snapcam,com.aistudio.tucam.xqmzkt
persist.vendor.camera.privapp.list=com.android.camera,org.lineageos.aperture,org.codeaurora.snapcam,com.aistudio.tucam.xqmzkt
```

*(Si une ligne `vendor.camera.aux.packagelist=...` existe déjà, ajoutez les paquets à la fin séparés par une virgule sans effacer ceux d'origine.)*

---

## 3. Règles anti-bootloop et diagnostic rapide

| Risque / Symptôme | Cause exacte | Prévention |
|---|---|---|
| **Bootloop au logo Android** | Paquet dupliqué (`MiuiCamera` + `Tucam`, ou `Aperture` + `Tucam`, ou Option A + Option B copiées ensemble) | Ne copier qu'**une seule** option (`system` OU `system_ext`) et supprimer l'ancien dossier caméra |
| **Bootloop `PrivappPermissionsEnforcer`** | Droit `0600` ou XML manquant | Toujours appliquer `0644` sur les XML et `Tucam.apk` |
| **Crash `UnsatisfiedLinkError`** | `.so` absents de `lib/arm64/` ou droits != `0644` | Extraire tous les `.so` depuis `lib/arm64-v8a/` vers `lib/arm64/` |
| **Capteurs `0.6x`/`2x`/`5x`/`Macro` invisibles** | SELinux ou `vendor.camera.aux.packagelist` incomplet | Appliquer `tucam-aux.prop` + `restorecon -RF` |
| **Conflit signature au démarrage** | Ancienne version utilisateur installée en `/data/app` avec autre signature | Exécuter `adb uninstall com.android.camera` / `adb uninstall org.lineageos.aperture` avant reboot |

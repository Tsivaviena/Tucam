# Intégration de Tucam dans une ROM Android unpackée (Xiaomi Mi Note 10 / tucana - Android 16)

Ce dossier `rom-unpacked-overlay/` reproduit exactement l'arborescence à copier-coller dans votre ROM déjà unpackée (`system/system_ext/...`) afin d'éviter **tout bootloop** et **tout crash** (`UnsatisfiedLinkError`, `PrivappPermissionsEnforcer`, `CameraAccessException`).

> **Astuce :** L'artefact GitHub Actions **`Tucam-tucana-android16`** fournit ce dossier **`rom-unpacked-overlay/` déjà complet** avec `Tucam.apk` et **toutes les bibliothèques natives `arm64-v8a` compilées et extraites** (`libtucana_turbo.so`, `libxeno_native.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`, etc.).

---

## 1. Arborescence prête à copier-coller

```text
rom-unpacked-overlay/
├── tucam-aux.prop
└── system/
    └── system_ext/
        ├── etc/
        │   ├── default-permissions/
        │   │   └── default-permissions-tucam.xml
        │   └── permissions/
        │       └── privapp-permissions-tucam.xml
        └── priv-app/
            └── Tucam/
                ├── Tucam.apk
                └── lib/
                    └── arm64/
                        ├── libtucana_turbo.so
                        ├── libxeno_native.so
                        ├── libandroidx.graphics.path.so
                        └── libdatastore_shared_counter.so
```

*(Selon votre outil d'unpack, la partition `system_ext` peut être située soit dans `system/system_ext/...`, soit directement à la racine `system_ext/...` si elle est montée séparément.)*

---

## 2. Étapes d'intégration SANS risque de bootloop

### Étape 1 — Sauvegarde & suppression de l'ancienne caméra en conflit
**CRITIQUE :** `Tucam.apk` (variante système) utilise l'identifiant **`org.lineageos.aperture`**. Android refuse de démarrer ou provoque un crash système si deux APK dans `/system`, `/system_ext` ou `/product` déclarent le même `package`.

Avant de copier `Tucam/`, supprimez les anciens dossiers s'ils existent dans votre ROM unpackée :
- `system/system_ext/priv-app/Aperture/` (ou `system_ext/priv-app/Aperture/`)
- `system/product/priv-app/Aperture/` *(si présent)*
- `system/system_ext/priv-app/Camera2/` *(optionnel mais recommandé pour éviter deux icônes Caméra)*
- `system/system_ext/etc/permissions/privapp-permissions-org.lineageos.aperture.xml` *(optionnel si déjà remplacé par `privapp-permissions-tucam.xml`)*

### Étape 2 — Copier-coller les fichiers
Copiez le contenu de `rom-unpacked-overlay/system/system_ext/` par-dessus le dossier `system/system_ext/` (ou `system_ext/`) de votre ROM unpackée.

Vérifiez bien la présence de :
1. `system_ext/priv-app/Tucam/Tucam.apk`
2. `system_ext/priv-app/Tucam/lib/arm64/*.so` *(obligatoire : ne laissez pas uniquement dans l'APK !)*
3. `system_ext/etc/permissions/privapp-permissions-tucam.xml`
4. `system_ext/etc/default-permissions/default-permissions-tucam.xml`

### Étape 3 — Permissions UNIX obligatoires (sinon bootloop ou crash immédiat)
Sur Linux / WSL / macOS, avant de repacker l'image `system_ext.img` ou `super.img` :

```bash
# Dossiers en 0755 (rwxr-xr-x)
chmod 0755 system/system_ext/priv-app/Tucam
chmod 0755 system/system_ext/priv-app/Tucam/lib
chmod 0755 system/system_ext/priv-app/Tucam/lib/arm64

# Fichiers (APK, .so, XML) en 0644 (rw-r--r--)
chmod 0644 system/system_ext/priv-app/Tucam/Tucam.apk
chmod 0644 system/system_ext/priv-app/Tucam/lib/arm64/*.so
chmod 0644 system/system_ext/etc/permissions/privapp-permissions-tucam.xml
chmod 0644 system/system_ext/etc/default-permissions/default-permissions-tucam.xml
```

### Étape 4 — Contextes SELinux (`file_contexts`)
Si vous repacker avec `mkfs.erofs`, `mke2fs` ou un outil kitchen (CRB / SuperR / Android Kitchen) :
- Vérifiez que votre fichier `system_ext_file_contexts` (ou `file_contexts`) couvre les chemins standards :
  - `/system_ext/priv-app(/.*)?          u:object_r:system_file:s0`
  - `/system_ext/etc(/.*)?               u:object_r:system_file:s0`
- Si vous copiez les fichiers directement via TWRP/OrangeFox ou `adb root` sur une partition montée en RW, exécutez impérativement :
  ```bash
  restorecon -RF /system_ext/priv-app/Tucam
  restorecon -RF /system_ext/etc/permissions/privapp-permissions-tucam.xml
  restorecon -RF /system_ext/etc/default-permissions/default-permissions-tucam.xml
  ```

### Étape 5 — Whitelist HAL Qualcomm / Xiaomi (`tucam-aux.prop`)
Pour garantir l'accès aux 6 capteurs physiques (`0, 1, 2, 3, 4, 5, 6, 10`) sur `tucana`, ajoutez ou fusionnez les lignes du fichier `tucam-aux.prop` dans **`vendor/build.prop`** (ou `system_ext/etc/build.prop`) :

```ini
vendor.camera.aux.packagelist=org.lineageos.aperture,org.codeaurora.snapcam,com.aistudio.tucam.xqmzkt
persist.vendor.camera.privapp.list=org.lineageos.aperture,org.codeaurora.snapcam,com.aistudio.tucam.xqmzkt
```

*(Si une ligne `vendor.camera.aux.packagelist=...` existe déjà dans `vendor/build.prop`, ajoutez simplement `,org.lineageos.aperture,org.codeaurora.snapcam` à la fin sans supprimer les paquets existants.)*

---

## 3. Règles anti-bootloop et diagnostic rapide

| Risque / Symptôme | Cause exacte | Prévention |
|---|---|---|
| **Bootloop au logo LineageOS** | Conflit de paquet `org.lineageos.aperture` en double (`Aperture` + `Tucam`) | Toujours supprimer `Aperture/` avant de repacker |
| **Bootloop `PrivappPermissionsEnforcer`** | Droit `0600` ou XML `privapp-permissions-tucam.xml` manquant/mal nommé | Appliquer `0644` sur les XML et vérifier le nom `org.lineageos.aperture` |
| **Crash `UnsatisfiedLinkError` au lancement / Portrait** | `.so` absents de `lib/arm64/` ou droits != `0644` | Extraire tous les `.so` depuis `lib/arm64-v8a/` de `Tucam.apk` vers `lib/arm64/` |
| **Écran noir ou capteurs 0.6x/2x/5x invisibles** | SELinux ou propriété `vendor.camera.aux.packagelist` absente | Vérifier `tucam-aux.prop` et `restorecon -RF` |
| **Erreur mise à jour utilisateur après flash ROM** | Signature debug différente d'une installation précédente | Désinstaller toute ancienne version utilisateur (`adb uninstall org.lineageos.aperture`) et nettoyer `/data/dalvik-cache/*` si besoin |

En cas de souci après flash, branchez en USB et lancez `adb logcat -b crash` : Android indiquera immédiatement la ligne exacte en cause.

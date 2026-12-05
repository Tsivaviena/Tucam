# Ce dossier est automatiquement rempli par GitHub Actions (workflow "Build Tucam APK")
# lors du build de l'archive "Tucam-tucana-android16" :
#   - Tucam.apk (applicationId = org.lineageos.aperture)
#   - lib/arm64/*.so (incluant libtucana_turbo.so, libxeno_native.so, libandroidx.graphics.path.so, etc.)
#
# Si vous compilez en local, exécutez :
#   gradle assembleDebug -PtucamAppId=org.lineageos.aperture
#   cp app/build/outputs/apk/debug/app-debug.apk rom-unpacked-overlay/system/system_ext/priv-app/Tucam/Tucam.apk
#   unzip -jo app/build/outputs/apk/debug/app-debug.apk "lib/arm64-v8a/*.so" -d rom-unpacked-overlay/system/system_ext/priv-app/Tucam/lib/arm64/

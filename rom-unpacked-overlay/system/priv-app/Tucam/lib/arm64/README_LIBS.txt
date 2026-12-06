# Ce dossier est automatiquement rempli par GitHub Actions (workflow "Build Tucam APK")
# dans l'artefact "Tucam-tucana-android16" avec :
#   - Tucam.apk (variante com.android.camera pour /system/priv-app/Tucam/)
#   - lib/arm64/*.so (libtucana_turbo.so, libxeno_native.so, libandroidx.graphics.path.so, libdatastore_shared_counter.so, etc.)
#
# Si vous compilez en local :
#   gradle assembleDebug -PtucamAppId=com.android.camera
#   cp app/build/outputs/apk/debug/app-debug.apk rom-unpacked-overlay/system/priv-app/Tucam/Tucam.apk
#   unzip -jo app/build/outputs/apk/debug/app-debug.apk "lib/arm64-v8a/*.so" -d rom-unpacked-overlay/system/priv-app/Tucam/lib/arm64/

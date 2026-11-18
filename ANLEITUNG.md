# PrüfMal für Android – APK bauen

1. **Android Studio** installieren (developer.android.com/studio), beim ersten Start alles Vorgeschlagene installieren.
2. Zip entpacken, in Android Studio **File → Open** → Ordner `PruefMalAndroid` wählen. Warten, bis „Gradle sync“ fertig ist (lädt einmalig Bibliotheken).
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
   Fertige Datei: `app/build/outputs/apk/debug/app-debug.apk` („locate“ im Hinweis unten rechts).
   Alternativ Release: `Build → Generate Signed App Bundle / APK` oder im Terminal `gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.
4. APK aufs Handy (USB, Mail, OneDrive …), antippen, „Aus dieser Quelle installieren“ erlauben.
   Oder Handy per USB anschließen (Entwickleroptionen → USB-Debugging) und in Android Studio auf ▶ drücken.

Updates: Bei jeder neuen Version `versionCode`/`versionName` in `app/build.gradle.kts` hochzählen und gleich wie oben bauen – die App wird über die alte installiert, Daten bleiben.
Wichtig: immer auf demselben PC bauen (gleicher Signaturschlüssel), sonst muss die App vorher deinstalliert werden.

## Abgleich iPhone/iPad ↔ Android
iCloud Drive gibt es unter Android nicht. Deshalb einen Ordner in **OneDrive** oder **Google Drive** nehmen:
- iPhone/iPad: PrüfMal → Abgleich → diesen Ordner (Dateien-App → OneDrive/Google Drive) wählen.
- Android: Menü ⋮ → „Abgleich mit iPhone/iPad“ → denselben Ordner wählen → „Aus Ordner übernehmen“.
Beide Apps lesen/schreiben `PruefMal-Daten.json` und `Fotos/` im gleichen Format.

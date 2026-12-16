# DupeSweep Android APK Project

This archive contains the complete, 100% offline Android source project for **DupeSweep**, pre-configured with native Android gallery multi-photo selection (`READ_MEDIA_IMAGES`), direct `Downloads/` ZIP saving via `AndroidDownloader`, and zero external internet/CDN dependencies.

## Option 1: Build APK on PC (Android Studio)
1. Extract this ZIP archive.
2. Open **Android Studio** -> **Open** -> select the extracted `DupeSweep-Android` folder.
3. Click **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. Your installable APK will be generated at:
   `app/build/outputs/apk/debug/app-debug.apk`

## Option 2: Build APK Without Installing Android Studio (GitHub Actions)
1. Upload the extracted folder contents to a new GitHub repository.
2. Go to the **Actions** tab and run **Build Android APK** (or push to `main`).
3. Download `DupeSweep-debug-apk` directly from the completed workflow run and install it on your Android phone.

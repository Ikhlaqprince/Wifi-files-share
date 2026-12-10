# WiFi File Manager

Android app (Kotlin + Jetpack Compose + NanoHTTPD) that runs an HTTP
file server on your phone. Connect another phone/laptop via browser to
browse, download, upload, rename, delete and ZIP files on this device.

## Features
- Full file manager UI on the browser
- Checkboxes for multi-select, ZIP, delete, rename, download
- Upload files from the browser device to this phone
- Access internal storage and SD card
- Permission settings controlled by the host device
- Shows server IP so other devices can open it
- About App Developer popup with profile photo and contact details

## Security
The HTTP server is intended for a trusted private WiFi network only.
It has no login/password or HTTPS encryption. Do not use it on public
WiFi; disable upload/delete/rename/ZIP permissions when not needed.

## Build APK
Push to GitHub. Actions installs JDK 17 and Gradle 8.7, builds the
APK, and uploads it as an artifact. No Gradle wrapper JAR is required.

## Usage
1. Install APK on Device A.
2. Open app → grant storage permission.
3. Tap "Start Server". Note the IP shown.
4. On Device B: open `http://<ip>:8080` in browser.

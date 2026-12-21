# G Keyboard

Android IME project for Grand Mobile.

## Project baseline
- Kotlin
- Android InputMethodService
- Minimum Android version: 8.0 (API 26)
- Java 17
- Build: GitHub Actions

## Build APK
Push to `main` or run **Android APK** manually from the Actions tab.
The debug APK is uploaded as the `GKeyboard-debug` workflow artifact.

## Install and enable
1. Download the workflow artifact and extract the APK.
2. Install the APK on the Android device.
3. Open G Keyboard and use **Настройки клавиатур**.
4. Enable G Keyboard, then select it with **Выбрать G Keyboard**.

## Planned structure
- `GKeyboardService`: Android input method service.
- `MainActivity`: setup entry point.
- Future packages: keyboard layout, category panels, command templates, and settings.

The current version is a technical starter shell, not the finished Grand Mobile keyboard.

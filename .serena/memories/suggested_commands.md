# Suggested commands

- From the Windows project root, build a debug APK with `.\gradlew.bat assembleDebug`.
- Run Android lint with `.\gradlew.bat lintDebug`.
- Run JVM tests with `.\gradlew.bat test`.
- Run connected Android tests with `.\gradlew.bat connectedDebugAndroidTest` when a device or emulator is available.
- The local Android SDK path belongs in ignored `local.properties` as `sdk.dir=C:/Android/SDK` on this machine.
- Check Serena memory references from the project root with `serena memories check`.

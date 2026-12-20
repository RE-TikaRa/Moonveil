# Task completion

- Run `.\gradlew.bat assembleDebug` to verify the application compiles and packages.
- Run `.\gradlew.bat lintDebug` for Android static analysis.
- Run `.\gradlew.bat test` when source behavior or test fixtures change.
- Serena diagnostics may be unavailable when its Kotlin/Android language-server manager has no server. In that case retain the Gradle build and lint results as the code validation path and keep Serena project configuration present.

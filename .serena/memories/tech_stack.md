# Tech stack

- Kotlin/JVM application built with Gradle Wrapper 9.9.4 and Android Gradle Plugin 9.5.3.
- AGP 9.0+ built-in Kotlin is enabled. Do not apply `org.jetbrains.kotlin.android`; the project keeps the Compose compiler plugin only.
- The top-level buildscript selects KGP 2.5.0, and `org.jetbrains.kotlin.plugin.compose` uses the same 2.5.0 version.
- Jetpack Compose Material 3 uses Compose BOM 2026.12.00.
- Android compile SDK is API 37.2, target SDK is API 37, minimum SDK is API 31.
- Java/Kotlin target is JVM 17.
- Dependency versions are centralized in `gradle/libs.versions.toml`.
- The project uses AndroidX, Kotlin coroutines, Compose, Navigation Compose, and a single application module at the current foundation stage.

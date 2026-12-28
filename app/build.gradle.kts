import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val coreVersionsFile = rootProject.file("gradle/core-versions.properties")
val coreVersions = Properties().apply { coreVersionsFile.inputStream().use { load(it) } }
val libbox = file("libs/libbox-${coreVersions.getProperty("singBox").removePrefix("v")}.aar")
val hostChecks = providers.gradleProperty("hostChecks").isPresent
val hostCores = File(System.getProperty("java.io.tmpdir"), "moonveil-core-build")

val prepareCores = tasks.register<Exec>("prepareCores") {
    inputs.files(coreVersionsFile, rootProject.fileTree("native"), rootProject.fileTree("scripts"))
    outputs.dir(file("native"))
    commandLine("pwsh", "-File", rootProject.file("scripts/build-core-binaries.ps1"))
    if (hostChecks) {
        args("-HostChecks", "-BuildRoot", hostCores)
        outputs.files(listOf("mihomo", "xray", "sing-box").map { hostCores.resolve("$it.exe") })
    }
}

val prepareLibbox = tasks.register<Exec>("prepareLibbox") {
    inputs.files(coreVersionsFile, rootProject.file("scripts/build-libbox.ps1"))
    outputs.file(libbox)
    commandLine("pwsh", "-File", rootProject.file("scripts/build-libbox.ps1"))
}

val geoAssets = layout.buildDirectory.dir("generated/geoAssets")
val prepareGeo = tasks.register<Exec>("prepareGeo") {
    inputs.files(rootProject.file("gradle/geo.properties"), rootProject.file("scripts/build-geo.ps1"))
    outputs.dir(geoAssets)
    commandLine("pwsh", "-File", rootProject.file("scripts/build-geo.ps1"), geoAssets.get().asFile)
}

tasks.named("preBuild").configure { dependsOn(prepareCores, prepareLibbox, prepareGeo) }

if (hostChecks) {
    android.sourceSets.named("test") { kotlin.directories.add("src/hostTest/kotlin") }
    tasks.withType<Test>().configureEach {
        systemProperty("moonveil.hostCores", hostCores.absolutePath)
        inputs.files(prepareCores)
    }
}

android {
    namespace = "com.tikara.moonveil"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "com.tikara.moonveil"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        for (key in listOf("mihomo", "xray", "singBox")) {
            buildConfigField("String", "${key.uppercase()}_VERSION", "\"${coreVersions.getProperty(key)}\"")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "x86_64")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    sourceSets["main"].assets.directories.add(geoAssets.get().asFile.path)
    sourceSets["main"].jniLibs.directories.apply {
        clear()
        add("native")
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.adaptive.layout)
    implementation(libs.androidx.adaptive.navigation)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.snakeyaml)
    implementation(libs.zxing)
    implementation(files(libbox).builtBy(prepareLibbox))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

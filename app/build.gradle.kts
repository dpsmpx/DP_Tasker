import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val appVersion = "0.11"
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toInt()

android {
    namespace = "com.dpsmpx.dptasker"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.dpsmpx.dptasker"
        manifestPlaceholders["taskerLabel"] = "@string/app_name"
        minSdk = 31
        targetSdk = 37
        versionCode = runNumber ?: 1
        versionName = "$appVersion.${runNumber ?: 0}"
    }

    signingConfigs {
        // Общий отладочный ключ: сборки ставятся поверх друг друга.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    // Ключ выпуска: в CI — из секретов репозитория.
    System.getenv("KEYSTORE_FILE")?.let { path ->
        signingConfigs.create("release") {
            storeFile = file(path)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        getByName("release") {
            // No fallback to a debug certificate for any build distributed to a phone.
            signingConfig = signingConfigs.findByName("release")
            if (providers.gradleProperty("preview").isPresent) {
                manifestPlaceholders["taskerLabel"] = "DP Tasker Preview"
                applicationIdSuffix = ".preview"
                versionNameSuffix = "-preview"
            }
        }
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["taskerLabel"] = "DP Tasker Debug"
        }
    }

    // Только NewApi: вызов, которого нет на Android 12, останавливает релиз.
    lint {
        checkReleaseBuilds = false
        checkOnly += "NewApi"
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:model"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
}

tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn("lintRelease") }

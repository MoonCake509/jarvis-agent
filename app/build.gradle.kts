import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Ключ подписи релиза лежит вне репозитория (ADR-072): путь и пароли — в keystore.properties,
// который в .gitignore. Без него релизный APK не собирается, кроме явного
// -Pjarvis.allowDebugReleaseSigning=true.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val releaseStoreFile = keystoreProperties.getProperty("storeFile")?.let { file(it) }
val hasReleaseKeystore = releaseStoreFile?.exists() == true
val allowDebugReleaseSigning = providers.gradleProperty("jarvis.allowDebugReleaseSigning").isPresent
val minifyRelease = providers.gradleProperty("jarvis.minify").map { it.toBoolean() }.getOrElse(true)

android {
    namespace = "net.jarvis.agent"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.jarvis.agent"
        minSdk = 30
        targetSdk = 35
        versionCode = 20
        versionName = "1.1.4"

        // Instrumented-тесты блока 19: сценарий «будильник не стирает базу».
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // TDLib и TinyASR есть только под 64-битные ABI: arm64-v8a (телефон) и x86_64 (эмулятор).
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = releaseStoreFile!!
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 включён по умолчанию (блок 18, пункт 5): правила в proguard-rules.pro.
            // Отключить минификацию можно флагом -Pjarvis.minify=false.
            isMinifyEnabled = minifyRelease
            isShrinkResources = minifyRelease
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // Отладочный вход фразой читает BuildConfig.DEBUG (ADR-079).
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

tasks.matching { it.name == "assembleRelease" || it.name == "packageRelease" }.configureEach {
    doFirst {
        if (!hasReleaseKeystore && !allowDebugReleaseSigning) {
            throw GradleException(
                "Релизный APK без ключа подписи не собирается: нет keystore.properties " +
                    "(storeFile, storePassword, keyAlias, keyPassword). Осознанно собрать " +
                    "с debug-подписью: -Pjarvis.allowDebugReleaseSigning=true"
            )
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":nlu"))
    implementation(project(":voice"))
    implementation(project(":tools-local"))
    implementation(project(":tools-system"))
    implementation(project(":tools-a11y"))
    implementation(project(":telegram"))
    implementation(project(":health"))
    implementation(project(":llm"))
    implementation(project(":server-api"))
    implementation(project(":tools-server"))
    implementation(project(":sync"))
    implementation(project(":tools-home"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    // Блок 21 (M7): инструментальный тест миграции базы 3 → 4 поднимает Room и SQLite.
    androidTestImplementation(libs.androidx.room.runtime)
    androidTestImplementation(libs.androidx.sqlite.framework)
}

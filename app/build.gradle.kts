plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.jarvis.agent"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.jarvis.agent"
        minSdk = 30
        targetSdk = 35
        versionCode = 6
        versionName = "0.6.0-block6"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Блок 0: собираем и проверяем debug. Свой ключ подписи появится
            // до первого релиза (spec §5, Безопасность).
            signingConfig = signingConfigs.getByName("debug")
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
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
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
}

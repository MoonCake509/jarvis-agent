plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "net.jarvis.agent.telegram"
    compileSdk = 35

    defaultConfig {
        minSdk = 30
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    // TDLib (блок 18, пункт 3): типы TdApi нужны и приложению для экрана входа.
    api(libs.tdlib.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

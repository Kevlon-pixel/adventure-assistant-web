import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    // Читает androidApp/google-services.json и передаёт приложению настройки проекта Firebase.
    alias(libs.plugins.googleServices)
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.core)

    // Push-уведомления. Firebase есть только на Android, поэтому живёт в этом модуле,
    // а не в общем коде.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
}

android {
    namespace = "com.tripplanner"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        // Идентификатор приложения совпадает с тем, что зарегистрирован в проекте Firebase:
        // иначе служба уведомлений не выдаст токен. Пакет кода при этом остаётся com.tripplanner.
        applicationId = "my.adventure.project"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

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

// Подпись релиза приходит из переменных окружения: ни ключа, ни паролей в репозитории нет.
val keystoreFile = providers.environmentVariable("ANDROID_KEYSTORE_FILE").filter { it.isNotBlank() }

android {
    namespace = "com.tripplanner"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        // Идентификатор приложения совпадает с тем, что зарегистрирован в проекте Firebase:
        // иначе служба уведомлений не выдаст токен. Пакет кода при этом остаётся com.tripplanner.
        applicationId = "my.adventure.project"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // Пайплайн передаёт номер запуска: Android не ставит сборку поверх более новой.
        versionCode = providers.gradleProperty("plannerVersionCode").orNull?.toInt() ?: 1
        versionName = "0.1"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    if (keystoreFile.isPresent) {
        signingConfigs.create("release") {
            storeFile = file(keystoreFile.get())
            storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    lint {
        // Почти весь код лежит в shared, поэтому он проверяется вместе с оболочкой приложения.
        checkDependencies = true
        // Замечания, которые были до появления пайплайна. Новая ошибка останавливает проверку.
        baseline = file("lint-baseline.xml")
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

// Релиз без подписи не установится, а без адреса сервера смотрел бы на компьютер разработчика
// (10.0.2.2). Обычный HTTP релизу запрещён, поэтому адрес нужен https.
val checkReleaseSettings by tasks.registering {
    val serverUrl = providers.gradleProperty("plannerServerUrl").orElse("")
    val missingSigning = listOf(
        "ANDROID_KEYSTORE_FILE", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD",
    ).associateWith { providers.environmentVariable(it).map(String::isBlank).orElse(true) }
    doLast {
        val problems = buildList {
            val missing = missingSigning.filterValues { it.get() }.keys
            if (missing.isNotEmpty()) add("не заданы переменные окружения для подписи: ${missing.joinToString()}")
            if (!Regex("https://[^/\\s]+\\S*").matches(serverUrl.get().trim())) {
                add("адрес сервера должен начинаться с https://, задайте его: -PplannerServerUrl=https://…")
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Релизную сборку собрать нельзя:\n" + problems.joinToString("\n") { "- $it" })
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseSettings) }

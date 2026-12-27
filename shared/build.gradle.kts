import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.sqldelight)
    // Без него проверка androidApp не видит кода этого модуля. Версия — та же, что у остального AGP.
    id("com.android.lint")
}

kotlin {
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    androidLibrary {
        namespace = "com.tripplanner.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        androidResources {
            enable = true
        }
        // Модульные тесты общей логики запускаются на JVM компьютера, без устройства.
        withHostTest {}
    }

    compilerOptions {
        // API, которые в этих версиях библиотек ещё помечены экспериментальными.
        optIn.addAll(
            "kotlin.time.ExperimentalTime",
            "kotlin.uuid.ExperimentalUuidApi",
            "kotlinx.serialization.ExperimentalSerializationApi",
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
        )
        // expect/actual для функций и свойств стабильны, предупреждение относится к классам.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.compose.material.icons.core)

            implementation(libs.navigation.compose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.lifecycle.viewmodelCompose)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)

            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)

            implementation(libs.sqldelight.coroutines)
            implementation(libs.multiplatform.settings)

            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor)
            implementation(libs.maplibre.compose)
            // Выбор фото из галереи, съёмка камерой, сжатие и файлы приложения — на обеих платформах.
            implementation(libs.filekit.dialogs.compose)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqldelight.android)
            // Движок отрисовки карты: OpenGL работает и на старых устройствах, и в эмуляторе.
            runtimeOnly(libs.maplibre.compose.runtime.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native)
        }
        getByName("androidHostTest").dependencies {
            // В тестах на JVM база создаётся в памяти обычным драйвером SQLite.
            implementation(libs.sqldelight.jvm)
            // Сервер и настройки устройства в тестах подменяются заглушками.
            implementation(libs.ktor.client.mock)
            implementation(libs.multiplatform.settings.test)
        }
    }
}

// Список серверов-окружений зашивается в сборку. Источник — переменная окружения
// PLANNER_ENVIRONMENTS, а без неё — файл environments.txt в корне проекта, которого нет в git.
// В пайплайне список пуст: APK там публичный. Формат: «Название=адрес» построчно.
val environmentsSource = providers.environmentVariable("PLANNER_ENVIRONMENTS")
    .orElse(providers.fileContents(rootProject.layout.projectDirectory.file("environments.txt")).asText)
    .orElse("")

// Адрес сервера по умолчанию: -PplannerServerUrl=…, а без него — адрес разработки своей платформы.
val serverUrlSource = providers.gradleProperty("plannerServerUrl").orElse("").map { it.trim().trimEnd('/') }

val generateEnvironments by tasks.registering {
    val raw = environmentsSource
    val serverUrl = serverUrlSource
    val output = layout.buildDirectory.dir("generated/environments/kotlin")
    inputs.property("environments", raw)
    inputs.property("serverUrl", serverUrl)
    outputs.dir(output)
    doLast {
        fun literal(text: String) = text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("\r", "")
            .replace("\n", "\\n")
        val file = output.get().file("com/tripplanner/data/BuildEnvironments.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package com.tripplanner.data\n\n" +
                "// Файл создаётся при сборке задачей generateEnvironments, править его незачем.\n" +
                "internal const val BUILD_ENVIRONMENTS: String = \"${literal(raw.get())}\"\n" +
                "internal const val BUILD_SERVER_URL: String = \"${literal(serverUrl.get())}\"\n",
        )
    }
}

kotlin.sourceSets.commonMain {
    kotlin.srcDir(generateEnvironments)
}

// Тексты интерфейса лежат в composeResources/values/strings.xml; из них создаётся класс Res.
compose.resources {
    packageOfResClass = "com.tripplanner.res"
}

sqldelight {
    databases {
        create("AppDatabase") {
            packageName.set("com.tripplanner.db")
            // Снимки прежних схем: на них проверяется, что миграции (*.sqm) приводят к Schema.sq.
            // Перед новой миграцией снимок делает задача generateCommonMainAppDatabaseSchema.
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/databases"))
            verifyMigrations.set(true)
        }
    }
}

// Сломанная миграция стоила бы пользователю данных, поэтому проверяется вместе с тестами.
tasks.matching { it.name == "testAndroidHostTest" }.configureEach { dependsOn("verifySqlDelightMigration") }

dependencies {
    androidRuntimeClasspath(libs.compose.uiTooling)
}

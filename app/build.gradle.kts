import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

val gitCommitHashProvider: Provider<String> = providers.exec {
    commandLine("git", "rev-parse", "--short=7", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifBlank { "unknown" } }.orElse("unknown")

android {
    namespace = "com.platinum.ott"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.platinum.ott"
        minSdk = 26
        targetSdk = 35
        // Единая схема для всех workflow: минуты от 01.01.2026 (UTC), считает сам workflow и передаёт в VERSION_CODE.
        // Растёт со временем независимо от того, какой workflow собирал, поэтому обновление «вниз» невозможно.
        versionCode = providers.environmentVariable("VERSION_CODE").orNull?.toIntOrNull()
            ?: providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull() ?: 1
        versionName = providers.environmentVariable("VERSION_NAME").orNull ?: "3.0.0-dev"

        buildConfigField("String", "GIT_COMMIT", "\"${gitCommitHashProvider.get()}\"")
        buildConfigField("String", "TMDB_API_KEY", "\"${providers.environmentVariable("TMDB_API_KEY").getOrElse("")}\"")

        ksp { arg("room.schemaLocation", "$projectDir/schemas") }
    }

    // Два варианта сборки: «tv» — для ТВ-приставок (Xiaomi TV Stick 4K работает в 32-битном режиме),
    // «phone» — для смартфонов и планшетов (64-бит). Код и applicationId общие, различается только набор
    // нативных библиотек зависимостей (ONNX Runtime, QuickJS, FFmpeg-декодеры) — поэтому файлы легче.
    // x86/x86_64 не нужны: эмулятор не поддерживается.
    flavorDimensions += "device"
    productFlavors {
        create("tv") {
            dimension = "device"
            ndk { abiFilters += listOf("armeabi-v7a") }
        }
        create("phone") {
            dimension = "device"
            ndk { abiFilters += listOf("arm64-v8a") }
        }
    }

    signingConfigs {
        create("release") {
            // Приоритет переменным окружения из GitHub Actions
            val envKeystorePath = providers.environmentVariable("KEYSTORE_PATH").orNull
            if (envKeystorePath != null) {
                storeFile = file(envKeystorePath)
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
                storePassword = providers.environmentVariable("STORE_PASSWORD").orNull
            }
        }
        getByName("debug") {
            val committed = rootProject.file("debug.keystore")
            if (committed.exists()) {
                storeFile = committed
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rc = signingConfigs.findByName("release")
            if (rc?.storeFile != null) {
                signingConfig = rc
            }
        }
        debug {
            applicationIdSuffix = ".debug"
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
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/*.kotlin_module"
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = true
        disable += setOf("MissingTranslation", "ExtraTranslation")
    }
}

detekt {
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    // Замечания не должны валить шаг: отчёт всё равно строится и выкладывается артефактом (detekt-report).
    ignoreFailures = true
}

ktlint {
    version.set("1.3.1")
    android.set(true)
    ignoreFailures.set(false)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.util)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.transformer)
    // Аудио-декодеры FFmpeg (AC-3, E-AC-3, MP2) для Media3 1.4.0: AAR собирается вручную workflow'ом
    // build-ffmpeg-aar.yml и лежит в app/libs. Нет файла — приложение собирается как раньше.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation(libs.onnxruntime.android)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.metrics.performance)
    implementation(libs.quickjs.android)
    implementation(libs.retrofit.core)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp.core)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    implementation(libs.androidx.security.crypto)

    // DI — Hilt (миграция с ServiceLocator, см. NEXT_STEPS.md / REFACTOR_PROMPT.md)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    
    // Телефон-компаньон (ROADMAP.md п.6, PROMPT_PHONE_COMPANION.md):
    // NanoHTTPD вместо ktor-server-cio — промт прямо просил "не тащить
    // тяжёлый фреймворк ради пары эндпоинтов", NanoHTTPD — один небольшой
    // jar без движка/Netty-подобных транзитивных зависимостей. Телефон
    // шлёт запрос уже подключённым OkHttp — отдельный HTTP-клиент на
    // телефон не нужен.
    implementation(libs.nanohttpd)

    // WorkManager
    implementation(libs.work.runtime.ktx)
    
    // Testing & Debug
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}
// Задачи KSP (Room) для вариантов tv/phone/debug/release пишут один и тот же файл схемы в schemas/.
// Параллельный запуск давал сбой «JsonDecodingException … Expected colon ':', but had 'EOF'».
// Ничего не отключаем — только выстраиваем эти задачи в очередь (порядок по имени).
afterEvaluate {
    tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") }
        .sortedBy { it.name }
        .zipWithNext { first, second -> second.mustRunAfter(first) }
}

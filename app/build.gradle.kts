plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "info.dspin.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "info.dspin.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.5 alpha"
        // Та же строка для экрана «О приложении».
        buildConfigField("String", "VERSION_LABEL", "\"0.5 alpha\"")
        resourceConfigurations += listOf("ru", "en")
        // Только ARM: на телефоне ставится arm64, а APK в три раза меньше, чем со всеми ABI
        // (движок распознавания распаковывается на каждую архитектуру).
        ndk {
            // x86_64 — ТОЛЬКО для сборки под эмулятор (флаг -Pemulator).
            // Обычный APK для телефона по-прежнему собирается с двумя ARM.
            val forEmulator = project.hasProperty("emulator")
            abiFilters += if (forEmulator) {
                listOf("x86_64")
            } else {
                listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    signingConfigs {
        create("personal") {
            // Личный ключ в папке пользователя, а не отладочная подпись «Android Debug»:
            // на такие APK агрессивно реагируют антивирусы (Сбербанк, MIUI «вирус»).
            val ks = System.getProperty("user.home") + "/.android/dspin-release.keystore"
            if (file(ks).exists()) {
                storeFile = file(ks)
                // Пароли НЕ хранятся в исходнике: только переменные окружения.
                // Без них сборка release остановится с понятной ошибкой —
                // так ключ подписи не утечёт вместе с кодом.
                storePassword = System.getenv("DSPIN_STORE_PASS")
                keyAlias = "dspin"
                keyPassword = System.getenv("DSPIN_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            // Обфускация и удаление неиспользуемого кода: без них антивирусы видят
            // «сырой» APK без защиты и чаще помечают его как подозрительный.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Подпись подключаем только если есть и файл ключа, и пароли из окружения.
            // Иначе собирается неподписанный APK (удобно для CI и проверки кода),
            // а не падение сборки с непонятной ошибкой.
            val ksReady = file(System.getProperty("user.home") + "/.android/dspin-release.keystore").exists() &&
                !System.getenv("DSPIN_STORE_PASS").isNullOrBlank() &&
                !System.getenv("DSPIN_KEY_PASS").isNullOrBlank()
            if (ksReady) {
                signingConfig = signingConfigs.getByName("personal")
            } else {
                logger.lifecycle(
                    "Подпись не настроена: задайте DSPIN_STORE_PASS и DSPIN_KEY_PASS, " +
                        "иначе APK будет неподписанным.",
                )
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.fragment:fragment:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.navigation:navigation-compose:2.8.9")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Офлайн-распознавание речи: sherpa-onnx 2.0.1 (файл лежит в app/libs).
    // Версия из JitPack недоступна по сети, поэтому AAR положен локально.
    // 2.x нужна для GigaAM v4 и Multilingual v2: в 1.13.8 их ONNX-граф не читается,
    // и загрузка модели валила процесс нативным падением.
    implementation(files("libs/sherpa-onnx-2.0.1.aar"))
    // Архиватор для распаковки скачанной модели.
    implementation("net.lingala.zip4j:zip4j:2.11.5")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.rucksack"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "app.rucksack"
        minSdk = 29
        targetSdk = 36
        versionCode = 21
        versionName = "0.14.0"

        // Fertige Notfall-Orte pro Land (GitHub-Release «places», siehe tools/places/README.md).
        // Leer = nur die öffentlichen Overpass-Server. Setzen mit -PplacesUrl=… oder in gradle.properties.
        val placesUrl = (project.findProperty("placesUrl") as String?)?.trimEnd('/') ?: ""
        buildConfigField("String", "PLACES_URL", "\"$placesUrl\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DLLAMA_BUILD_COMMON=ON",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DLLAMA_OPENSSL=OFF",
                    "-DLLAMA_SUBPROCESS=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_BACKEND_DL=ON",
                    "-DGGML_CPU_ALL_VARIANTS=ON",
                    "-DGGML_LLAMAFILE=OFF",
                )
            }
        }
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("RUCKSACK_KEYSTORE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("RUCKSACK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RUCKSACK_KEY_ALIAS")
                keyPassword = System.getenv("RUCKSACK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 macht Compose spürbar schneller (entfernt Debug-Pfade, optimiert den Code)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (System.getenv("RUCKSACK_KEYSTORE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Robolectric-Tests brauchen Manifest und Assets (Artenliste)
        unitTests.isIncludeAndroidResources = true
    }

    androidResources {
        // Artenliste der Arterkennung unkomprimiert lassen (lässt sich ohnehin kaum packen)
        noCompress += listOf("emb")
    }

    packaging {
        jniLibs {
            // Die Backends von llama.cpp werden zur Laufzeit aus dem Bibliotheksordner geladen
            useLegacyPackaging = true
            pickFirsts += listOf("**/libc++_shared.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "4g"
    testLogging { showStandardStreams = false }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Wikipedia & Co. offline (ZIM-Dateien) – GPLv3
    implementation("org.kiwix:libkiwix:2.7.0")
    // Karten
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    // Arterkennung (BioCLIP 2 als ONNX-Modell) – MIT
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // In den JVM-Tests läuft die Desktop-Fassung von ONNX Runtime (gleiche Schnittstelle)
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    // Android-Code (Bilder dekodieren usw.) in JVM-Tests ausführen
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    // Bildschirmfotos der Oberfläche in Tests (Robolectric)
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

configurations.matching { it.name.contains("UnitTest") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

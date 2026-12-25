plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val enableJniBuild: Boolean = providers.gradleProperty("liltorch.enableJniBuild")
    .map { it.toBoolean() }
    .orElse(false)
    .get()

android {
    namespace = "dev.liltorch.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.liltorch.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0-alpha"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        buildConfigField("String", "LLAMA_CPP_TAG", "\"b13630\"")
        buildConfigField("String", "LLAMA_CPP_COMMIT", "\"feee865ca632e12074ea7bf8b40f4ea4b4de5499\"")
        buildConfigField(
            "String",
            "LLAMA_CPP_SNAPDRAGON_SHA256",
            "\"10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8\""
        )
        buildConfigField(
            "String",
            "INITIAL_MODEL_NAME",
            "\"Qwen2.5-3B-Instruct-Q4_0.gguf\""
        )
        buildConfigField(
            "String",
            "INITIAL_MODEL_SHA256",
            "\"670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a\""
        )
        buildConfigField("boolean", "JNI_BUILD_ENABLED", enableJniBuild.toString())

        if (enableJniBuild) {
            externalNativeBuild {
                cmake {
                    cppFlags += listOf("-std=c++17", "-O3", "-fexceptions", "-frtti")
                    arguments += listOf(
                        "-DANDROID_STL=c++_shared",
                        "-DLILTORCH_HAS_LLAMA_SRC=ON"
                    )
                }
            }
        }
    }

    if (enableJniBuild) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isDebuggable = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Release signing must be configured via local keystore.properties or CI secrets.
            // Do not commit production signing keys.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required on Android 10-16 (W^X SELinux) so packaged llama-server and Hexagon HTP
            // shared libraries are extracted to applicationInfo.nativeLibraryDir (executable).
            useLegacyPackaging = true
            // Keep prebuilt llama.cpp / Hexagon DSP libs intact without re-stripping.
            keepDebugSymbols += listOf("**/libggml-htp-*.so", "**/libllama_server.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = false
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.animation)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.exifinterface)
    implementation(libs.mlkit.text.recognition)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

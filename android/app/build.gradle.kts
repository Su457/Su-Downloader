plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.su.downloader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.su.downloader"
        minSdk = 24
        targetSdk = 36
        versionCode = 9
        versionName = "1.6.0"
        resValue("string", "app_name", "Su Downloader")
        ndk {
            // 真机只需这两种 ARM 架构;去掉 x86/x86_64 可显著减小体积(模拟器无法运行)
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/su-downloader.jks")
            storePassword = "REDACTED_SIGNING_PASSWORD"
            keyAlias = "sudownloader"
            keyPassword = "REDACTED_SIGNING_PASSWORD"
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // A separate install for UI review; its data and FileProvider authority are isolated.
    buildTypes.create("preview") {
        initWith(buildTypes.getByName("release"))
        applicationIdSuffix = ".preview"
        resValue("string", "app_name", "Su Downloader 预览版")
        matchingFallbacks += listOf("release")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { resValues = true }

    packaging {
        // youtubedl-android 要求 extractNativeLibs=true(解压 Python/FFmpeg so 到磁盘运行)
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":flutter"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.media3:media3-muxer:1.9.3")
    implementation("androidx.webkit:webkit:1.17.0")
    implementation("io.coil-kt:coil:2.7.0")

    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    testImplementation("junit:junit:4.13.2")
    // Android's mock JSONObject cannot parse real browser/detail fixtures in local JVM tests.
    testImplementation("org.json:json:20240303")
}

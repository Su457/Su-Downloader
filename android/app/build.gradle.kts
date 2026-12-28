import java.util.Properties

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
        versionCode = 14
        versionName = "2.0.0"
        resValue("string", "app_name", "Su Downloader")
        ndk {
            // 真机只需这两种 ARM 架构;去掉 x86/x86_64 可显著减小体积(模拟器无法运行)
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            // Keep the installed Flutter app's identity and its private data across updates.
            applicationIdSuffix = ".preview"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )

            val propertiesFile = rootProject.file("keystore.properties")
            val signing = if (propertiesFile.isFile) {
                Properties().apply { propertiesFile.reader().use { load(it) } }
            } else null
            fun signingValue(name: String, env: String) =
                if (signing != null) signing.getProperty(name) else System.getenv(env)

            val keystore = signingValue("storeFile", "SU_KEYSTORE_FILE")
                ?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
            val storePass = signingValue("storePassword", "SU_KEYSTORE_PASSWORD")
            val alias = signingValue("keyAlias", "SU_KEY_ALIAS")
            val keyPass = signingValue("keyPassword", "SU_KEY_PASSWORD")
            if (keystore?.isFile == true && !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() && !keyPass.isNullOrBlank()
            ) {
                signingConfig = signingConfigs.create("release") {
                    storeFile = keystore
                    storePassword = storePass
                    keyAlias = alias
                    keyPassword = keyPass
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        resValues = true
        buildConfig = true
    }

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
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.0")
    // Android's mock JSONObject cannot parse real browser/detail fixtures in local JVM tests.
    testImplementation("org.json:json:20240303")
}

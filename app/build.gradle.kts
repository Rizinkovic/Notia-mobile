plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing: use the repository secrets when present (see README), otherwise the bundled
// debug key. The bundled key is the one the previous Expo build used, so the new APK installs
// over it and keeps the user's data.
// GitHub passes missing secrets as EMPTY variables, so blank must count as "not set".
fun env(name: String, default: String): String = System.getenv(name)?.takeIf { it.isNotBlank() } ?: default

val keystoreFile = file(env("NOTIA_KEYSTORE_FILE", "notia-debug.keystore"))

android {
    namespace = "com.notia.mobile"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.notia.mobile"
        minSdk = 24
        targetSdk = 34
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "1.3.1"
        resourceConfigurations += listOf("en", "fr")
    }

    signingConfigs {
        create("release") {
            storeFile = keystoreFile
            storePassword = env("NOTIA_KEYSTORE_PASSWORD", "android")
            keyAlias = env("NOTIA_KEY_ALIAS", "androiddebugkey")
            keyPassword = env("NOTIA_KEY_PASSWORD", "android")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // The translator brings native libraries for every processor type, which is what turned a 7 MB app into 70 MB.
    // One APK per processor family (almost every phone since 2017 is arm64-v8a; older 32-bit phones use armeabi-v7a),
    // and the native libraries are compressed inside the APK.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs { useLegacyPackaging = true }
        resources.excludes += setOf(
            "/META-INF/*.version", "/META-INF/*.kotlin_module", "/META-INF/{AL2.0,LGPL2.1}",
            "DebugProbesKt.bin", "kotlin-tooling-metadata.json", "/kotlin/**", "**/*.kotlin_builtins",
        )
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    // QR scanning through Google Play services (no camera permission, no bundled model).
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // Document scanner (page detection, crop, filters) through Google Play services, like Notes on iPhone.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // PDF text layer (selection, copy, highlights). PdfRenderer only draws pixels and cannot expose the text.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Text recognition (OCR) through Google Play services: no account, no key; the model is downloaded by Play services.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    implementation("com.google.mlkit:translate:17.0.3")          // on-device translation, French <-> English and more
    // QR code drawing for phone-to-phone transfer (pure Java, a few hundred KB).
    implementation("com.google.zxing:core:3.5.3")
}

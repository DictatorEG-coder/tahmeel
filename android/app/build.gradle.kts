import java.util.Properties

plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
    id("com.chaquo.python")
}

val keyProps = Properties().apply {
    val f = rootProject.file("../.secrets/key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Set TAHMEEL_STORE=1 for the Google Play build: no outside code or updates, and no sites Play does not allow.
val storeBuild = System.getenv("TAHMEEL_STORE") == "1"

android {
    namespace = "app.tahmeel"
    compileSdk = flutter.compileSdkVersion

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "app.tahmeel"
        // MediaStore saves without storage permissions need API 29.
        minSdk = 29
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
        buildConfigField("boolean", "STORE", storeBuild.toString())
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("release") {
            if (keyProps.isNotEmpty()) {
                storeFile = rootProject.file("../.secrets/" + keyProps["storeFile"])
                storePassword = keyProps["storePassword"] as String
                keyAlias = keyProps["keyAlias"] as String
                keyPassword = keyProps["keyPassword"] as String
            }
        }
    }

    packaging {
        // The QuickJS binary ships as libqjs.so and must be extracted to disk to be executable.
        jniLibs { useLegacyPackaging = true }
    }

    buildTypes {
        // Keep CI/device-test builds side-by-side with the installed production app.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            // R8 renamed ProgressCallback.onProgress, so Python could no longer find it and every download died.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

dependencies {
    // MIT-licensed native BitTorrent engine; arm64 matches this app's current ABI target.
    // Periodic, network-constrained checks for independently updateable download engines.
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    // Trim, compress and convert on the phone's own codecs; no ffmpeg binary is shipped.
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    // Internal playback for completed local video/audio downloads.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // Persistent background playback and Android system media controls.
    implementation("androidx.media3:media3-session:1.5.1")
}

chaquopy {
    defaultConfig {
        // 3.13 is the first version with Android wheels of curl_cffi, which gives yt-dlp browser TLS impersonation.
        version = "3.13"
        buildPython(System.getenv("TAHMEEL_BUILD_PYTHON") ?: "python3.13")
        pip {
            // Pin Android ARM64 wheels explicitly. curl-cffi 0.17 requires CFFI >=2.1.1;
            // use Flet's CPython 3.13 Android wheel rather than the older Chaquopy CFFI 1.17.1 wheel.
            options("--no-deps")
            options("--find-links", "https://pypi.flet.dev/cffi/")
            install("yt-dlp==2026.11.23")
            install("yt-dlp-ejs==0.8.0")
            install("curl-cffi==0.17.0")
            install("cffi==2.1.1")
            install("pycparser")
            install("certifi")
            install("pycryptodomex==3.21.0")
            // Streamlink imports Crypto.* (pycryptodome); yt-dlp uses the separate Cryptodome.* namespace.
            install("pycryptodome==3.21.0")
            // Streamlink is an optional live-stream extractor; pin its Android-compatible runtime set.
            // lxml 5.3.0 has a CPython 3.13 Android arm64 wheel in the Chaquopy wheel index.
            install("streamlink==8.6.3")
            install("lxml==5.3.0")
            install("isodate==0.7.2")
            install("pycountry==24.6.1")
            install("PySocks==1.7.1")
            install("requests==2.32.5")
            install("trio==0.30.0")
            install("trio-websocket==0.12.2")
            install("websocket-client==1.9.0")
            install("urllib3==2.5.0")
            install("typing-extensions==4.15.0")
            // Transitive pure-Python dependencies are explicit because this block uses --no-deps.
            install("attrs==26.1.0")
            install("sortedcontainers==2.4.0")
            install("outcome==1.3.0.post0")
            install("sniffio==1.3.1")
            install("wsproto==1.3.2")
            install("h11==0.16.0")
            install("charset-normalizer==3.5.3")
            install("idna==3.21")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}

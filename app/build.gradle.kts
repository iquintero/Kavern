import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("kotlin-parcelize")
    alias(libs.plugins.aboutLibraries)
    id("io.gitlab.arturbosch.detekt")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.iquintero.kavern"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.iquintero.kavern"
        minSdk = 28
        targetSdk = 36
        versionCode = 19

        // Allow CI to override version/channel (falls back to local defaults).
        val versionNameOverride = project.findProperty("versionNameOverride") as? String
        val releaseChannel = project.findProperty("releaseChannel") as? String ?: "preview"
        versionName = versionNameOverride ?: "0.2.4"
        buildConfigField("String", "RELEASE_CHANNEL", "\"$releaseChannel\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val keystoreProps =
        Properties().apply {
            val f = file("$rootDir/local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }

    signingConfigs {
        create("release") {
            val ksPath = (keystoreProps["storeFile"] as? String) ?: System.getenv("STORE_FILE")
            val ksPass = (keystoreProps["storePassword"] as? String) ?: System.getenv("STORE_PASSWORD")
            val keyAlias = (keystoreProps["keyAlias"] as? String) ?: System.getenv("KEY_ALIAS")
            val keyPass = (keystoreProps["keyPassword"] as? String) ?: System.getenv("KEY_PASSWORD")
            if (!ksPath.isNullOrBlank() && !ksPass.isNullOrBlank() && !keyAlias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                val normalizedPath = ksPath.removePrefix("./")
                val resolved = rootProject.file(normalizedPath)
                storeFile = resolved
                storePassword = ksPass
                this.keyAlias = keyAlias
                keyPassword = keyPass
            }
        }
    }

    val releaseSigning = signingConfigs.getByName("release")

    sourceSets {
        // Migration tests open a database as an old version had it, from the schema kept for that version. Only debug builds carry them.
        getByName("debug").assets.srcDir("$projectDir/schemas")
        // Test helpers that both the unit tests and the tests on a device use, such as the books built by hand.
        getByName("test").kotlin.srcDir("src/sharedTest/java")
        getByName("androidTest").kotlin.srcDir("src/sharedTest/java")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    androidResources {
        // The app is in these languages; the libraries it uses come in dozens more, which would only be a few words each
        // of a screen otherwise in English.
        localeFilters += listOf("en", "ko", "zh")
    }

    packaging {
        // Compressed in the APK, and unpacked when the app is installed: about half the download for the same app. The
        // default for this minSdk is to keep the code uncompressed so it can be used straight from the APK.
        dex.useLegacyPackaging = true
        jniLibs.useLegacyPackaging = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
        create("preview") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            isDebuggable = false
            applicationIdSuffix = ".preview"
//            versionNameSuffix = "-preview"
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // ABI splits disabled for now; keep universal only.
//    splits {
//        abi {
//            isEnable = true
//            reset()
//            include("x86", "x86_64")
//            isUniversalApk = true
//        }
//    }
}

aboutLibraries {
    collect {
        // Load custom font license definitions from local config
        configPath = file("aboutlibraries")
    }
}

ksp {
    // The schema of every version, kept in git, so that a migration can be tested against the real thing.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val roomVersion = "2.8.4"
    implementation("androidx.room:room-runtime:$roomVersion")

    // If this project uses any Kotlin source, use Kotlin Symbol Processing (KSP)
    // See Add the KSP plugin to your project
    ksp("androidx.room:room-compiler:$roomVersion")

    // optional - Kotlin Extensions and Coroutines support for Room
    implementation("androidx.room:room-ktx:$roomVersion")

    // optional - Test helpers
    testImplementation("androidx.room:room-testing:$roomVersion")

    implementation(libs.androidx.core.ktx)
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material")
    implementation(libs.androidx.navigation.compose)
    implementation("androidx.datastore:datastore-preferences:1.2.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.retrofit2:converter-scalars:2.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.moshi:moshi:1.15.2")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.2")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation(libs.aboutLibraries.compose)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.documentfile)
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("org.jsoup:jsoup:1.22.2")
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation(libs.androidx.junit)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firma: se le variabili d'ambiente sono presenti (GitHub Actions + Secrets)
// l'APK release viene firmato con la tua chiave, altrimenti con la chiave di debug.
val keystorePath: String? = System.getenv("KEYSTORE_FILE")
val hasReleaseKey = keystorePath != null && file(keystorePath).exists()

android {
    namespace = "com.marco90.mlfilemanager"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.marco90.mlfilemanager"
        minSdk = 31
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        // Solo telefoni e tablet ARM: le librerie degli archivi per PC raddoppierebbero il peso
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Il server per MLFoto ora è l'app MlServer; la cartella src/files resta il "flavor" del file manager.
    flavorDimensions += "app"
    productFlavors {
        create("files") {
            dimension = "app"
            buildConfigField("String", "APK_NAME", "\"MLFileManager.apk\"")
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("com.github.marco90-cyber:MLTheme:1.0.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Accesso da browser
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // File manager: anteprime, lettore video e audio, client FTP
    "filesImplementation"("io.coil-kt:coil-compose:2.7.0")
    "filesImplementation"("io.coil-kt:coil-video:2.7.0")
    "filesImplementation"("androidx.media3:media3-exoplayer:1.4.1")
    "filesImplementation"("androidx.media3:media3-datasource:1.4.1")
    "filesImplementation"("androidx.media3:media3-ui:1.4.1")
    "filesImplementation"("commons-net:commons-net:3.11.1")
    // Archivi: ZIP (anche con password) e, in sola lettura, RAR, 7z, TAR
    "filesImplementation"("net.lingala.zip4j:zip4j:2.11.5")
    "filesImplementation"("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")

    // Serve solo per il tema XML Material3 della finestra
    implementation("com.google.android.material:material:1.12.0")
}

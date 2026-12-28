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
    }

    // Due app dallo stesso codice: il file manager (per tutti) e il server per MLFoto (un solo dispositivo).
    // Stesso applicationId: ognuna si installa sopra la vecchia MLFileManager senza perdere le impostazioni.
    flavorDimensions += "app"
    productFlavors {
        create("files") {
            dimension = "app"
            buildConfigField("String", "APK_NAME", "\"MLFileManager.apk\"")
        }
        create("server") {
            dimension = "app"
            buildConfigField("String", "APK_NAME", "\"MLFotoServer.apk\"")
            ndk { abiFilters += "arm64-v8a" }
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

    // Accesso da browser (tutte e due)
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // File manager: anteprime, lettore video e audio, client FTP
    "filesImplementation"("io.coil-kt:coil-compose:2.7.0")
    "filesImplementation"("io.coil-kt:coil-video:2.7.0")
    "filesImplementation"("androidx.media3:media3-exoplayer:1.4.1")
    "filesImplementation"("androidx.media3:media3-ui:1.4.1")
    "filesImplementation"("commons-net:commons-net:3.11.1")

    // Server MLFoto: riconoscimento di cose e testo nelle foto
    "serverImplementation"("com.google.mlkit:text-recognition:16.0.1")
    "serverImplementation"("com.google.mlkit:image-labeling:17.0.9")

    // Serve solo per il tema XML Material3 della finestra
    implementation("com.google.android.material:material:1.12.0")
}

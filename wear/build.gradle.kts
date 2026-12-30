plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Codice in comune con l'app del telefono: si copia da :app a ogni build, così c'è una versione sola.
val condiviso = layout.buildDirectory.dir("condiviso").get().asFile
val codiceCondiviso = tasks.register<Sync>("codiceCondiviso") {
    from(rootProject.file("app/src/main/java")) {
        val base = "com/marco90/mlfilemanager"
        include("$base/AppUpdate.kt")
        include(listOf("AppLog", "AppSettings", "Files", "ServiceCommon", "Volumes").map { "$base/data/$it.kt" })
        include(listOf("Discovery", "FtpServer", "HttpServer", "Net", "ShareFs", "Tailscale", "Transfers", "WebFiles", "WebGallery").map { "$base/net/$it.kt" })
    }
    into(condiviso)
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(codiceCondiviso) }

// Firma: se le variabili d'ambiente sono presenti (GitHub Actions + Secrets)
// l'APK release viene firmato con la tua chiave, altrimenti con la chiave di debug.
val keystorePath: String? = System.getenv("KEYSTORE_FILE")
val hasReleaseKey = keystorePath != null && file(keystorePath).exists()

android {
    namespace = "com.marco90.mlfilemanager"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.marco90.mlfilemanager.wear"
        minSdk = 31
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        // Nome dell'APK nelle Release: lo cerca il controllo degli aggiornamenti
        buildConfigField("String", "APK_NAME", "\"MLFileManager-Wear.apk\"")
    }

    sourceSets["main"].java.srcDir(condiviso)
    sourceSets["main"].assets.srcDir(rootProject.file("app/src/main/assets"))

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
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.wear.compose:compose-material:1.4.1")
    implementation("androidx.wear.compose:compose-foundation:1.4.1")
    implementation("androidx.wear.compose:compose-navigation:1.4.1")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Accesso dal browser e codice QR dell'indirizzo
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")
}

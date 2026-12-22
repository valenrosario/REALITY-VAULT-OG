plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Los datos de Supabase salen del mismo config.js del sitio (igual que la app de TV)
val siteConfig = rootProject.file("../config.js").readText()
fun cfg(key: String): String =
    Regex("$key\\s*:\\s*'([^']*)'").find(siteConfig)?.groupValues?.get(1) ?: ""

// Firma: igual que la app de TV. Si el CI escribió el keystore fijo de release se usa ese;
// si no, cae al de debug (en ese caso las actualizaciones hay que instalarlas desinstalando antes).
val relKeystorePath = System.getenv("RV_KEYSTORE_PATH")?.takeIf { file(it).exists() }

// Código compartido con la app de TV (modelos, conexión con Supabase, sesión, progreso).
// Se copia tal cual desde app-tv para que lo que cargues en el panel se lea igual en las dos apps.
// El paquete queda com.realityvault.tv, por eso el namespace es el mismo.
val tvSrc = rootProject.file("../app-tv/app/src/main/java/com/realityvault/tv")
val sharedOut = layout.buildDirectory.dir("generated/shared")
val copyShared = tasks.register<Copy>("copyShared") {
    from(tvSrc) { include("Data.kt", "I18n.kt", "Embed.kt", "UpdateCore.kt", "LikeHeart.kt", "FichaBlur.kt", "LiveCore.kt", "Profiles.kt") }
    into(sharedOut.map { it.dir("com/realityvault/tv") })
}

android {
    namespace = "com.realityvault.tv"
    compileSdk = 35

    defaultConfig {
        // RV_PRUEBA=1 arma una copia aparte ("RV Prueba"), para probar un diseño sin tocar la app instalada
        val prueba = System.getenv("RV_PRUEBA") == "1"
        applicationId = if (prueba) "com.realityvault.prueba" else "com.realityvault.app"
        manifestPlaceholders["nombre"] = if (prueba) "RV Prueba" else "Reality Vault"
        minSdk = 24
        targetSdk = 34
        versionCode = if (prueba) 99999 else (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        buildConfigField("boolean", "TV_LINKS", "false")
        // avisos de versión nueva dentro de la app (lo publica GitHub en el release "mobile")
        buildConfigField("String", "UPDATE_URL", "\"https://github.com/valenrosario/REALITY-VAULT-OG/releases/download/mobile/update.json\"")
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("supabaseUrl")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${cfg("supabaseAnonKey")}\"")
        buildConfigField("String", "TMDB_KEY", "\"${cfg("tmdbKey")}\"")      // para importar fichas desde el panel
        buildConfigField("String", "SITE_URL", "\"https://reality-vault.vercel.app/\"")
    }

    sourceSets.getByName("main").java.srcDir(sharedOut)

    signingConfigs {
        if (relKeystorePath != null) {
            create("release") {
                storeFile = file(relKeystorePath)
                storePassword = System.getenv("RV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RV_KEY_ALIAS") ?: "realityvault"
                keyPassword = System.getenv("RV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (relKeystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.graphicsMode", "NATIVE"); it.systemProperty("rv.fotos", System.getenv("RV_FOTOS") ?: ""); it.systemProperty("rv.salida", System.getenv("RV_SALIDA") ?: "build/pantallas"); it.maxHeapSize = "3g" } } }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

tasks.configureEach {
    if (name.startsWith("compile") && name.contains("Kotlin")) dependsOn(copyShared)
    if (name.contains("Lint") || name.startsWith("generate") && name.contains("Resources")) mustRunAfter(copyShared)
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.0")
    // decodifica en el aparato el audio que la tele no sabe (AC-3, E-AC-3, MP2, DTS… comunes en los .ts grabados de la TV)
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.0")
    implementation("androidx.media3:media3-ui:1.5.0")
    implementation("androidx.media3:media3-datasource:1.5.0")
    implementation("androidx.media3:media3-database:1.5.0")
    // Chromecast
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    // barra de abajo con vidrio esmerilado (desenfoque real de lo que pasa por detrás)
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // solo para dibujar las pantallas en la compu (src/test): no va en el APK
    testImplementation(bom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

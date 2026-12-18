import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Claves privadas (Supabase) en local.properties: nunca se suben al repositorio.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun prop(name: String, default: String = "") = localProps.getProperty(name) ?: System.getenv(name) ?: default

android {
    namespace = "com.mipassat.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mipassat.app"
        minSdk = 26
        targetSdk = 35
        // Al publicar una versión: sube los dos, añade la entrada en assets/changelog.json
        // y crea la release vX.Y.Z en GitHub con el APK (ver README).
        versionCode = 30
        versionName = "0.15.0"

        // Solo móviles de 64 bits (todos los actuales): el APK baja de ~57 MB a menos de la mitad,
        // porque las librerías nativas de Filament no se incluyen para 4 arquitecturas.
        ndk { abiFilters += "arm64-v8a" }

        buildConfigField("String", "SUPABASE_URL", "\"${prop("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${prop("SUPABASE_ANON_KEY")}\"")
        // Repositorio de GitHub donde se publican las releases (aviso de actualización).
        buildConfigField("String", "GITHUB_REPO", "\"${prop("GITHUB_REPO", "alebarzal/mi-passat")}\"")
    }

    buildTypes {
        release {
            // Las versiones que se publican son release: sin depuración, Compose va mucho más fluido.
            // Se firman con la misma clave que las de depuración (~/.android/debug.keystore), así se
            // instalan encima de las versiones anteriores sin desinstalar.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Los modelos .glb no se comprimen para que Filament los lea directamente.
    androidResources {
        noCompress += listOf("glb", "filamat", "ktx")
    }
    // Las librerías nativas (Filament) van comprimidas en el APK: ocupa bastante menos al descargar
    // la actualización; Android las descomprime al instalar.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.animation)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.androidx.compiler)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.sceneview)
    // Widget de la pantalla de inicio.
    implementation(libs.glance.appwidget)
    // Lectura del texto de facturas en PDF (sin conexión).
    implementation(libs.pdfbox.android)
    // Copia de seguridad automática en una carpeta elegida por el usuario.
    implementation(libs.documentfile)

    // Leer la foto del cuadro en el móvil (OCR sin conexión, el modelo va dentro del APK).
    implementation(libs.mlkit.text)

    testImplementation(libs.junit)
    // Solo para probar el lector con facturas reales en el ordenador (PdfBox de escritorio, misma base que el de Android).
    testImplementation(libs.pdfbox.jvm)
}

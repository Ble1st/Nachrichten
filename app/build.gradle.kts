import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release-Signing wird NICHT im Repo abgelegt, siehe Galerie/AppStore/Dateimanager für das
// gleiche Muster: Werte kommen aus Umgebungsvariablen oder einer lokalen keystore.properties.
val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun releaseSigningValue(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStorePath = releaseSigningValue("NACHRICHTEN_KEYSTORE_PATH")
val releaseStorePassword = releaseSigningValue("NACHRICHTEN_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("NACHRICHTEN_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("NACHRICHTEN_KEY_PASSWORD")
val hasReleaseSigningSecrets = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "de.ble1st.nachrichten"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "de.ble1st.nachrichten"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Recents-/Screenshot-Schutz (FLAG_SECURE, siehe MainActivity). Im Debug-Build bewusst aus,
        // damit Screenshots für UI-Checks möglich bleiben – im Release immer an, damit er nicht
        // wieder „vorübergehend auskommentiert“ und dann vergessen wird.
        buildConfigField("boolean", "SECURE_WINDOW", "true")
    }

    if (hasReleaseSigningSecrets) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Kein stiller Rückfall auf den Debug-Key mehr: ohne Secrets bricht checkReleaseSigning
            // (unten) den Release-Build ab, statt ein mit dem Debug-Schlüssel signiertes APK zu bauen.
            signingConfig = if (hasReleaseSigningSecrets) signingConfigs.getByName("release") else null
        }
        debug {
            buildConfigField("boolean", "SECURE_WINDOW", "false")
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Bricht jeden Release-Build ab, solange die Signing-Secrets fehlen. Früher wurde dann still mit
// dem Debug-Keystore signiert – so ein APK ist entweder nicht als Update installierbar oder macht den
// Debug-Schlüssel versehentlich zur dauerhaften App-Identität.
val checkReleaseSigning by tasks.registering {
    val secretsPresent = hasReleaseSigningSecrets
    doLast {
        if (!secretsPresent) {
            throw GradleException(
                "Release-Signing fehlt: NACHRICHTEN_KEYSTORE_PATH/_PASSWORD, NACHRICHTEN_KEY_ALIAS/_PASSWORD " +
                    "als Umgebungsvariablen oder in app/keystore.properties setzen."
            )
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseSigning) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.security.crypto)
    implementation(libs.coil.compose)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.room.runtime)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

// Lizenzen: LICENSE und THIRD-PARTY-NOTICES.md aus dem Repo-Wurzelverzeichnis als
// App-Assets bereitstellen (eine einzige Quelle im Repo); der Lizenzbildschirm
// unter Einstellungen zeigt sie an.
val lizenzVerzeichnis = layout.buildDirectory.dir("generated/lizenzen")
val kopiereLizenzen = tasks.register<Copy>("kopiereLizenzen") {
    from(rootProject.rootDir) {
        include("LICENSE", "THIRD-PARTY-NOTICES.md")
    }
    into(lizenzVerzeichnis)
}

android {
    sourceSets.getByName("main") {
        assets.srcDir(lizenzVerzeichnis.get())
    }
}

tasks.named("preBuild") {
    dependsOn(kopiereLizenzen)
}

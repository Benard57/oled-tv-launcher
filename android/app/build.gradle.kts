import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

val localPropsFile = rootProject.file("local.properties")
val localProps = Properties().apply {
    if (localPropsFile.exists()) {
        localPropsFile.inputStream().use { load(it) }
    }
}
val defaultSpotifyClientId: String = (
    localProps.getProperty("DEFAULT_SPOTIFY_CLIENT_ID")
        ?: localProps.getProperty("SPOTIFY_CLIENT_ID")
        ?: System.getenv("DEFAULT_SPOTIFY_CLIENT_ID")
        ?: System.getenv("SPOTIFY_CLIENT_ID")
        ?: ""
    ).trim().replace("\"", "")
val spotifyRelayCallbackUrl: String = (
    localProps.getProperty("SPOTIFY_RELAY_CALLBACK_URL")
        ?: System.getenv("SPOTIFY_RELAY_CALLBACK_URL")
        ?: ""
    ).trim().replace("\"", "")

android {
    namespace = "com.oledtv.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.oledtv.launcher"
        minSdk = 26
        targetSdk = 34
        versionCode = 25
        versionName = "2.5.3.1"
        buildConfigField("String", "DEFAULT_SPOTIFY_CLIENT_ID", "\"$defaultSpotifyClientId\"")
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$defaultSpotifyClientId\"")
        buildConfigField("String", "SPOTIFY_RELAY_CALLBACK_URL", "\"$spotifyRelayCallbackUrl\"")
    }

    flavorDimensions += "edition"
    productFlavors {
        create("tv") {
            dimension = "edition"
            applicationId = "com.oledtv.launcher.tv"
        }
        create("oled") {
            dimension = "edition"
            applicationId = "com.oledtv.launcher"
        }
    }

    signingConfigs {
        create("release") {
            if (keystoreProps.containsKey("storeFile")) {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("junit:junit:4.13.2")
}

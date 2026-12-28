plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Every GitHub build gets a higher version number, so Android accepts it as an update.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
// SIMPLE_DEMO=true builds "Simple TV" (src/simple) as its own app, alongside the launcher.
val simpleDemo = System.getenv("SIMPLE_DEMO") == "true"
val keystorePath: String? = System.getenv("KEYSTORE_PATH")

android {
    namespace = "uk.jon.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "uk.jon.launcher"
        minSdk = 30
        targetSdk = 34
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        if (simpleDemo) applicationIdSuffix = ".simple"
        // Where the weather and the wallpapers' sunrise/sunset are for: Simple TV = Slough, the launcher = Oxford.
        buildConfigField("double", "LATITUDE", if (simpleDemo) "51.511" else "51.752")
        buildConfigField("double", "LONGITUDE", if (simpleDemo) "-0.595" else "-1.258")
    }

    if (simpleDemo) sourceSets.getByName("main") {
        manifest.srcFile("src/simple/AndroidManifest.xml")
        java.srcDir("src/simple/java")
        res.srcDir("src/simple/res")
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 optimises the code (Compose is noticeably smoother with it) and drops unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // GitHub always signs with the real key (the workflow refuses to build without it).
            signingConfig = if (keystorePath != null) {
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    // Installs the startup profiles that ship with Compose, so screens run pre-compiled instead of interpreted.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.yhirsh.nyxcast"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yhirsh.nyxcast"
        minSdk = 30
        targetSdk = 35
        versionCode = 7
        versionName = "0.7.0"
    }

    // CI hands over the permanent key, so every build installs over the last one.
    val keyFile = System.getenv("NYXCAST_KEYSTORE")
    signingConfigs {
        if (keyFile != null) create("permanent") {
            storeFile = file(keyFile)
            storePassword = "nyxcast" // the file itself is the secret
            keyAlias = "nyxcast"
            keyPassword = "nyxcast"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keyFile != null) "permanent" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

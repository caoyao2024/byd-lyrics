plugins {
    id("com.android.application")
}

android {
    namespace = "com.carlyrics.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.carlyrics.app"
        minSdk = 26
        targetSdk = 29
        versionCode = 2
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // Pure Android Framework APIs for minimal APK size and maximum DiLink 3/4/5 compatibility
}

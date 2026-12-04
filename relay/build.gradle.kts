plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// The relay carries Curbox's encrypted topic files to a private GitHub repository and brings
// signed suggestions back. It has internet access and nothing else, so Curbox itself can stay
// offline. It must be signed with the same key as Curbox to reach Curbox's exchange provider.
android {
    namespace = "neth.iecal.curbox.relay"
    compileSdk = 35

    defaultConfig {
        applicationId = "neth.iecal.curbox.relay"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    testImplementation(libs.junit)
}

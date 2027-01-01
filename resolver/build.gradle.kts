import com.android.build.api.dsl.ApplicationExtension
plugins {
    id("mihon.android.application")
    kotlin("android")
}

base {
    archivesName.set("extyomi-resolver")
}

extensions.configure<ApplicationExtension> {
    namespace = "com.pepethecarton17.extyomi.resolver"

    defaultConfig {
        applicationId = "com.pepethecarton17.extyomi.resolver"
        versionCode = 1408001
        versionName = "14.8.1"
    }

    signingConfigs {
        create("release") {
            storeFile = System.getenv("KEYSTORE_FILE")?.let { file(it) } ?: file("release.p12")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("KEY_ALIAS") ?: "extyomi"
            keyPassword = System.getenv("KEY_PASSWORD") ?: System.getenv("KEYSTORE_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            val releaseKeystore = System.getenv("KEYSTORE_FILE")?.let { file(it) } ?: file("release.p12")
            if (releaseKeystore.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    compileOnly(project(":source-api"))
    implementation("androidx.core:core-ktx:1.15.0")
}

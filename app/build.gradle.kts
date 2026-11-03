import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "it.vdrive.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "it.vdrive.app"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    signingConfigs {
        System.getenv("VDRIVE_KEYSTORE")?.let { keystore ->
            create("stable") {
                storeFile = file(keystore)
                storePassword = System.getenv("VDRIVE_KEYSTORE_PASSWORD")
                keyAlias = "vdrive"
                keyPassword = System.getenv("VDRIVE_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfigs.findByName("stable")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

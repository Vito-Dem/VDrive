// AGP 9 compila Kotlin da solo: il plugin kotlin-android non si applica più.
// AGP porta con sé il Kotlin Gradle Plugin 2.2.10; qui lo si fissa alla versione usata dal progetto.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.1.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.12" apply false
}

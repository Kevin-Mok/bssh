plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val bsshHost = providers.gradleProperty("bssh.host").getOrElse("127.0.0.1")

android {
    namespace = "com.kevinmok.bssh"
    compileSdk = 36

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.kevinmok.bssh"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.2.0"
        buildConfigField("String", "BSSH_HOST", "\"$bsshHost\"")
        buildConfigField("int", "BSSH_PORT", "2718")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":terminal-view"))
    testImplementation("junit:junit:4.13.2")
}

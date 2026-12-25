plugins { id("com.android.library") }

android {
    namespace = "com.termux.terminal"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    // Card `termux-view-vendor` adds the first JVM test to this module.
    testImplementation("junit:junit:4.13.2")
}

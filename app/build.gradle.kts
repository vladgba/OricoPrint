plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}
android {
    namespace = "org.oricoprint"
    compileSdk = 35
    defaultConfig { applicationId = "org.oricoprint"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "0.1"; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
}
dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.core:core:1.13.1")   // needed by the barcode scanner (ContextCompat)
    implementation("com.github.adaptech-cz.Tesseract4Android:tesseract4android:4.7.0")       // open-source OCR for damaged codes
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }   // camera scanner                       // QR, Code128, Aztec, DataMatrix, PDF417, EAN...
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3") // templates as JSON
}

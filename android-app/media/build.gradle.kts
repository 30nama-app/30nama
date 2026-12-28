plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.nama30.media"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.media3.exoplayer)
    api(libs.media3.hls)
    api(libs.media3.datasource)
    api(libs.media3.ui)
    api(libs.vlc)
    api(libs.coroutines)
    implementation(libs.core.ktx)
}

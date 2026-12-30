import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val appVersion = "1.16.0" // the same as the iPhone app
// The owner's signing key stays outside git. Without it, build the debug version.
val signing = rootProject.file("../private/android-signing.properties").takeIf { it.exists() }?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.nama30.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.nama30.android"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersion.split(".").fold(0) { sum, part -> sum * 100 + part.toInt() }
        versionName = appVersion
        // Every phone and tablet; the other kinds are for emulators and would double the size.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = rootProject.file("../private/" + signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }
    buildTypes { release { signingConfig = signingConfigs.findByName("release") } }
    dependenciesInfo { includeInApk = false } // an unreadable block that only Google can open
    packaging {
        jniLibs.useLegacyPackaging = true // compressed, which halves the download
        resources.excludes += "META-INF/{AL2.0,LGPL2.1,*.version,*.kotlin_module}"
    }
    buildFeatures { compose = true }
    lint { disable += "InvalidFragmentVersionForActivityResult" } // there are no fragments in this app
    // The iPhone app's own list of themes and award winners, so there is no third copy to keep in step.
    sourceSets["main"].assets.directories += layout.buildDirectory.dir("catalogue").get().asFile.path
    sourceSets["main"].assets.directories += layout.buildDirectory.dir("rules").get().asFile.path
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":media"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.coroutines)
    implementation(libs.serialization)
    implementation(libs.zxing)
}

val catalogue by tasks.registering(Copy::class) {
    from(rootProject.file("../ios-app/Nama/Resources/Catalogue.json"))
    into(layout.buildDirectory.dir("catalogue"))
}
// What AI is told, taken from the iPhone app as well.
val rules by tasks.registering {
    val source = rootProject.file("../ios-app/Nama/Ask/Ask.swift")
    val target = layout.buildDirectory.file("rules/Rules.json")
    inputs.file(source)
    outputs.file(target)
    doLast {
        val found = Regex("static let (\\w+)Rules = \"\"\"\\n(.*?)\\n *\"\"\"", RegexOption.DOT_MATCHES_ALL).findAll(source.readText())
            .associate { it.groupValues[1] to it.groupValues[2].trimIndent() }
        check(found.keys == setOf("ask", "pick", "title", "know")) { "Ask.swift no longer has the four texts for AI: ${found.keys}" }
        target.get().asFile.writeText(groovy.json.JsonOutput.toJson(found))
    }
}
tasks.named("preBuild") { dependsOn(catalogue, rules) }

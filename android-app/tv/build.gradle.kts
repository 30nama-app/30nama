import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val samsung = rootProject.file("../tizen-app")
// The same number as the Samsung TV app, from the same place.
val appVersion = Regex("\"version\"\\s*:\\s*\"([\\d.]+)\"").find(rootProject.file("../package.json").readText())!!.groupValues[1]
// The owner's signing key stays outside git. Without it, build the debug version.
val signing = rootProject.file("../private/android-signing.properties").takeIf { it.exists() }?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "app.nama30.tv"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.nama30.tv"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersion.split(".").fold(0) { sum, part -> sum * 100 + part.toInt() }
        versionName = appVersion
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // every TV and TV box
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
    sourceSets["main"].assets.directories += layout.buildDirectory.dir("web").get().asFile.path
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":media"))
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.webkit)
    implementation(libs.okhttp)
    implementation(libs.coroutines)
}

/** The Samsung TV app's own screens, with the Samsung player swapped for the one in assets/host. */
val web by tasks.registering(Sync::class) {
    val out = layout.buildDirectory.dir("web")
    from(samsung) {
        include("index.html", "icon-512.png", "css/**", "fonts/**", "js/**")
        // The same private files that package.sh leaves out, and the web player that is not used here.
        exclude("js/tmdb-token.js", "js/dev-session.js", "js/*.example.js", "js/lib/hls.min.js", "**/.DS_Store")
    }
    from(samsung.resolve("service/phone.js")) { into("host") } // the helper's part for a phone, see assets/host/door.js
    from(rootProject.file("../LICENSE"))
    into(out.map { it.dir("www") })
    val swaps = mapOf(
        "index.html" to listOf(
            "<script src=\"\$WEBAPIS/webapis/webapis.js\"></script>" to "<script>window.__boot = __BOOT__;</script><script src=\"../host/before.js\"></script><script src=\"host/phone.js\"></script><script src=\"../host/door.js\"></script>",
            "<script src=\"js/lib/hls.min.js\"></script>" to "",
            "<script src=\"js/trailer.js\"></script>" to "<script src=\"js/trailer.js\"></script><script src=\"../host/after.js\"></script>",
            "content=\"width=1920, height=1080, initial-scale=1\"" to "content=\"width=1920\""),
        "js/trailer.js" to listOf("'http://localhost:8130'" to "'https://trailer.appassets.androidplatform.net'"),
    )
    inputs.property("swaps", swaps.toString())
    doLast {
        swaps.forEach { (name, list) ->
            val file = out.get().file("www/$name").asFile
            file.writeText(list.fold(file.readText()) { text, (old, new) ->
                check(old in text) { "tizen-app/$name changed: \"$old\" is gone. Update the list in tv/build.gradle.kts." }
                text.replace(old, new)
            })
        }
        val helper = out.get().file("www/host/phone.js").asFile
        helper.writeText("window.__phoneHelper = function (require, module, Buffer) {\n" + helper.readText() + "\n};\n")
    }
}
tasks.named("preBuild") { dependsOn(web) }

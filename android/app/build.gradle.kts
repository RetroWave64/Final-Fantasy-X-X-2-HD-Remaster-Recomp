import java.util.Properties

plugins {
    id("com.android.application")
}

// The native libraries come from tools/build_android.py, in build/jniLibs: libffx.so and
// libffx2.so hold the lifted games, so the APK this makes is never committed or shared.
// SDL2's Java side is taken from the SDL2 source the libraries are built from (DEV_TOOLS).
val devTools = System.getenv("DEV_TOOLS") ?: (System.getProperty("user.home") + "/dev-tools")
val sdlJava = file(devTools).resolve("SDL2").listFiles()?.filter { it.name.startsWith("SDL2-") }?.maxByOrNull { it.name }
    ?.resolve("android-project/app/src/main/java")
    ?: error("no SDL2 source in $devTools/SDL2")

// -Pondevice=true (tools/build_ondevice.sh): the public APK. It holds no game code: it makes the
// games on the device from the user's own files (build/ondevice, from tools/pack_ondevice.py).
val onDevice = (findProperty("ondevice") as String?) == "true"

// -PfolderTest=true: a test version beside the public one, with a package of its own. It does not look for updates.
val folderTest = onDevice && (findProperty("folderTest") as String?) == "true"

// The key of the releases: a properties file with storeFile (relative to it), storePassword, keyAlias and
// keyPassword, named by FFX_SIGNING. It stays outside the repository.
val signingFile = System.getenv("FFX_SIGNING")?.let { file(it) }?.takeIf { it.isFile }
val signingProps = signingFile?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "com.ffxthor.game"
    compileSdk = 36

    defaultConfig {
        applicationId = if (folderTest) "com.ffxthor.game.foldertest" else if (onDevice) "com.ffxthor.game.ondevice" else "com.ffxthor.game"
        resValue("string", "app_name", if (folderTest) "FFX/X-2 FOLDER TEST" else if (onDevice) "FFX/X-2 (builds on device)" else "FFX/X-2 (recomp)")
        buildConfigField("boolean", "ON_DEVICE", onDevice.toString())
        buildConfigField("boolean", "PLAY_FOLDER", onDevice.toString())
        buildConfigField("boolean", "FOLDER_TEST", folderTest.toString())
        minSdk = 30
        targetSdk = 36
        versionCode = 9
        versionName = "0.3.0"
        // Updater.java: the list of releases, and where their APKs must come from. To test an update, a
        // build can be given another list (updateFeed, updateFiles) and an older version (appCode, appVersion).
        val repo = "RetroWave64/Final-Fantasy-X-X-2-HD-Remaster-Recomp"
        val feed = findProperty("updateFeed") as String? ?: "https://api.github.com/repos/$repo/releases?per_page=10"
        val files = findProperty("updateFiles") as String? ?: "https://github.com/$repo/releases/download/"
        buildConfigField("String", "UPDATE_FEED", "\"$feed\"")
        buildConfigField("String", "UPDATE_FILES", "\"$files\"")
        manifestPlaceholders["cleartext"] = feed.startsWith("http://127.0.0.1").toString()
        manifestPlaceholders["profileable"] = folderTest.toString()
        // To test a first start beside an installed app: another package name.
        (findProperty("appId") as String?)?.let { applicationId = it; resValue("string", "app_name", "FFX/X-2 FIRST START TEST") }
        (findProperty("appCode") as String?)?.let { versionCode = it.toInt() }
        (findProperty("appVersion") as String?)?.let { versionName = it }
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildFeatures { buildConfig = true; resValues = true }
    androidResources { noCompress += "zip" }

    lint { checkReleaseBuilds = false }

    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = signingFile!!.parentFile.resolve(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (signingProps != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(rootProject.file(if (onDevice) "../build/ondevice/jniLibs" else "../build/jniLibs").path)
            if (onDevice) assets.directories.add(rootProject.file("../build/ondevice/assets").path)
            java.directories.add(sdlJava.path)
            assets.directories.add(rootProject.file("../build/tables/assets").path)   // releases.txt: hashes only (tools/release.py)
        }
    }

    packaging {
        jniLibs { useLegacyPackaging = true }
        resources.excludes += listOf("META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*,INDEX.LIST,*.md,*.kotlin_module}", "META-INF/versions/9/OSGI-INF/**", "google/protobuf/*.proto")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Steam achievements (SteamLink.java): JavaSteam (MIT) speaks Steam's protocol; the others are what
// it needs, and ZXing draws the sign-in code.
dependencies {
    implementation("in.dragonbra:javasteam:1.8.0")
    implementation("com.google.protobuf:protobuf-java:4.31.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.2")
    implementation("org.bouncycastle:bcprov-jdk18on:1.77")
    implementation("com.google.zxing:core:3.5.3")
}

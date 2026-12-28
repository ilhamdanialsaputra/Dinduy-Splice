import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "id.dinduy.splice"
    compileSdk = 35
    defaultConfig {
        applicationId = "id.dinduy.splice"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug") // ganti dengan keystore rilis sendiri
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    buildFeatures { compose = true }
    lint { checkReleaseBuilds = false; abortOnError = false }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.media3.exoplayer)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.serialization.json)
    implementation(libs.datastore)
    implementation(libs.coil.compose)
    implementation(libs.work.runtime)
    implementation(libs.coroutines.android)
    // hanya dipakai saat impor stiker Lottie (dipanggang jadi sprite sheet); render preview / export tidak bergantung padanya
    implementation(libs.lottie)
    testImplementation(libs.junit)
}

// Stiker Noto animasi (CC BY 4.0): versi dikunci + checksum; daftar di app/stickers.txt
val stickerOut = layout.buildDirectory.dir("generated/stickers")
val fetchStickers = tasks.register("fetchStickers") {
    val url = "https://registry.npmjs.org/optio-emoji-animated/-/optio-emoji-animated-0.1.0.tgz"
    val sha = "dc55ede72934288c0f485492a47d6428e1b2cb12fe38135e4c073ca74405bc5d"
    val list = file("stickers.txt")
    inputs.file(list); inputs.property("sha", sha); outputs.dir(stickerOut)
    doLast {
        val tgz = temporaryDir.resolve("noto.tgz")
        try { URI(url).toURL().openStream().use { i -> tgz.outputStream().use { i.copyTo(it) } } }
        catch (e: Exception) { throw GradleException("Sticker download failed: $url (${e.message})") }
        val got = MessageDigest.getInstance("SHA-256").digest(tgz.readBytes()).joinToString("") { "%02x".format(it) }
        if (got != sha) throw GradleException("Sticker checksum mismatch: $got")
        val tmp = temporaryDir.resolve("x"); tmp.deleteRecursively()
        project.copy { from(project.tarTree(project.resources.gzip(tgz))); into(tmp) }
        val out = stickerOut.get().asFile; out.deleteRecursively()
        val noto = out.resolve("noto").apply { mkdirs() }
        list.readLines().forEach { line ->
            val code = line.substringBefore('|')
            val src = tmp.resolve("package/lottie/$code.json.gz")
            if (!src.isFile) throw GradleException("Sticker $code is not in the package")
            GZIPInputStream(src.inputStream()).use { i -> noto.resolve("$code.json").outputStream().use { i.copyTo(it) } }
        }
        list.copyTo(noto.resolve("index.txt"))
        listOf("LICENSE", "NOTICE").forEach { tmp.resolve("package/$it").copyTo(out.resolve("licenses/noto-$it.txt")) }
    }
}
android.sourceSets.getByName("main").assets.srcDir(stickerOut)
tasks.named("preBuild") { dependsOn(fetchStickers) }

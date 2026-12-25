import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
  alias(libs.plugins.android.library)
}

/** The GameNative commit this module's code and files were taken from (see README.md). */
val upstreamCommit = "7b5faaab9ff66d85f726f176cf21e34b8c085087"

/** A file in GameNative's repository, where it goes in this module's build, and what it must contain. */
data class Upstream(val path: String, val dest: String, val sha256: String) : java.io.Serializable

/**
 * Upstream's prebuilt pieces that the engine code expects to find inside the app: the native
 * libraries its Java side loads, and the archives it unpacks into a game's Windows folder at
 * launch (graphics wrapper, DXVK, FEX). They are not kept in this repository; the build downloads
 * each from the pinned commit and checks its SHA-256, as it does for libarchive.
 */
val upstreamFiles =
  listOf(
    Upstream("app/src/legacy/assets/graphics_driver/wrapper.tzst", "assets/graphics_driver/wrapper.tzst", "d9da0c951e769ea396d74141e1850eab61bbae25926bd141de0fa3618071e5c6"),
    Upstream("app/src/legacy/assets/graphics_driver/extra_libs.tzst", "assets/graphics_driver/extra_libs.tzst", "6f4914c0fa005b167270f26a2f176ff9a851b741f9fe3b3f969459d93e4644bc"),
    Upstream("app/src/legacy/assets/graphics_driver/zink_dlls.tzst", "assets/graphics_driver/zink_dlls.tzst", "efe27f0de6a55bfb6c2e9eab79b6baaae64b35af81ce49c097de6b720f258cbb"),
    Upstream("app/src/main/assets/dxwrapper/dxvk-2.6.1-gplasync.tzst", "assets/dxwrapper/dxvk-2.6.1-gplasync.tzst", "b397293f0018a063fde5ec67030d44461e67606c645e9b81bfd845c5177fe158"),
    Upstream("app/src/legacy/assets/dxwrapper/d8vk-1.0.tzst", "assets/dxwrapper/d8vk-1.0.tzst", "5e18deb3deedc937dad9974013c2039f8110f9baf6a520c4310ec888d8a59511"),
    // vkd3d-proton: Direct3D 12 on Vulkan.
    Upstream("app/src/main/assets/dxwrapper/vkd3d-2.14.1.tzst", "assets/dxwrapper/vkd3d-2.14.1.tzst", "b17d32de8178201f15a49ac5cd137778f8477c7fe75343963e2158b86a8159ba"),
    Upstream("app/src/main/assets/fexcore/fexcore-2605.tzst", "assets/fexcore/fexcore-2605.tzst", "2de0a0502190bfc96e62f1f9a252dec9cd81b59c3fbda763dfc5bea812afd437"),
    Upstream("app/src/main/assets/wowbox64/wowbox64-0.4.2.tzst", "assets/wowbox64/wowbox64-0.4.2.tzst", "90e6fefea2c9189c2556d6e0661ec4325dfc41fa82413a44a2485ae223e38efd"),
    Upstream("app/src/legacy/jniLibs/arm64-v8a/libwinlator.so", "jniLibs/arm64-v8a/libwinlator.so", "36f8266494eb2208faab90a8d3063bb087d6f819ad1c20d283f5731445d97246"),
    Upstream("app/src/legacy/jniLibs/arm64-v8a/libwinlator_11.so", "jniLibs/arm64-v8a/libwinlator_11.so", "ef0872b3b1ec159bdc4d52df72e26941fb8272856ef6ca060bc9538879709752"),
    Upstream("app/src/legacy/jniLibs/arm64-v8a/libxconnectorpatch.so", "jniLibs/arm64-v8a/libxconnectorpatch.so", "02f200fc6f5a929d222cb984e4f8e08e6c7621d950d8c003f10533e8a00e1b0a"),
    Upstream("app/src/legacy/jniLibs/arm64-v8a/libextras.so", "jniLibs/arm64-v8a/libextras.so", "effbf9851ff89fd45351a1f933a2496da31effda5d402d126b6611d61ccf5419"),
    Upstream("app/src/legacy/jniLibs/arm64-v8a/libvulkan_renderer.so", "jniLibs/arm64-v8a/libvulkan_renderer.so", "1cd3ae422b52424d030f3f1ac40fdccf46c74a6ea4bf6ea6e99bd9825066e805"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libevshim.so", "jniLibs/arm64-v8a/libevshim.so", "64d67ac6dc356ae8c1a121331b78dbab60ea9efd516fd747e157e9325e17f490"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libahbimage.so", "jniLibs/arm64-v8a/libahbimage.so", "c3aa2dd78785250d2cdfcb739ddcf1bfce48e3aed3cdb792d3c890db211ac8fa"),
    // PulseAudio: the sound server (run as a program from the native library folder) and its modules.
    Upstream("app/src/main/assets/pulseaudio-gamenative-20260919.tzst", "assets/pulseaudio-gamenative-20260919.tzst", "e64090772d8def3347f307a1b308713664ce027532137e6afb774931f2160259"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libpulseaudio.so", "jniLibs/arm64-v8a/libpulseaudio.so", "c70622e9dadb31aba51b36ca6313a944e0febd8beabea5ace4b9f42ce951d350"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libpulse.so", "jniLibs/arm64-v8a/libpulse.so", "061a0479989dd406924c837d7a09a59f086aec122d8b636b518da1658f225052"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libpulsecommon-13.0.so", "jniLibs/arm64-v8a/libpulsecommon-13.0.so", "febdaa6fb344775f0c980c100e33046b27c9701d24346a45890b640380147a26"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libpulsecore-13.0.so", "jniLibs/arm64-v8a/libpulsecore-13.0.so", "1bbfb039b159da9b6c0090e3309e6f686b1468e8a4d77b8a61612fa3af3e576a"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libsndfile.so", "jniLibs/arm64-v8a/libsndfile.so", "d6b61f5dddedce3cd29c5db9b58b5dd16a4b3faebfcbe925bc9432e2993831ee"),
    Upstream("app/src/main/jniLibs/arm64-v8a/libltdl.so", "jniLibs/arm64-v8a/libltdl.so", "bc12038c8cedb7ba405b6621b579ad6b643e018b12f5f1d01e6cb78169e49907"),
  )

abstract class FetchUpstreamTask : DefaultTask() {
  @get:Input abstract val baseUrl: Property<String>
  @get:Input abstract val files: ListProperty<Upstream>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun fetch() {
    val out = outputDir.get().asFile
    for (file in files.get()) {
      val target = out.resolve(file.dest)
      fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
      // Kept from an earlier build when it is still the right file.
      if (target.isFile && digest(target.readBytes()) == file.sha256) continue
      val bytes = URI(baseUrl.get() + file.path).toURL().openStream().use { it.readBytes() }
      check(digest(bytes) == file.sha256) { "Checksum mismatch for ${file.path}: expected ${file.sha256}, got ${digest(bytes)}" }
      target.parentFile.mkdirs()
      target.writeBytes(bytes)
    }
  }
}

val fetchUpstream =
  tasks.register<FetchUpstreamTask>("fetchUpstream") {
    baseUrl = "https://raw.githubusercontent.com/utkarshdalal/GameNative/$upstreamCommit/"
    files = upstreamFiles
    outputDir = layout.buildDirectory.dir("upstream")
  }

/** Hands one folder of what [fetchUpstream] downloaded to the Android build. */
abstract class UpstreamFolderTask : DefaultTask() {
  @get:InputDirectory abstract val source: DirectoryProperty
  @get:Input abstract val folder: Property<String>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty
  @get:Inject abstract val fs: FileSystemOperations

  @TaskAction
  fun copy() {
    fs.sync {
      from(source.dir(folder))
      into(outputDir)
    }
  }
}

val upstreamAssets =
  tasks.register<UpstreamFolderTask>("upstreamAssets") {
    source = fetchUpstream.flatMap { it.outputDir }
    folder = "assets"
    outputDir = layout.buildDirectory.dir("generated/upstreamAssets")
  }

val upstreamJniLibs =
  tasks.register<UpstreamFolderTask>("upstreamJniLibs") {
    source = fetchUpstream.flatMap { it.outputDir }
    folder = "jniLibs"
    outputDir = layout.buildDirectory.dir("generated/upstreamJniLibs")
  }

/**
 * Turnip, the open-source Vulkan driver for Adreno GPUs, as built by the DroidDeck project
 * ("DD-Turnip": Mesa with their patch set, GPL-3.0; each release comes with its full source).
 * The release holds a driver for Android and one for their own Linux system; only the Android
 * one is taken, with the notice that says where its source is. Pinned by SHA-256 like everything
 * else here. When moving to a newer release, change the tag in EngineRuntime.TURNIP as well.
 */
val turnipTag = "DD-Turnip-v1.9.0"

abstract class FetchTurnipTask : DefaultTask() {
  @get:Input abstract val url: Property<String>
  @get:Input abstract val sha256: Property<String>
  @get:Input abstract val tag: Property<String>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun fetch() {
    val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
    val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    check(actual == sha256.get()) { "Checksum mismatch for ${url.get()}: expected ${sha256.get()}, got $actual" }
    val wanted = mapOf("android/meta.json" to "meta.json", "android/libvulkan_freedreno.so" to "libvulkan_freedreno.so", "NOTICE" to "NOTICE")
    val folder = outputDir.get().asFile.resolve("turnip/${tag.get()}")
    folder.deleteRecursively()
    folder.mkdirs()
    ZipInputStream(bytes.inputStream()).use { zip ->
      while (true) {
        val entry = zip.nextEntry ?: break
        wanted[entry.name]?.let { name -> folder.resolve(name).outputStream().use { zip.copyTo(it) } }
      }
    }
    check(folder.list()?.size == wanted.size) { "${url.get()} does not hold the Android driver where it is expected" }
  }
}

val fetchTurnip =
  tasks.register<FetchTurnipTask>("fetchTurnip") {
    url = "https://github.com/Droid-Deck/Drivers-CI/releases/download/$turnipTag/$turnipTag.zip"
    sha256 = "842cd6b9b3a3325d18cb6e78fdef012253fded2be420b121c41df84d5eb85e90"
    tag = turnipTag
    outputDir = layout.buildDirectory.dir("generated/turnipAssets")
  }

androidComponents {
  onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(fetchTurnip, FetchTurnipTask::outputDir)
    variant.sources.assets?.addGeneratedSourceDirectory(upstreamAssets, UpstreamFolderTask::outputDir)
    variant.sources.jniLibs?.addGeneratedSourceDirectory(upstreamJniLibs, UpstreamFolderTask::outputDir)
  }
}

/*
 * The game engine: the part that runs Windows programs. It is GameNative's copy of the Winlator
 * engine (GPL-3.0), kept in its own module and under its original Java packages so that it can be
 * compared with, and updated from, upstream file by file. See README.md in this folder.
 */
android {
  // The engine's own files import `app.gamenative.R` and `app.gamenative.BuildConfig`. Using that
  // name here generates both, so those files need no edits. It is only a Java package name; the
  // app's identity is set in :app.
  namespace = "app.gamenative"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }
  defaultConfig {
    minSdk = 28
    // Upstream builds a variant for VR headsets; this is never one.
    buildConfigField("boolean", "XR_BUILD", "false")
    // Upstream has a "modern" flavour for apps that target current Android, which has to work
    // around not being allowed to run downloaded programs. This app targets Android 9 like
    // upstream's "legacy" flavour (see :app), so it uses that flavour's settings and files.
    buildConfigField("boolean", "MODERN_ANDROID", "false")
    // The library preloaded into every runtime program to fix up paths. Upstream's has its own package
    // name compiled in, so this app builds its own (native/redirect-shim).
    buildConfigField("String", "PRELOAD_BIONIC_SO", "\"libol_redirect.so\"")
  }
  buildFeatures { buildConfig = true }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  lint {
    // Vendored code is not held to this project's lint rules; it is checked by using it.
    checkReleaseBuilds = false
    abortOnError = false
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation("androidx.appcompat:appcompat:1.7.1")
  implementation("androidx.collection:collection:1.5.0")
  implementation("androidx.datastore:datastore-preferences:1.1.7")
  implementation("com.google.android.material:material:1.13.0")
  // Two engine files use small pieces of Compose (a state saver and pointer types); no UI is built with it here.
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation("androidx.compose.runtime:runtime-saveable")
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.timber)
  implementation(libs.commons.compress)
  implementation(libs.xz)
  implementation("${libs.zstd.jni.get()}@aar")
}

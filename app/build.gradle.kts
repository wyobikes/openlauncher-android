import org.gradle.process.ExecOperations
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipInputStream

// Release signing details live in keystore.properties, which is not committed.
// Without that file the release build is left unsigned.
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

/**
 * The processor types the app's native code is built for. The main build is 64-bit ARM only
 * (`arm64-v8a`), which is what nearly every current phone and tablet has. `-Pabi=armeabi-v7a`
 * builds the 32-bit version for older devices, `-Pabi=x86_64` one for emulators and Chromebooks,
 * and a comma-separated list puts several in one larger APK.
 */
val supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val targetAbis: List<String> =
  (providers.gradleProperty("abi").orNull?.split(',')?.map { it.trim() } ?: listOf("arm64-v8a")).also { chosen ->
    require(chosen.isNotEmpty() && supportedAbis.containsAll(chosen)) { "-Pabi must be one or more of $supportedAbis, not $chosen" }
  }

/** Where the Rust bridge to Brave's ad-block engine lives. */
val adblockBridgeDir = rootProject.layout.projectDirectory.dir("native/adblock-bridge")

/**
 * Builds the Rust bridge for each kind of Android processor and lays the results out the way
 * the Android build expects native libraries. Needs `cargo` on the PATH with the three Android
 * targets installed (`rustup target add aarch64-linux-android armv7-linux-androideabi
 * x86_64-linux-android`), and the NDK named by `ndkVersion`.
 */
abstract class CargoAndroidTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: DirectoryProperty
  @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val manifest: RegularFileProperty
  @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val lockFile: RegularFileProperty
  @get:Internal abstract val crateDir: DirectoryProperty
  @get:Internal abstract val ndkDir: DirectoryProperty
  @get:Input abstract val ndkVersion: Property<String>
  @get:Input abstract val minSdk: Property<Int>
  @get:Input abstract val abis: ListProperty<String>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun build() {
    // Android's name for the processor, Rust's name for it, and the NDK compiler that links for it.
    val targets =
      listOf(
        Triple("arm64-v8a", "aarch64-linux-android", "aarch64-linux-android"),
        Triple("armeabi-v7a", "armv7-linux-androideabi", "armv7a-linux-androideabi"),
        Triple("x86_64", "x86_64-linux-android", "x86_64-linux-android"),
      )
    val prebuilt = ndkDir.get().asFile.resolve("toolchains/llvm/prebuilt").listFiles()?.singleOrNull { it.isDirectory }
    checkNotNull(prebuilt) { "The Android NDK ${ndkVersion.get()} is not installed; install it with sdkmanager \"ndk;${ndkVersion.get()}\"" }
    val out = outputDir.get().asFile
    out.deleteRecursively()
    for ((abi, rustTarget, clang) in targets.filter { it.first in abis.get() }) {
      exec.exec {
        workingDir = crateDir.get().asFile
        commandLine("cargo", "build", "--release", "--locked", "--target", rustTarget)
        environment("CARGO_TARGET_${rustTarget.uppercase().replace('-', '_')}_LINKER", prebuilt.resolve("bin/$clang${minSdk.get()}-clang").path)
      }
      val built = crateDir.get().asFile.resolve("target/$rustTarget/release/libadblock_bridge.so")
      built.copyTo(out.resolve("$abi/libadblock_bridge.so"), overwrite = true)
    }
  }
}

val adblockBridgeAndroid =
  tasks.register<CargoAndroidTask>("adblockBridgeAndroid") {
    sources = adblockBridgeDir.dir("src")
    manifest = adblockBridgeDir.file("Cargo.toml")
    lockFile = adblockBridgeDir.file("Cargo.lock")
    crateDir = adblockBridgeDir
    ndkDir = androidComponents.sdkComponents.ndkDirectory
    ndkVersion = android.ndkVersion
    minSdk = 24
    abis = targetAbis
    outputDir = layout.buildDirectory.dir("generated/adblockJniLibs")
  }

/** Where the C bridge to libarchive lives. */
val archiveBridgeDir = rootProject.layout.projectDirectory.dir("native/archive-bridge")

/** Downloads a source release, checks its SHA-256, and unpacks it. */
abstract class FetchSourceTask @Inject constructor(private val archives: ArchiveOperations, private val files: FileSystemOperations) : DefaultTask() {
  @get:Input abstract val url: Property<String>
  @get:Input abstract val sha256: Property<String>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun fetch() {
    val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
    val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    check(actual == sha256.get()) { "Checksum mismatch for ${url.get()}: expected ${sha256.get()}, got $actual" }
    val tarball = temporaryDir.resolve("source.tar.gz").apply { writeBytes(bytes) }
    files.sync {
      from(archives.tarTree(archives.gzip(tarball)))
      into(outputDir)
    }
  }
}

// XZ Utils (0BSD licence): liblzma, which libarchive needs to unpack 7z archives. Pinned and
// verified the same way.
val xzVersion = "5.8.4"
val fetchXz =
  tasks.register<FetchSourceTask>("fetchXz") {
    url = "https://github.com/tukaani-project/xz/releases/download/v$xzVersion/xz-$xzVersion.tar.gz"
    sha256 = "0014c7886930454fe8bd4228665b51af55eeae560ea135c9c4cd33f55b2591d9"
    outputDir = layout.buildDirectory.dir("xz-source")
  }

// Zstandard (BSD licence): the compression newer zip and 7z archives use. Pinned and verified
// the same way.
val zstdVersion = "1.6.0"
val fetchZstd =
  tasks.register<FetchSourceTask>("fetchZstd") {
    url = "https://github.com/meta/zstd/releases/download/v$zstdVersion/zstd-$zstdVersion.tar.gz"
    sha256 = "2ba599ae2a257976278e7e71e998433a387bfd18aa7b78678229fd5d84f5e9b8"
    outputDir = layout.buildDirectory.dir("zstd-source")
  }

// libarchive (BSD licence), pinned to a release and verified before it is built.
val libarchiveVersion = "3.8.11"
val fetchLibarchive =
  tasks.register<FetchSourceTask>("fetchLibarchive") {
    url = "https://github.com/libarchive/libarchive/releases/download/v$libarchiveVersion/libarchive-$libarchiveVersion.tar.gz"
    sha256 = "900fe9fc7237c2b04f090f3c3648de8fe597525771f5035016537ce2d667d12b"
    outputDir = layout.buildDirectory.dir("libarchive-source")
  }

/**
 * Builds liblzma and libzstd, then libarchive and the bridge with CMake: for each kind of Android processor when [ndkDir]
 * is set, or for this computer when it is not. Needs `cmake` and `make` on the PATH.
 */
abstract class CmakeBridgeTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val bridgeSources: DirectoryProperty
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val librarySources: DirectoryProperty
  @get:Input abstract val libraryFolder: Property<String>
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val xzSources: DirectoryProperty
  @get:Input abstract val xzFolder: Property<String>
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val zstdSources: DirectoryProperty
  @get:Input abstract val zstdFolder: Property<String>
  @get:Internal abstract val ndkDir: DirectoryProperty
  @get:Input @get:Optional abstract val ndkVersion: Property<String>
  @get:Input abstract val abis: ListProperty<String>
  @get:Input abstract val javaHome: Property<String>
  @get:Internal abstract val workDir: DirectoryProperty
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun build() {
    val out = outputDir.get().asFile
    out.deleteRecursively()
    val library = librarySources.get().asFile.resolve(libraryFolder.get())
    val xz = xzSources.get().asFile.resolve(xzFolder.get())
    val zstd = zstdSources.get().asFile.resolve(zstdFolder.get())
    // An empty list of processor types means "this computer".
    for (abi in abis.get().ifEmpty { listOf("host") }) {
      val buildDir = workDir.get().asFile.resolve(abi)
      val target =
        if (abi == "host") listOf("-DJAVA_HOME=${javaHome.get()}")
        else listOf(
          "-DCMAKE_TOOLCHAIN_FILE=${ndkDir.get().asFile.resolve("build/cmake/android.toolchain.cmake")}",
          "-DANDROID_ABI=$abi",
          "-DANDROID_PLATFORM=android-24",
        )
      // liblzma first, as a static library: libarchive's build looks for a
      // finished library, so it cannot be built in the same CMake run.
      val xzBuild = buildDir.resolve("xz")
      exec.exec {
        commandLine(
          listOf(
            "cmake", "-S", xz.path, "-B", xzBuild.path, "-G", "Unix Makefiles", "-DCMAKE_BUILD_TYPE=MinSizeRel",
            "-DBUILD_SHARED_LIBS=OFF", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON", "-DXZ_THREADS=no", "-DXZ_NLS=OFF", "-DXZ_DOC=OFF",
            "-DXZ_TOOL_XZ=OFF", "-DXZ_TOOL_XZDEC=OFF", "-DXZ_TOOL_LZMADEC=OFF", "-DXZ_TOOL_LZMAINFO=OFF", "-DXZ_TOOL_SCRIPTS=OFF",
          ) + target
        )
      }
      exec.exec { commandLine("cmake", "--build", xzBuild.path, "--target", "liblzma", "--parallel") }
      // libzstd the same way: only the static library, without the command-line program.
      val zstdBuild = buildDir.resolve("zstd")
      exec.exec {
        commandLine(
          listOf(
            "cmake", "-S", zstd.resolve("build/cmake").path, "-B", zstdBuild.path, "-G", "Unix Makefiles", "-DCMAKE_BUILD_TYPE=MinSizeRel",
            "-DCMAKE_POSITION_INDEPENDENT_CODE=ON", "-DZSTD_BUILD_STATIC=ON", "-DZSTD_BUILD_SHARED=OFF", "-DZSTD_BUILD_PROGRAMS=OFF",
            "-DZSTD_BUILD_TESTS=OFF", "-DZSTD_MULTITHREAD_SUPPORT=OFF", "-DZSTD_LEGACY_SUPPORT=OFF",
          ) + target
        )
      }
      exec.exec { commandLine("cmake", "--build", zstdBuild.path, "--target", "libzstd_static", "--parallel") }
      exec.exec {
        commandLine(
          listOf(
            "cmake", "-S", bridgeSources.get().asFile.path, "-B", buildDir.resolve("bridge").path, "-G", "Unix Makefiles", "-DCMAKE_BUILD_TYPE=MinSizeRel",
            "-DLIBARCHIVE_SOURCE_DIR=$library",
            "-DLIBLZMA_INCLUDE_DIR=${xz.resolve("src/liblzma/api")}", "-DLIBLZMA_LIBRARY=${xzBuild.resolve("liblzma.a")}",
            "-DZSTD_INCLUDE_DIR=${zstd.resolve("lib")}", "-DZSTD_LIBRARY=${zstdBuild.resolve("lib/libzstd.a")}",
          ) + target
        )
      }
      exec.exec { commandLine("cmake", "--build", buildDir.resolve("bridge").path, "--target", "archive_bridge", "--parallel") }
      buildDir.resolve("bridge/libarchive_bridge.so").copyTo(out.resolve(if (abi == "host") "libarchive_bridge.so" else "$abi/libarchive_bridge.so"), overwrite = true)
    }
  }
}

val archiveBridgeAndroid =
  tasks.register<CmakeBridgeTask>("archiveBridgeAndroid") {
    bridgeSources = archiveBridgeDir
    librarySources = fetchLibarchive.flatMap { it.outputDir }
    libraryFolder = "libarchive-$libarchiveVersion"
    xzSources = fetchXz.flatMap { it.outputDir }
    xzFolder = "xz-$xzVersion"
    zstdSources = fetchZstd.flatMap { it.outputDir }
    zstdFolder = "zstd-$zstdVersion"
    ndkDir = androidComponents.sdkComponents.ndkDirectory
    ndkVersion = android.ndkVersion
    abis = targetAbis
    javaHome = System.getProperty("java.home")
    workDir = layout.buildDirectory.dir("archive-bridge/android")
    outputDir = layout.buildDirectory.dir("generated/archiveJniLibs")
  }

/** The same bridge built for this computer, so the unit tests can read real archives. */
val archiveBridgeHost =
  tasks.register<CmakeBridgeTask>("archiveBridgeHost") {
    bridgeSources = archiveBridgeDir
    librarySources = fetchLibarchive.flatMap { it.outputDir }
    libraryFolder = "libarchive-$libarchiveVersion"
    xzSources = fetchXz.flatMap { it.outputDir }
    xzFolder = "xz-$xzVersion"
    zstdSources = fetchZstd.flatMap { it.outputDir }
    zstdFolder = "zstd-$zstdVersion"
    abis = emptyList<String>()
    javaHome = System.getProperty("java.home")
    workDir = layout.buildDirectory.dir("archive-bridge/host-work")
    outputDir = layout.buildDirectory.dir("archive-bridge/host")
  }

/** Where the game runtime's path redirector lives (see redirect.c there). */
val redirectShimDir = rootProject.layout.projectDirectory.dir("native/redirect-shim")

/**
 * Builds a small CMake project that needs nothing but a C compiler: for each kind of Android
 * processor when [ndkDir] is set, or for this computer when [abis] is empty.
 */
abstract class CmakeSimpleTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: DirectoryProperty
  @get:Input abstract val libraryFile: Property<String>
  @get:Internal abstract val ndkDir: DirectoryProperty
  @get:Input @get:Optional abstract val ndkVersion: Property<String>
  @get:Input abstract val abis: ListProperty<String>
  @get:Internal abstract val workDir: DirectoryProperty
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun build() {
    val out = outputDir.get().asFile
    out.deleteRecursively()
    for (abi in abis.get().ifEmpty { listOf("host") }) {
      val buildDir = workDir.get().asFile.resolve(abi)
      val target =
        if (abi == "host") emptyList()
        else listOf(
          "-DCMAKE_TOOLCHAIN_FILE=${ndkDir.get().asFile.resolve("build/cmake/android.toolchain.cmake")}",
          "-DANDROID_ABI=$abi",
          "-DANDROID_PLATFORM=android-24",
        )
      exec.exec { commandLine(listOf("cmake", "-S", sources.get().asFile.path, "-B", buildDir.path, "-G", "Unix Makefiles", "-DCMAKE_BUILD_TYPE=MinSizeRel") + target) }
      exec.exec { commandLine("cmake", "--build", buildDir.path, "--parallel") }
      buildDir.resolve(libraryFile.get()).copyTo(out.resolve(if (abi == "host") libraryFile.get() else "$abi/${libraryFile.get()}"), overwrite = true)
    }
  }
}

val redirectShimAndroid =
  tasks.register<CmakeSimpleTask>("redirectShimAndroid") {
    sources = redirectShimDir
    libraryFile = "libol_redirect.so"
    ndkDir = androidComponents.sdkComponents.ndkDirectory
    ndkVersion = android.ndkVersion
    abis = targetAbis
    workDir = layout.buildDirectory.dir("redirect-shim/android")
    outputDir = layout.buildDirectory.dir("generated/redirectJniLibs")
  }

/** The redirector built for this computer, so a unit test can run a real program through it. */
val redirectShimHost =
  tasks.register<CmakeSimpleTask>("redirectShimHost") {
    sources = redirectShimDir
    libraryFile = "libol_redirect.so"
    abis = emptyList<String>()
    workDir = layout.buildDirectory.dir("redirect-shim/host-work")
    outputDir = layout.buildDirectory.dir("redirect-shim/host")
  }

/** The same bridge built for this computer, so the unit tests can run the real engine. */
val adblockBridgeHost =
  tasks.register<Exec>("adblockBridgeHost") {
    workingDir = adblockBridgeDir.asFile
    commandLine("cargo", "build", "--release", "--locked")
    inputs.dir(adblockBridgeDir.dir("src"))
    inputs.files(adblockBridgeDir.file("Cargo.toml"), adblockBridgeDir.file("Cargo.lock"))
    outputs.file(adblockBridgeDir.file("target/release/${System.mapLibraryName("adblock_bridge")}"))
  }

// APKs come out as openlauncher-<build type>.apk.
base { archivesName = "openlauncher" }

android {
  namespace = "xyz.dnadve.openlauncher"
  // Compiled against the newest platform, which the current UI libraries require. This does not
  // affect which devices the app runs on (see minSdk and targetSdk).
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }
  // The ad-block engine and the archive reader are native code, built with this NDK.
  ndkVersion = "30.0.16248370"
  defaultConfig {
    applicationId = "xyz.dnadve.openlauncher"
    // Android 9, the oldest release the ARM64 Proton builds (and the devices that can run them) support.
    minSdk = 28
    // Deliberately 28: an app that targets Android 10 or newer may not run programs it has
    // downloaded into its own storage, and running Proton, Wine and the games themselves is the
    // whole point of this app. The same choice the Android Wine launchers make.
    targetSdk = 28
    versionCode = 1
    versionName = "0.1.0"
    ndk { abiFilters += targetAbis }
  }

  signingConfigs {
    if (keystoreFile.exists()) {
      create("release") {
        storeFile = file(keystore.getProperty("storeFile"))
        storePassword = keystore.getProperty("storePassword")
        keyAlias = keystore.getProperty("keyAlias")
        keyPassword = keystore.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    release {
      signingConfig = signingConfigs.findByName("release")
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions {
    unitTests.all {
      // The bridges are native code; tests use builds of them for this computer.
      it.dependsOn(adblockBridgeHost, archiveBridgeHost, redirectShimHost)
      it.systemProperty("redirect.shim", layout.buildDirectory.file("redirect-shim/host/libol_redirect.so").get().asFile.path)
      it.systemProperty("archive.bridge", layout.buildDirectory.file("archive-bridge/host/libarchive_bridge.so").get().asFile.path)
      it.systemProperty("adblock.bridge", adblockBridgeDir.file("target/release/${System.mapLibraryName("adblock_bridge")}").asFile.path)
      it.testLogging.showStandardStreams = true
    }
  }
  buildFeatures { compose = true }
  packaging {
    // The game engine starts programs from, and preloads, the app's own native libraries, so they
    // must be unpacked onto storage as real files instead of staying inside the APK.
    jniLibs { useLegacyPackaging = true }
  }
}

androidComponents {
  onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(adblockBridgeAndroid, CargoAndroidTask::outputDir)
    variant.sources.jniLibs?.addGeneratedSourceDirectory(archiveBridgeAndroid, CmakeBridgeTask::outputDir)
    variant.sources.jniLibs?.addGeneratedSourceDirectory(redirectShimAndroid, CmakeSimpleTask::outputDir)
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  // The game engine: Wine, the display server and input, in their own module (engine/README.md).
  implementation(project(":engine"))
  implementation(libs.timber)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.okhttp)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.androidx.work.runtime)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.okhttp.mockwebserver)
  debugImplementation(libs.androidx.compose.ui.tooling)
}

package xyz.dnadve.openlauncher.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.winlator.container.Container
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.ImageFsInstaller
import java.io.File
import java.io.IOException

/**
 * Installs the game runtime: the Linux root filesystem every game runs inside, and the Proton
 * build that runs the Windows program. This is the launcher's own, small replacement for the
 * part of GameNative's app that drives its engine through an install; the unpacking itself is the
 * engine's (`ImageFsInstaller`, `ContentsManager`).
 *
 * Everything here blocks for a long time (hundreds of megabytes are unpacked), so call it from a
 * background thread.
 */
object EngineRuntime {
  private const val TAG = "EngineRuntime"

  /**
   * The Proton build games run with, as the engine names it once installed: the package's own
   * version name with `proton-` in front and its version code behind.
   */
  const val PROTON = "proton-11.0-3-arm64ec-1"

  /** The path redirector, as the app's native library and as the engine preloads it (see native/redirect-shim). */
  private const val REDIRECTOR = "libol_redirect.so"

  /**
   * Tells the engine what a new game container should use. The engine copies these into constants
   * the first time its `Container` class is touched, so this must run before anything else here
   * or in the engine; it is safe to call more than once.
   */
  @JvmStatic
  fun applyDefaults() {
    DefaultVersion.VARIANT = Container.BIONIC
    DefaultVersion.WINE_VERSION = PROTON
    // "System" is the GPU driver the device came with: nothing to download, and good on recent Adreno chips.
    DefaultVersion.WRAPPER = "System"
  }

  /** Whether the root filesystem and Proton are both in place. */
  @JvmStatic
  fun isInstalled(context: Context): Boolean {
    applyDefaults()
    val imageFs = ImageFs.find(context)
    return imageFs.isValid &&
      imageFs.version >= ImageFsInstaller.LATEST_VERSION &&
      imageFs.variant == Container.BIONIC &&
      File(imageFs.libDir, REDIRECTOR).isFile &&
      protonDir(context).resolve("bin").isDirectory
  }

  private fun protonDir(context: Context) = File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_PROTON), PROTON)

  /**
   * Installs Proton from [protonPackage] (a `.wcp` file) and then the root filesystem from
   * [rootFsArchive] (`imagefs_bionic.txz`). [onStep] is told what is happening, with a percentage
   * where one is known. Throws [IOException] with a message meant for the user.
   *
   * The engine expects the root filesystem archive in the app's files folder under its own name,
   * and deletes it if it turns out to be damaged.
   */
  @JvmStatic
  fun install(context: Context, rootFsArchive: File, protonPackage: File, onStep: (step: String, percent: Int?) -> Unit) {
    applyDefaults()
    val imageFs = ImageFs.find(context)
    val expected = File(imageFs.filesDir, "imagefs_bionic.txz")
    if (rootFsArchive.canonicalFile != expected.canonicalFile) throw IOException("The root filesystem archive must be at ${expected.path}")

    // Proton first: the root filesystem install links to it.
    if (!protonDir(context).resolve("bin").isDirectory) {
      onStep("Unpacking Proton", null)
      installProton(context, protonPackage)
    }

    onStep("Unpacking the root filesystem", 0)
    // The engine decides what to install from a container's settings; this one exists only to say them.
    val settings = Container("runtime").apply {
      containerVariant = Container.BIONIC
      wineVersion = PROTON
    }
    val installed =
      try {
        ImageFsInstaller.installIfNeededFuture(context, context.assets, settings) { percent ->
          onStep("Unpacking the root filesystem", percent?.coerceIn(0, 100))
        }.get()
      } catch (e: Exception) {
        throw IOException("The root filesystem could not be unpacked: ${e.cause?.message ?: e.message}", e)
      }
    if (installed != true) throw IOException("The root filesystem could not be unpacked. The device may be out of space, or the download was damaged.")

    // Upstream only notes which kind of root filesystem this is when a game first starts, and
    // would otherwise reinstall it if asked again before then.
    imageFs.createVariantFile(Container.BIONIC)
    installRedirector(context, imageFs)
    if (!isInstalled(context)) throw IOException("The runtime was unpacked but is not complete. Check the diagnostic log.")
    onStep("Done", 100)
  }

  private fun installProton(context: Context, protonPackage: File) {
    val contents = ContentsManager(context)
    contents.syncContents()
    var failure: String? = null
    var unpacked: ContentProfile? = null
    val callback =
      object : ContentsManager.OnInstallFinishedCallback {
        override fun onFailed(reason: ContentsManager.InstallFailedReason, e: Exception?) {
          Log.e(TAG, "Proton install failed: $reason", e)
          // Already there from an earlier, interrupted install: nothing to do.
          if (reason != ContentsManager.InstallFailedReason.ERROR_EXIST) {
            failure =
              when (reason) {
                ContentsManager.InstallFailedReason.ERROR_NOSPACE -> "the device ran out of space"
                ContentsManager.InstallFailedReason.ERROR_BADTAR -> "the download is damaged"
                else -> "the package was not accepted (${reason.name})"
              }
          }
        }

        override fun onSucceed(profile: ContentProfile) {
          unpacked = profile
        }
      }
    contents.extraContentFile(Uri.fromFile(protonPackage), callback)
    failure?.let { throw IOException("Proton could not be installed: $it") }
    val profile = unpacked ?: throw IOException("Proton could not be installed: the package has no description")
    unpacked = null
    contents.finishInstallContent(profile, callback)
    failure?.let { throw IOException("Proton could not be installed: $it") }
    if (!protonDir(context).resolve("bin").isDirectory) {
      throw IOException("Proton was unpacked as \"${ContentsManager.getEntryName(profile)}\", not as \"$PROTON\" as expected")
    }
  }

  /**
   * Copies the path redirector out of the app's own libraries into the root filesystem, where
   * the engine looks for the library it preloads into every runtime program.
   */
  private fun installRedirector(context: Context, imageFs: ImageFs) {
    val source = File(context.applicationInfo.nativeLibraryDir, REDIRECTOR)
    if (!source.isFile) throw IOException("The app is missing its path redirector ($REDIRECTOR)")
    val target = File(imageFs.libDir, REDIRECTOR)
    source.copyTo(target, overwrite = true)
    FileUtils.chmod(target, 493) // rwxr-xr-x
  }
}

package xyz.dnadve.openlauncher.runtime

/**
 * The files the game runtime is made of, each pinned to an exact file by its SHA-256.
 *
 * None of them is built by this project. The root filesystem is GameNative's (the Linux
 * libraries Wine needs, built for Android); it is published on GameNative's own server, so a copy
 * is kept as a release of this project instead of leaning on their bandwidth. Proton and the
 * Windows-folder template come straight from GameNative's GitHub, where a pinned address cannot
 * change.
 */
object RuntimeManifest {
  /** The release of this project that holds the mirrored files. */
  private const val MIRROR = "https://github.com/wyobikes/openlauncher-android/releases/download/runtime-1/"

  /** The GameNative commit the engine module was taken from (see engine/README.md). */
  private const val UPSTREAM = "https://raw.githubusercontent.com/utkarshdalal/GameNative/7b5faaab9ff66d85f726f176cf21e34b8c085087/"

  val rootFs =
    RuntimeFile(
      name = "imagefs_bionic.txz",
      url = MIRROR + "imagefs_bionic.txz",
      label = "The root filesystem",
      size = 183_506_500,
      sha256 = "368db62bfc58b72c97e5169bda9aa64d4246f07964c447e27c79a065e7e9c48b",
    )

  val proton =
    RuntimeFile(
      name = "proton-11.0-3-arm64ec.wcp",
      url = "https://github.com/GameNative/proton-wine/releases/download/proton-11.0-3-20261127/proton-11.0-3-arm64ec.wcp",
      label = "Proton 11.0-3",
      size = 98_929_925,
      sha256 = "a4551b7451e93cb6394f29e7e6a9bd453ddf35840156d93908bb7ee3416e6041",
    )

  /** The start of every game's Windows folder: the helper programs the engine runs inside Wine. Kept after installing. */
  val prefixTemplate =
    RuntimeFile(
      name = "container_pattern_common.tzst",
      url = UPSTREAM + "app/src/legacy/assets/container_pattern_common.tzst",
      label = "The Windows folder template",
      size = 41_592_095,
      sha256 = "c62311ac7a10a149f33cd1b2fcdf9f79c8a6b35d8b46066b33108c003b7e85c6",
    )

  val all = listOf(proton, prefixTemplate, rootFs)

  val downloadSize: Long = all.sumOf { it.size }

  /** Roughly what the runtime takes once unpacked, plus the downloads while they are being unpacked. */
  const val SPACE_NEEDED: Long = 2_300L * 1024 * 1024
}

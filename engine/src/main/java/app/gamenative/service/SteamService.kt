package app.gamenative.service

/** Upstream's Steam connection. There is none here; see app/gamenative/Host.kt. */
class SteamService {
    companion object {
        @JvmStatic var keepAlive: Boolean = false

        @JvmStatic fun onGameProcessesSuspended() = Unit

        @JvmStatic fun onGameProcessesResumed() = Unit

        fun getAppDirPath(gameId: Int): String = ""
    }
}

package app.gamenative.powercontrol

import com.winlator.winhandler.WinHandler

/** Upstream can pin a game to chosen CPU cores from its power menu. Not offered here yet; see app/gamenative/Host.kt. */
object PowerManager {
    val pinnedGameProcessName: String? get() = null
    val ownsGameAffinity: Boolean get() = false
}

object ContainerAffinity {
    fun applyToWindowProcess(winHandler: WinHandler, processId: Int, className: String?, mask: Int, maskWoW64: Int) = Unit
}

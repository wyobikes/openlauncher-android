package app.gamenative.events

/**
 * The messages the engine sends to whatever is hosting it. Upstream's list is much longer and
 * mostly about its own screens; only the ones the engine itself raises are kept.
 */
interface AndroidEvent<T> : Event<T> {
    data object GuestProgramTerminated : AndroidEvent<Unit>
    data object EndProcess : AndroidEvent<Unit>
    data class SetBootingSplashText @JvmOverloads constructor(val text: String, val progress: Float = -1f) : AndroidEvent<Unit>
    data object ClearBootingSplash : AndroidEvent<Unit>
    data object GamescopeGameContent : AndroidEvent<Unit>
}

package eu.kanade.tachiyomi.ui.home

/**
 * Process-wide hook so the player can release the Home hero's libmpv instance *before* creating
 * its own. libmpv is a single global instance: if the hero still owns it when [PlayerActivity]
 * starts, the player can keep showing the hero's previous video even though it opened another
 * episode.
 */
object HeroPreviewRegistry {

    @Volatile
    private var releaseAction: (() -> Unit)? = null

    /** Called by the hero when its controller is alive. */
    fun register(action: (() -> Unit)?) {
        releaseAction = action
    }

    /** Stops and destroys any hero preview that is still holding libmpv. */
    fun releaseCurrent() {
        releaseAction?.invoke()
    }
}

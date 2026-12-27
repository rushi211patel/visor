package app.visor

/**
 * "Look harder" on a page where no video was found: each tap makes one more try to bring it out, on [site] only.
 * What was tried is remembered, so that it can be put back when nothing helped.
 */
class LookHarder(val site: String) {
    /** In the order in which they are tried. */
    enum class Step { PROTECTION, DESKTOP, PLAYER, EXTRACTOR, NONE }

    val tried = mutableSetOf<Step>()

    /** Whether the next try switches tracking protection off, which the user is told before. */
    fun unprotectsNext(canUnprotect: Boolean) = canUnprotect && Step.PROTECTION !in tried

    /**
     * The next try. [canUnprotect] when tracking protection is on and can be switched off here,
     * [player] is the address of the player that the page shows in a frame of its own, or null, and [canAsk] whether yt-dlp may be asked.
     */
    fun next(canUnprotect: Boolean, isDesktop: Boolean, player: String?, canAsk: Boolean = true): Step = when {
        canUnprotect && Step.PROTECTION !in tried -> Step.PROTECTION
        !isDesktop && Step.DESKTOP !in tried -> Step.DESKTOP
        player != null && Step.PLAYER !in tried -> Step.PLAYER
        canAsk && Step.EXTRACTOR !in tried -> Step.EXTRACTOR
        else -> Step.NONE
    }.also { if (it != Step.NONE) tried += it }
}

package app.visor

import android.view.View

/**
 * How far a page has loaded, as water behind its address. It rolls while the page comes in, fills up once it is there, and
 * fades. [page] stands for the tab, so that another tab's page is shown as it is and not as the end of this one.
 */
class PageLoading(private val view: View) {
    private var page: Any? = null
    private var isLoading = false

    fun show(page: Any?, percent: Int, isLoading: Boolean) {
        val water = view.water(R.color.loading_fill) ?: return
        val isOther = page !== this.page
        val wasLoading = this.isLoading && !isOther
        this.page = page
        this.isLoading = isLoading
        water.isMoving = isLoading
        if (isLoading) {
            view.animate().cancel()
            view.alpha = 1f
            view.background.level = percent * 100
            if (isOther) water.jump()
        } else if (wasLoading) {
            view.background.level = 10_000
            view.animate().alpha(0f).setStartDelay(600).setDuration(300)
        } else if (isOther) {
            view.animate().cancel()
            view.alpha = 0f
        }
    }
}

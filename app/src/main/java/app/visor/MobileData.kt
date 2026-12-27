package app.visor

import android.app.Activity

/** Below this, saving on mobile data is not worth a question. */
private const val ASK_FROM = 50_000_000L

/**
 * Saves at once, or first asks, where saving would use a lot of mobile data. [size] is what is still to come, or 0 where nobody knows.
 * Closing the question saves nothing.
 */
fun askAboutData(activity: Activity, size: Long, /** For several videos at once. */ isMany: Boolean = false, save: (waitsForWifi: Boolean) -> Unit) {
    if (!Memory.asksOnData || !Downloads.isOnData || size in 1 until ASK_FROM) return save(false)
    val sheet = Sheet(activity, "Save on mobile data?", if (size > 0) "This video is about ${readableSize(size)}." else if (isMany) "How large these videos are, is not known yet." else "How large this video is, is not known yet.")
    sheet.show(listOf(
        Row("Wait for Wi-Fi", "It starts by itself once you are on Wi-Fi", R.drawable.ic_clock, onClick = { sheet.close(); save(true) }),
        Row("Save now", "Uses your mobile data", R.drawable.ic_download, onClick = { sheet.close(); save(false) }),
    ))
}

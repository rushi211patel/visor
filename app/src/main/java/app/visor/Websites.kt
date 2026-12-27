package app.visor

/** What was typed as the address of a website for the start screen, or null where it is none. */
fun websiteFrom(typed: String): String? = Address.read(typed).let { address -> address.url.takeIf { address.isGuess || written.matches(typed.trim()) } }

/** An address with "http://" or "https://" written out. A search that only begins with those letters is none. */
private val written = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

/** [site] one place earlier (-1) or later (+1) among the others. */
fun List<Memory.Visit>.moved(site: Memory.Visit, by: Int): List<Memory.Visit> {
    val from = indexOf(site)
    if (from < 0 || from + by !in indices) return this
    return toMutableList().apply { add(from + by, removeAt(from)) }
}

/** [site] with another name or address, in its place. A website is there once, so another with that address goes. */
fun List<Memory.Visit>.changed(site: Memory.Visit, url: String, name: String): List<Memory.Visit> {
    val next = Memory.Visit(url, name.trim().ifEmpty { Home.siteName(url) })
    return mapNotNull { if (it == site) next else it.takeIf { other -> other.url != url } }
}

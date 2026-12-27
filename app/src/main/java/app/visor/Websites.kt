package app.visor

/** What was typed as the address of a website for the start screen, or null where it is none. */
fun websiteFrom(typed: String): String? = Address.read(typed).let { address -> address.url.takeIf { address.isGuess || written.matches(typed.trim()) } }

/** The web address in [copied] text: all of it, or a link with "http" among other words. Null where there is none. */
fun linkIn(copied: String): String? = websiteFrom(copied) ?: Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(copied)?.value

/** An address with "http://" or "https://" written out. A search that only begins with those letters is none. */
private val written = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

/** What is said after tabs were closed. A private page is not named: the message stands over whatever comes next. */
fun closedWords(count: Int, name: String, isPrivate: Boolean) = if (count > 1) "Closed $count tabs" else if (isPrivate) "Private tab closed" else "Closed $name"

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

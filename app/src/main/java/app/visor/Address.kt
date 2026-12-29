package app.visor

import android.net.Uri
import org.mozilla.geckoview.WebRequestError
import java.net.URLEncoder

/** Where what is typed goes, when it is not an address. The result pages of all of them stay out of the history. */
enum class SearchEngine(val title: String, private val asks: String, private val proposes: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=", "https://duckduckgo.com/ac/?type=list&q="),
    GOOGLE("Google", "https://www.google.com/search?q=", "https://suggestqueries.google.com/complete/search?client=firefox&ie=utf-8&oe=utf-8&q="),
    BING("Bing", "https://www.bing.com/search?q=", "https://api.bing.com/osjson.aspx?query="),
    BRAVE("Brave", "https://search.brave.com/search?q=", "https://search.brave.com/api/suggest?q="),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=", "https://www.startpage.com/suggestions?format=opensearch&q="),
    /** The user's own, written as an address with %s where the words go. See [Memory.ownSearch]. */
    OWN("Your own", "", "");

    fun search(words: String): String {
        val encoded = URLEncoder.encode(words, "UTF-8")
        if (this != OWN) return asks + encoded
        return Memory.ownSearch.takeIf(::isOwn)?.replace("%s", encoded) ?: DUCKDUCKGO.search(words)
    }

    /** Where the engine proposes words, or null where it does not, as a search of the user's own. */
    fun proposals(words: String): String? = proposes.ifEmpty { null }?.let { it + URLEncoder.encode(words, "UTF-8") }

    companion object {
        /** Only an encrypted address with one place for the words. */
        fun isOwn(address: String): Boolean {
            if (!address.startsWith("https://") || address.any { it.isWhitespace() }) return false
            // The website's name stands first and is fixed, so the words can only go after it.
            val after = address.removePrefix("https://")
            val name = after.takeWhile { it != '/' && it != '?' && it != '#' }
            return '.' in name && "%" !in name && "@" !in name && after.indexOf("%s") >= name.length && after.indexOf("%s") == after.lastIndexOf("%s")
        }
    }
}

/** What was typed in the address field, as an address to open. */
class Address private constructor(val url: String, /** True when "https://" was added here, so the website may turn out not to have it. */ val isGuess: Boolean) {
    companion object {
        /** "archive.org" for a page of www.archive.org. */
        fun site(url: String): String = Network.site(Uri.parse(url).host.orEmpty())

        /**
         * Some websites keep the pages for phones at an address of their own, and stay there when a computer asks.
         * "https://en.wikipedia.org/x" for "https://en.m.wikipedia.org/x". The name of the website itself never changes, such as mobile.de.
         */
        fun forComputer(url: String): String {
            val host = Uri.parse(url).host ?: return url
            val plain = withoutPhoneName(host)
            return if (plain == host) url else url.replaceFirst(host, plain)
        }

        /** "en.wikipedia.org" for "en.m.wikipedia.org". The website itself is never cut into, so mobile.de stays. */
        fun withoutPhoneName(host: String): String {
            val site = Network.site(host)
            val names = host.removeSuffix(site).split('.').filter { it.isNotEmpty() }
            val stay = names.filter { it != "m" && it != "mobile" }
            return if (stay.size == names.size || !host.endsWith(site)) host else (stay + site).joinToString(".")
        }

        private val full = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val number = Regex("""\d{1,3}(\.\d{1,3}){3}|localhost""")
        private val search = Regex("""https://([\w-]+\.)*(duckduckgo|google|bing|yahoo|startpage|ecosia|qwant|brave)\.[a-z]{2,3}(\.[a-z]{2})?/.*[?&](q|p|query)=.*""", RegexOption.IGNORE_CASE)
        private val name = Regex("""([\p{L}\p{N}-]+\.)+\p{L}[\p{L}\p{N}-]+""")

        /**
         * The same page without encryption, to try after [url] did not open. Only for an address that was typed without "https://" and
         * that nothing answered. A failed handshake means that something did answer, and that someone may be standing in between.
         */
        fun withoutEncryption(url: String, guessed: String?, category: Int, code: Int): String? =
            if (url == guessed && category == WebRequestError.ERROR_CATEGORY_NETWORK && code != WebRequestError.ERROR_OFFLINE) "http://" + url.removePrefix("https://") else null

        /** Whether [url] leads to a device at home, such as a router or a media server. Android 17 lets an app reach those only with the user's yes. */
        fun isAtHome(url: String): Boolean {
            val address = Uri.parse(url)
            if (address.scheme != "http" && address.scheme != "https") return false
            val host = address.host?.lowercase()?.removeSurrounding("[", "]")?.trimEnd('.') ?: return false
            val parts = host.split('.').map { it.toIntOrNull() ?: -1 }
            // The ranges that are kept for networks at home.
            if (parts.size == 4 && parts.all { it in 0..255 }) return parts[0] == 10 || parts[0] == 192 && parts[1] == 168 || parts[0] == 172 && parts[1] in 16..31 ||
                parts[0] == 169 && parts[1] == 254 || parts[0] == 100 && parts[1] in 64..127
            if (':' in host) return host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")
            return host != "localhost" && ('.' !in host || listOf(".local", ".lan", ".home", ".home.arpa", ".internal").any(host::endsWith))
        }

        /** Whether this page shows what someone searched for. Oriel never keeps those. */
        fun isSearch(url: String) = search.matches(url) || Memory.ownSearch.takeIf(SearchEngine::isOwn)?.let { url.startsWith(it.substringBefore("%s")) } == true

        fun read(text: String): Address {
            val typed = text.trim()
            if (full.matches(typed)) return Address(typed, false)
            val host = typed.substringBefore('/').substringBefore('?').substringBefore('#').replace(Regex(""":\d{1,5}$"""), "")
            if (typed.none { it.isWhitespace() } && (number.matches(host) || name.matches(host))) return Address("https://$typed", true)
            return Address(Memory.searchEngine.search(typed), false)
        }
    }
}

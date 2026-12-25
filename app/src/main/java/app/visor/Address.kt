package app.visor

import android.net.Uri
import org.mozilla.geckoview.WebRequestError
import java.net.URLEncoder

/** Where what is typed goes, when it is not an address. The result pages of all of them stay out of the history. */
enum class SearchEngine(val title: String, private val asks: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    GOOGLE("Google", "https://www.google.com/search?q="),
    BING("Bing", "https://www.bing.com/search?q="),
    BRAVE("Brave", "https://search.brave.com/search?q="),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=");

    fun search(words: String) = asks + URLEncoder.encode(words, "UTF-8")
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
            val site = Network.site(host)
            val names = host.removeSuffix(site).split('.').filter { it.isNotEmpty() }
            val stay = names.filter { it != "m" && it != "mobile" }
            return if (stay.size == names.size || !host.endsWith(site)) url else url.replaceFirst(host, (stay + site).joinToString("."))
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

        /** Whether this page shows what someone searched for. Visor never keeps those. */
        fun isSearch(url: String) = search.matches(url)

        fun read(text: String): Address {
            val typed = text.trim()
            if (full.matches(typed)) return Address(typed, false)
            val host = typed.substringBefore('/').substringBefore('?').substringBefore('#').replace(Regex(""":\d{1,5}$"""), "")
            if (typed.none { it.isWhitespace() } && (number.matches(host) || name.matches(host))) return Address("https://$typed", true)
            return Address(Memory.searchEngine.search(typed), false)
        }
    }
}

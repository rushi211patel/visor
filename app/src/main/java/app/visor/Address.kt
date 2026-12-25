package app.visor

import android.net.Uri
import org.mozilla.geckoview.WebRequestError
import java.net.URLEncoder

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

        /** Whether this page shows what someone searched for. Visor never keeps those. */
        fun isSearch(url: String) = search.matches(url)

        fun read(text: String): Address {
            val typed = text.trim()
            if (full.matches(typed)) return Address(typed, false)
            val host = typed.substringBefore('/').substringBefore('?').substringBefore('#').replace(Regex(""":\d{1,5}$"""), "")
            if (typed.none { it.isWhitespace() } && (number.matches(host) || name.matches(host))) return Address("https://$typed", true)
            // It does not keep who searched for what.
            return Address("https://duckduckgo.com/?q=" + URLEncoder.encode(typed, "UTF-8"), false)
        }
    }
}

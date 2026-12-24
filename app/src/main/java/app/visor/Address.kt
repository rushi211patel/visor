package app.visor

import java.net.URLEncoder

/** What was typed in the address field, as an address to open. */
class Address private constructor(val url: String, /** True when "https://" was added here, so the website may turn out not to have it. */ val isGuess: Boolean) {
    companion object {
        private val full = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val number = Regex("""\d{1,3}(\.\d{1,3}){3}|localhost""")
        private val search = Regex("""https://([\w-]+\.)*(duckduckgo|google|bing|yahoo|startpage|ecosia|qwant|brave)\.[a-z]{2,3}(\.[a-z]{2})?/.*[?&](q|p|query)=.*""", RegexOption.IGNORE_CASE)
        private val name = Regex("""([\p{L}\p{N}-]+\.)+\p{L}[\p{L}\p{N}-]+""")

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

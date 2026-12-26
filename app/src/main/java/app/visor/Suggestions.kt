package app.visor

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import java.io.IOException

/**
 * What the chosen search engine proposes while something is typed. Off until it is switched on, as it sends the letters to that
 * engine. It asks without cookies, over an encrypted connection, and never from a private tab.
 */
object Suggestions {
    private const val MOST = 4

    /** The answer is in the common form: what was asked, then a list of proposals. */
    fun parse(answer: String): List<String> = runCatching {
        val proposals = JSONArray(answer).getJSONArray(1)
        (0 until proposals.length()).mapNotNull { proposals.optString(it).trim().takeIf { words -> words.isNotEmpty() && words.length <= 100 } }.distinct().take(MOST)
    }.getOrDefault(emptyList())

    /** [done] is called on a thread of its own, and not at all where nothing came. */
    fun ask(address: String, done: (List<String>) -> Unit): Call {
        val call = Network.plain.newCall(Request.Builder().url(address).build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) = response.use {
                val found = runCatching { if (it.isSuccessful) parse(it.peekBody(100_000).string()) else emptyList() }.getOrDefault(emptyList())
                if (found.isNotEmpty()) done(found)
            }
        })
        return call
    }
}

package app.visor

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/** A small website on the phone itself, so the tests need nobody else's. It remembers what it was asked for. */
class Website(private val answer: (path: String) -> Answer?) {
    class Answer(val type: String, val body: ByteArray, val cookie: String = "")
    class Question(val path: String, val headers: Map<String, String>)

    val asked = ConcurrentLinkedQueue<Question>()
    private val door = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val address = "http://127.0.0.1:${door.localPort}"

    init { thread(isDaemon = true) { while (true) { val visitor = door.accept(); thread(isDaemon = true) { runCatching { visitor.use(::serve) } } } } }

    private fun serve(visitor: Socket) {
        val input = visitor.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val output = visitor.getOutputStream()
        while (true) {
            val path = input.readLine()?.split(' ')?.getOrNull(1) ?: return
            val headers = generateSequence { input.readLine()?.ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            asked += Question(path, headers)
            val answer = answer(path.substringBefore('?'))
            val whole = answer?.body ?: ByteArray(0)
            val part = Regex("""bytes=(\d+)-(\d*)""").find(headers["range"].orEmpty())?.takeIf { answer != null }
            val from = part?.groupValues?.get(1)?.toInt() ?: 0
            val to = minOf(part?.groupValues?.get(2)?.toIntOrNull() ?: whole.lastIndex, whole.lastIndex)
            val head = buildString {
                append(if (answer == null) "HTTP/1.1 404 Not Found\r\n" else if (part != null) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$to/${whole.size}\r\n" else "HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${answer?.type ?: "text/plain"}\r\nContent-Length: ${to - from + 1}\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\n")
                if (answer?.cookie?.isNotEmpty() == true) append("Set-Cookie: ${answer.cookie}\r\n")
                append("\r\n")
            }
            output.write(head.toByteArray())
            output.write(whole, from, to - from + 1)
            output.flush()
        }
    }
}

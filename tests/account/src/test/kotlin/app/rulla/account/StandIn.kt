package app.rulla.account

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.URLDecoder

class Seen(val method: String, val path: String, val query: Map<String, String>, val auth: String?, val body: String)

class Reply(val body: String, val status: Int = 200, val waitMs: Long = 0)

/** A stand-in for YouTube and Google. Each path has a queue of answers; the last one stays. */
class StandIn : AutoCloseable {
    val seen = mutableListOf<Seen>()
    private val replies = mutableMapOf<String, ArrayDeque<Reply>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val query = exchange.requestURI.rawQuery?.split('&')?.associate {
                val (key, value) = it.split('=', limit = 2)
                key to URLDecoder.decode(value, "UTF-8")
            }.orEmpty()
            val request = Seen(
                exchange.requestMethod, exchange.requestURI.path, query,
                exchange.requestHeaders.getFirst("Authorization"),
                exchange.requestBody.readBytes().decodeToString(),
            )
            val reply = synchronized(seen) {
                seen += request
                replies[request.path]?.let { if (it.size > 1) it.removeFirst() else it.first() } ?: Reply("{}", 404)
            }
            Thread.sleep(reply.waitMs)
            val bytes = reply.body.toByteArray()
            exchange.sendResponseHeaders(reply.status, bytes.size.toLong().takeIf { it > 0 } ?: -1)
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"
    val endpoints = Endpoints(youtube = url, revoke = "$url/revoke")
    val http = OkHttpClient()

    fun on(path: String, vararg answers: Reply) {
        replies[path] = ArrayDeque(answers.toList())
    }

    fun on(path: String, body: String) = on(path, Reply(body))

    fun requests(path: String) = synchronized(seen) { seen.filter { it.path == path } }

    fun televisionPage() {
        on("/tv", """<html><script id="base-js" src="/script.js"></script></html>""")
        on("/script.js", """var a={clientId:"invented-1.apps.googleusercontent.com",Xy:"inventedsecret"};""")
    }

    override fun close() = server.stop(0)
}

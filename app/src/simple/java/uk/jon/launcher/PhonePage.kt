package uk.jon.launcher

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * A tiny web page for typing the TV's code on a phone, because the TV's own code screen covers this one.
 * Only there while Live TV is being set up, and only on the home network. Plain JVM code, no Android.
 *
 * [page] gives the page's contents; [start] and [code] are its two buttons.
 */
class PhonePage(private val page: () -> Content, private val start: () -> Unit, private val code: (String) -> Unit) {

    /** [waiting] pages look again by themselves every second. */
    data class Content(val title: String, val text: String, val button: String? = null, val askCode: Boolean = false, val waiting: Boolean = false)

    @Volatile private var server: ServerSocket? = null

    /** Starts it and returns its port, or null if it couldn't. */
    fun open(): Int? {
        val socket = (8080..8089).firstNotNullOfOrNull { port -> runCatching { ServerSocket(port, 8) }.getOrNull() } ?: return null
        server = socket
        thread(name = "phone-page", isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                thread(name = "phone-page-visit", isDaemon = true) { client.use { runCatching { answer(it) } } }
            }
        }
        return socket.localPort
    }

    fun close() {
        runCatching { server?.close() }
        server = null
    }

    private fun answer(client: Socket) {
        client.soTimeout = 5_000
        val input = client.getInputStream().buffered()
        val request = line(input).split(' ')
        var length = 0
        while (true) {
            val header = line(input)
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val path = request.getOrElse(1) { "/" }.substringBefore('?')
        if (request[0] == "POST") {
            val body = ByteArray(length.coerceIn(0, 200)).also { var n = 0; while (n < it.size) { val r = input.read(it, n, it.size - n); if (r < 0) break; n += r } }
            when (path) {
                "/start" -> start()
                "/code" -> code(URLDecoder.decode(String(body).substringAfter("code=", ""), "UTF-8").filter { it.isLetterOrDigit() }.take(6))
            }
            Thread.sleep(400)   // usually long enough for the next page to be the right one
            reply(client, "303 See Other", "Location: /\r\n", "")
        } else if (path == "/") {
            reply(client, "200 OK", "", html(page()))
        } else {
            reply(client, "404 Not Found", "", "")
        }
    }

    private fun line(input: InputStream): String {
        val text = StringBuilder()
        while (text.length < 4_000) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) text.append(c.toChar())
        }
        return text.toString()
    }

    private fun reply(client: Socket, status: String, headers: String, body: String) {
        val bytes = body.toByteArray()
        client.getOutputStream().run {
            write("HTTP/1.1 $status\r\n${headers}Content-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    private fun html(c: Content) = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Live TV</title>
<meta name="viewport" content="width=device-width,initial-scale=1">${if (c.waiting) "<meta http-equiv=\"refresh\" content=\"1\">" else ""}
<style>body{font:20px/1.45 system-ui,sans-serif;background:#0b0e14;color:#fff;margin:0;padding:32px 24px}h1{font-size:28px;margin:0 0 12px}p{color:#d5dae3}
input{font:600 36px ui-monospace,monospace;letter-spacing:.2em;width:100%;box-sizing:border-box;padding:14px;border-radius:12px;border:2px solid #8a94a6;background:#161b24;color:#fff;text-transform:uppercase}
button{font:600 22px system-ui,sans-serif;width:100%;margin-top:18px;padding:16px;border:0;border-radius:12px;background:#2f7de1;color:#fff}</style></head><body>
<h1>${safe(c.title)}</h1><p>${safe(c.text)}</p>${
        if (c.askCode) "<form method=\"post\" action=\"/code\"><input name=\"code\" aria-label=\"Code\" maxlength=\"6\" autocomplete=\"off\" autocapitalize=\"characters\" autocorrect=\"off\" spellcheck=\"false\" autofocus required><button>Send code</button></form>"
        else if (c.button != null) "<form method=\"post\" action=\"/start\"><button>${safe(c.button)}</button></form>" else ""
    }</body></html>"""

    private fun safe(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        fun address(ip: InetAddress, port: Int) = "http://${ip.hostAddress}:$port"
    }
}

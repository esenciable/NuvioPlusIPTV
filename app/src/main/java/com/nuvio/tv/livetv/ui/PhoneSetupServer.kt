package com.nuvio.tv.livetv.ui

import fi.iki.elonen.NanoHTTPD
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** What was typed on the phone: an M3U address, or an Xtream Codes login. */
internal data class PhonePlaylist(
    val name: String,
    val url: String,
    val server: String,
    val username: String,
    val password: String,
    /** An XMLTV guide address, if they gave one (optional either way). */
    val epgUrl: String = ""
) {
    val isXtream: Boolean get() = server.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    val isComplete: Boolean get() = isXtream || url.isNotBlank()
}

/**
 * A page on your home network for typing a playlist login on your phone. It runs only while the
 * QR code is on screen, answers only at the secret address in that code, and takes one login.
 */
internal class PhoneSetupServer(
    /** True: the page asks only for a TV guide address (Add Guide From Phone). */
    private val epgOnly: Boolean = false,
    private val onPlaylist: (PhonePlaylist) -> Unit
) : NanoHTTPD(0) {

    val path: String = "/" + UUID.randomUUID().toString().replace("-", "").take(16)
    private val used = AtomicBoolean(false)

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != path) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        if (used.get()) return page("<h1>Already sent</h1><p>Look at your TV.</p>")
        if (session.method != Method.POST) return page(form(""))
        runCatching { session.parseBody(HashMap()) }.onFailure { return page(form("That didn't arrive. Try again.")) }
        fun field(key: String) = session.parameters[key]?.firstOrNull().orEmpty().trim()
        val playlist = PhonePlaylist(field("name"), field("url"), field("server"), field("username"), field("password"), field("epg"))
        if (epgOnly) {
            if (!playlist.epgUrl.startsWith("http", ignoreCase = true)) return page(form("Paste the guide address, starting with http."))
        } else if (!playlist.isComplete) return page(form("Fill in the server, username and password, or a playlist address."))
        if (used.compareAndSet(false, true)) onPlaylist(playlist)
        return page("<h1>Sent to your TV</h1><p>You can close this page.</p>")
    }

    private fun page(body: String): Response = newFixedLengthResponse(
        Response.Status.OK,
        "text/html; charset=utf-8",
        "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'><title>Add playlist</title>" +
            "<style>body{background:#0d0d0d;color:#f5f5f5;font-family:sans-serif;margin:0 auto;padding:20px;max-width:420px}" +
            "input,button{box-sizing:border-box;width:100%;font-size:17px;padding:12px;margin:6px 0;border-radius:8px;border:0}" +
            "button{font-weight:bold}</style></head><body>" + body + "</body></html>"
    )

    private fun input(name: String, hint: String, type: String = "text") =
        "<input name='$name' type='$type' placeholder='$hint' autocapitalize='off' autocorrect='off'>"

    private fun form(problem: String): String = if (epgOnly) epgForm(problem) else playlistForm(problem)

    private fun epgForm(problem: String): String =
        "<h1>Add a TV guide</h1>" + (if (problem.isEmpty()) "" else "<p>$problem</p>") +
            "<form method='post' accept-charset='utf-8'>" + input("name", "Name (optional)") +
            input("epg", "XMLTV address, e.g. https://…/guide.xml.gz") +
            "<button type='submit'>Send to TV</button></form>"

    private fun playlistForm(problem: String): String =
        "<h1>Add your playlist</h1>" + (if (problem.isEmpty()) "" else "<p>$problem</p>") +
            "<form method='post' accept-charset='utf-8'>" + input("name", "Name (optional)") +
            "<h3>Xtream Codes login</h3>" + input("server", "Server, e.g. http://host:port") +
            input("username", "Username") + input("password", "Password", "password") +
            "<h3>Or a playlist address</h3>" + input("url", "M3U address") +
            "<h3>TV guide (optional)</h3>" + input("epg", "XMLTV address, e.g. http://…/epg.xml.gz") +
            "<button type='submit'>Send to TV</button></form>"
}

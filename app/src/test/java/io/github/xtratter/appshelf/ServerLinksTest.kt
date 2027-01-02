package io.github.xtratter.appshelf

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** The shared links.json on a WebDAV server: not to overwrite what another phone has written since it was read. */
class ServerLinksTest {
    /** One file on a small server; [tag] makes its ETag. */
    private class Server(val tag: (Int) -> String? = { "\"v$it\"" }, val understands: Boolean = true) {
        @Volatile var text: String? = null; @Volatile var version = 0
        /** The server itself says that the file has changed, whatever the condition is. */
        @Volatile var broken = false
        val conditions = CopyOnWriteArrayList<String>()
        private val socket = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${socket.localPort}/dav"
        fun write(t: String) { text = t; version++ }
        fun close() = socket.close()

        init {
            Thread {
                while (true) {
                    val s = runCatching { socket.accept() }.getOrNull() ?: break
                    s.use {
                        val inp = it.getInputStream()
                        fun line(): String { val b = StringBuilder(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) return b.toString().trim(); b.append(c.toChar()) } }
                        val method = line().substringBefore(' ')
                        val head = generateSequence { line().ifEmpty { null } }.associate { h -> h.substringBefore(':').lowercase() to h.substringAfter(':').trim() }
                        val body = ByteArray(head["content-length"]?.toInt() ?: 0).also { b -> var n = 0; while (n < b.size) n += inp.read(b, n, b.size - n) }
                        fun reply(status: String, out: String = "", etag: String? = null) = it.getOutputStream().write(
                            ("HTTP/1.1 $status\r\n" + (if (etag != null) "ETag: $etag\r\n" else "") + "Content-Length: ${out.toByteArray().size}\r\n\r\n$out").toByteArray())
                        val now = text?.let { tag(version) }
                        if (method == "GET") { if (text == null) reply("404 Not Found") else reply("200 OK", text!!, now) }
                        else {
                            val match = head["if-match"]; val none = head["if-none-match"]
                            conditions += match ?: none?.let { "none $it" } ?: "-"
                            val fits = (match == null || match == now) && (none == null || text == null)
                            if (understands && !fits || broken && (match ?: none) != null) reply("412 Precondition Failed") else { write(body.toString(Charsets.UTF_8)); reply("201 Created") }
                        }
                    }
                }
            }.apply { isDaemon = true }.start()
        }
    }

    private val servers = ArrayList<Server>()
    private fun server(tag: (Int) -> String? = { "\"v$it\"" }, understands: Boolean = true) = Server(tag, understands).also { servers += it }
    private fun links(s: Server) = ServerLinks({ WebDav(s.url, "", "") }, "links.json")
    @After fun close() = servers.forEach { it.close() }

    @Test fun onlyTheFileThatWasReadIsReplaced() {
        val s = server(); val a = links(s); val b = links(s)
        assertEquals("", a.links()); assertEquals("", b.links())
        b.saveLinks("of b")
        assertThrows("a new file of another phone", Changed::class.java) { a.saveLinks("of a") }
        assertEquals("of b", s.text); assertEquals("of b", a.links())
        b.links(); b.saveLinks("b again")
        assertThrows("a newer one", Changed::class.java) { a.saveLinks("a and b") }
        assertEquals("b again", a.links()); a.saveLinks("a and b again")
        assertEquals("a and b again", s.text)
        assertEquals(listOf("none *", "none *", "\"v1\"", "\"v1\"", "\"v2\""), s.conditions)
    }

    @Test fun aServerWithoutUsableTagsWorksAsBefore() {
        for (tag in listOf<(Int) -> String?>({ null }, { "W/\"v$it\"" })) {
            val s = server(tag).apply { write("old") }; val a = links(s)
            a.links(); a.saveLinks("new")
            assertEquals("new", s.text); assertEquals(listOf("-"), s.conditions)
        }
        val s = server(understands = false).apply { write("old") }; val a = links(s)
        a.links(); s.write("meanwhile"); a.saveLinks("new")
        assertEquals("it does not look at the condition", "new", s.text)
    }

    @Test fun aServerThatAlwaysRefusesDoesNotStopTheSync() {
        val s = server().apply { write(Links.writeMine(emptyMap(), Reviews.setNote(ReviewBook(), "x", "there", 5))); broken = true }
        val phone = object : LinkSync.Phone {
            var book = Reviews.setNote(ReviewBook(), "y", "here", 5)
            override fun links() = emptyMap<String, LinkEntry>()
            override fun reviews() = book
            override fun import(links: Map<String, LinkEntry>, reviews: ReviewBook): Boolean { book = Reviews.merge(book, reviews); return true }
        }
        val place = links(s)
        assertEquals(LinkSync.State.Shared, LinkSync.run(phone, listOf(place)).states[place])
        assertTrue(listOf("there", "here").all { it in s.text!! })
        assertEquals(listOf("\"v1\"", "-"), s.conditions)
    }
}

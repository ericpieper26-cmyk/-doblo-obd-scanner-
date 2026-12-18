package de.dobloobd.core

import de.dobloobd.core.transport.TcpTransport
import de.dobloobd.core.transport.TransportException
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TcpTransportTest {

    @Test
    fun `reads until prompt and times out without prompt`() = runBlocking {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                server.accept().use { s ->
                    val inp = s.getInputStream().bufferedReader()
                    val out = s.getOutputStream()
                    val buf = StringBuilder()
                    while (true) {
                        val c = inp.read()
                        if (c == -1) break
                        if (c.toChar() == '\r') {
                            val cmd = buf.toString(); buf.clear()
                            when (cmd) {
                                "ATI" -> out.write("ELM327 v1.5\r\r>".toByteArray())
                                "HANG" -> out.write("partial".toByteArray())
                            }
                            out.flush()
                        } else buf.append(c.toChar())
                    }
                }
            }
            val t = TcpTransport("127.0.0.1", server.localPort)
            t.open()
            assertEquals("ELM327 v1.5\r\r", t.send("ATI", 2_000))
            assertFailsWith<TransportException> { t.send("HANG", 300) }
            t.close()
        }
    }
}

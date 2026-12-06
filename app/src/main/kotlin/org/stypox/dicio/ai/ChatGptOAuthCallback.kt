package org.stypox.dicio.ai

import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Receives a single initial or returning authorization callback. Run await() on an IO thread. */
class ChatGptOAuthCallback : Closeable {
    private val server = ServerSocket().apply {
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 8)
    }
    val port: Int get() = server.localPort

    // Not a data class: authorization codes must never appear in logs.
    class Result internal constructor(val code: String, val clientId: String)
    class AuthorizationDenied : Exception("Logowanie anulowane lub odrzucone")

    fun await(attempt: ChatGptOAuthRequest.Attempt): Result {
        require(attempt.redirectUri == "http://127.0.0.1:$port${ChatGptOAuthRequest.CALLBACK_PATH}")
        return await(attempt.state, attempt.expectedClientId)
    }

    private fun await(expectedState: String, expectedClientId: String?): Result {
        require(expectedState.isNotBlank())
        require(expectedClientId == null ||
            (expectedClientId.isNotBlank() && expectedClientId != "dynamic_agent_client"))
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5)
        try {
            while (System.nanoTime() < deadline) {
                server.soTimeout = remainingMillis(deadline)
                val connection = server.accept()
                connection.use { socket ->
                    val params = try {
                        readCallback(socket, deadline)
                    } catch (_: IllegalArgumentException) {
                        null
                    } catch (_: java.io.IOException) {
                        null
                    }
                    if (params == null || !MessageDigest.isEqual(
                            expectedState.toByteArray(Charsets.UTF_8),
                            params["state"].orEmpty().toByteArray(Charsets.UTF_8)
                        )) {
                        respond(socket, false, "Nieprawidlowe zadanie.")
                    } else if (params.containsKey("error")) {
                        respond(socket, true, "Logowanie nie zostalo zakonczone. Wroc do JARVIS.")
                        throw AuthorizationDenied()
                    } else {
                        val code = params["code"]
                        val returnedClient = params["client_id"]
                        val client = returnedClient ?: expectedClientId
                        if (expectedClientId != null && returnedClient != null &&
                            returnedClient != expectedClientId) {
                            respond(socket, false, "Niezgodna rejestracja. Wroc do JARVIS.")
                            throw java.io.IOException("Niezgodny identyfikator klienta OAuth.")
                        }
                        if (code.isNullOrBlank() || client.isNullOrBlank() ||
                            client == "dynamic_agent_client") {
                            respond(socket, false, "Niekompletna odpowiedz autoryzacji.")
                            throw java.io.IOException("Niekompletna odpowiedz autoryzacji.")
                        }
                        respond(socket, true, "Odebrano odpowiedz. Wroc do JARVIS.")
                        return Result(code, client)
                    }
                }
            }
            throw SocketTimeoutException("Uplynal czas logowania")
        } finally {
            close()
        }
    }

    private fun remainingMillis(deadline: Long): Int =
        TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            .coerceIn(1, Int.MAX_VALUE.toLong()).toInt()

    private fun readCallback(socket: Socket, deadline: Long): Map<String, String>? {
        val input = socket.getInputStream()
        val limit = minOf(deadline, System.nanoTime() + TimeUnit.SECONDS.toNanos(5))
        val request = readLine(socket, input, limit, 8192).split(' ')
        if (request.size != 3 || request[0] != "GET" ||
            request[2] !in listOf("HTTP/1.1", "HTTP/1.0")) return null
        val uri = URI.create(request[1])
        if (uri.isAbsolute || uri.rawAuthority != null || uri.rawFragment != null ||
            uri.rawPath != ChatGptOAuthRequest.CALLBACK_PATH) return null
        // Read a bounded number of headers and check the loopback destination.
        var host: String? = null
        var total = 0
        while (true) {
            val line = readLine(socket, input, limit, 4096)
            if (line.isEmpty()) break
            total += line.length
            require(total <= 16384)
            val index = line.indexOf(':')
            require(index > 0)
            if (line.substring(0, index).equals("Host", ignoreCase = true)) {
                require(host == null)
                host = line.substring(index + 1).trim()
            }
        }
        if (host != "127.0.0.1:$port") return null
        val query = uri.rawQuery ?: return null
        val params = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            val parts = pair.split('=', limit = 2)
            require(parts.size == 2)
            val key = URLDecoder.decode(parts[0], "UTF-8")
            val value = URLDecoder.decode(parts[1], "UTF-8")
            require(!params.containsKey(key))
            params[key] = value
        }
        return params
    }

    private fun readLine(socket: Socket, input: InputStream, deadline: Long, max: Int): String {
        val out = StringBuilder()
        while (out.length < max) {
            if (System.nanoTime() >= deadline) throw SocketTimeoutException()
            socket.soTimeout = remainingMillis(deadline)
            val b = input.read()
            if (b == -1) throw java.io.EOFException()
            if (b == 10) return out.toString().removeSuffix("\r")
            require(b in 32..126 || b == 13 || b == 9)
            out.append(b.toChar())
        }
        throw IllegalArgumentException("Request too long")
    }

    private fun respond(socket: Socket, ok: Boolean, message: String) {
        try {
            val body = message.toByteArray(Charsets.UTF_8)
            val status = if (ok) "200 OK" else "400 Bad Request"
            val header = "HTTP/1.1 $status\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
                "X-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(header.toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
        } catch (_: java.io.IOException) {
            // Browser closure does not invalidate an otherwise valid callback.
        }
    }

    override fun close() { server.close() }
}


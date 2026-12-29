package tech.xvanturing.freeproxy.vpn.proxy

import android.util.Base64
import android.util.Log
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyType
import tech.xvanturing.freeproxy.vpn.VpnStateHolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loopback HTTP proxy server (`127.0.0.1:<port>`) used exclusively by WebView's
 * [androidx.webkit.ProxyController].
 *
 * Forwards both HTTPS (`CONNECT`) and plain HTTP requests to the configured upstream
 * HTTP or SOCKS5 proxy (with full username/password auth support), while keeping every
 * other part of the app (Firebase, Hot-Reader, OkHttp, etc.) completely off the proxy.
 */
class LocalBrowserProxyServer(
    private val profile: ProxyProfile,
    private val upstreamAddress: InetSocketAddress,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    val localPort: Int
        get() = serverSocket?.localPort ?: -1

    @Throws(IOException::class)
    fun start(): Int {
        if (running.get()) return localPort
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        running.set(true)
        val pool = Executors.newCachedThreadPool()
        executor = pool
        pool.execute { acceptLoop(ss, pool) }
        Log.i(TAG, "Started browser-only local proxy on 127.0.0.1:${ss.localPort} -> ${profile.summary}")
        return ss.localPort
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
        Log.i(TAG, "Stopped browser-only local proxy")
    }

    private fun acceptLoop(ss: ServerSocket, pool: ExecutorService) {
        while (running.get()) {
            val client = try {
                ss.accept()
            } catch (_: IOException) {
                break
            }
            pool.execute { handleClient(client) }
        }
    }

    private fun handleClient(client: Socket) {
        VpnStateHolder.sessionCounter.incrementAndGet()
        var upstream: Socket? = null
        try {
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            client.tcpNoDelay = true
            val clientIn = client.getInputStream()
            val clientOut = client.getOutputStream()

            val requestLine = readAsciiLine(clientIn) ?: return
            if (requestLine.isEmpty()) return

            val headers = mutableListOf<String>()
            while (true) {
                val line = readAsciiLine(clientIn) ?: return
                if (line.isEmpty()) break
                headers += line
            }

            val parts = requestLine.split(" ")
            if (parts.size < 3) {
                sendSimpleError(clientOut, 400, "Bad Request")
                return
            }
            val method = parts[0]
            val target = parts[1]
            val httpVersion = parts[2]

            if (method.equals("CONNECT", ignoreCase = true)) {
                val (destHost, destPort) = parseHostPort(target, 443)
                upstream = connectUpstreamTcp(destHost, destPort)
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                clientOut.flush()
                client.soTimeout = 0
                upstream.soTimeout = 0
                relayBidirectional(client, upstream)
            } else {
                handlePlainHttp(client, clientIn, clientOut, method, target, httpVersion, headers) { sock ->
                    upstream = sock
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "Browser proxy client closed: ${e.message}")
            runCatching {
                sendSimpleError(client.getOutputStream(), 502, "Bad Gateway")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Browser proxy error: ${e.message}")
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
            VpnStateHolder.sessionCounter.decrementAndGet()
        }
    }

    private fun handlePlainHttp(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        method: String,
        target: String,
        httpVersion: String,
        headers: List<String>,
        onUpstreamOpened: (Socket) -> Unit,
    ) {
        val uri = runCatching { URI(target) }.getOrNull()
        val hostHeader = headers.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            .orEmpty()

        val (destHost, destPort) = when {
            uri != null && !uri.host.isNullOrBlank() -> uri.host to (if (uri.port > 0) uri.port else 80)
            hostHeader.isNotBlank() -> parseHostPort(hostHeader, 80)
            else -> {
                sendSimpleError(clientOut, 400, "Bad Request")
                return
            }
        }

        val upstream: Socket = if (profile.type == ProxyType.HTTP) {
            val s = openUpstreamSocket()
            onUpstreamOpened(s)
            val reqSb = StringBuilder()
            val absoluteTarget = if (target.startsWith("http://", ignoreCase = true)) {
                target
            } else {
                "http://$destHost${if (destPort == 80) "" else ":$destPort"}${if (target.startsWith("/")) target else "/$target"}"
            }
            reqSb.append("$method $absoluteTarget $httpVersion\r\n")
            headers.forEach { h ->
                if (!h.startsWith("Proxy-Connection:", ignoreCase = true) &&
                    !h.startsWith("Connection:", ignoreCase = true) &&
                    !h.startsWith("Proxy-Authorization:", ignoreCase = true)
                ) {
                    reqSb.append(h).append("\r\n")
                }
            }
            basicAuthHeader()?.let { reqSb.append("Proxy-Authorization: ").append(it).append("\r\n") }
            reqSb.append("Connection: close\r\n\r\n")
            s.getOutputStream().write(reqSb.toString().toByteArray(Charsets.ISO_8859_1))
            s.getOutputStream().flush()
            s
        } else {
            val s = connectUpstreamTcp(destHost, destPort)
            onUpstreamOpened(s)
            val originPath = if (uri != null && uri.isAbsolute) {
                val rawPath = uri.rawPath.orEmpty().ifEmpty { "/" }
                val rawQuery = uri.rawQuery
                if (rawQuery.isNullOrEmpty()) rawPath else "$rawPath?$rawQuery"
            } else {
                if (target.startsWith("/")) target else "/$target"
            }
            val reqSb = StringBuilder()
            reqSb.append("$method $originPath $httpVersion\r\n")
            var hasHost = false
            headers.forEach { h ->
                if (h.startsWith("Host:", ignoreCase = true)) hasHost = true
                if (!h.startsWith("Proxy-Connection:", ignoreCase = true) &&
                    !h.startsWith("Connection:", ignoreCase = true) &&
                    !h.startsWith("Proxy-Authorization:", ignoreCase = true)
                ) {
                    reqSb.append(h).append("\r\n")
                }
            }
            if (!hasHost) {
                reqSb.append("Host: ").append(destHost)
                if (destPort != 80) reqSb.append(':').append(destPort)
                reqSb.append("\r\n")
            }
            reqSb.append("Connection: close\r\n\r\n")
            s.getOutputStream().write(reqSb.toString().toByteArray(Charsets.ISO_8859_1))
            s.getOutputStream().flush()
            s
        }

        // Forward any request body (Content-Length)
        val contentLength = headers.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            ?.toLongOrNull() ?: 0L
        if (contentLength > 0L) {
            copyFixedBytes(clientIn, upstream.getOutputStream(), contentLength, isUpload = true)
        }

        client.soTimeout = 0
        upstream.soTimeout = 0
        copyStream(upstream.getInputStream(), clientOut, isUpload = false)
    }

    private fun openUpstreamSocket(): Socket {
        val s = Socket()
        s.connect(upstreamAddress, CONNECT_TIMEOUT_MS)
        s.soTimeout = HANDSHAKE_TIMEOUT_MS
        s.tcpNoDelay = true
        return s
    }

    private fun connectUpstreamTcp(destHost: String, destPort: Int): Socket {
        val s = openUpstreamSocket()
        try {
            when (profile.type) {
                ProxyType.SOCKS5 -> socks5ConnectDomain(s, destHost, destPort)
                ProxyType.HTTP -> httpConnectDomain(s, destHost, destPort)
            }
            return s
        } catch (t: Throwable) {
            runCatching { s.close() }
            throw t
        }
    }

    private fun socks5ConnectDomain(socket: Socket, destHost: String, destPort: Int) {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()

        val methods = if (profile.requiresAuth) {
            byteArrayOf(SOCKS_VERSION.toByte(), 2, METHOD_NO_AUTH.toByte(), METHOD_USER_PASS.toByte())
        } else {
            byteArrayOf(SOCKS_VERSION.toByte(), 1, METHOD_NO_AUTH.toByte())
        }
        output.write(methods)
        output.flush()

        val greeting = readExactly(input, 2)
        if (greeting[0].toInt() and 0xFF != SOCKS_VERSION) {
            throw IOException("Invalid SOCKS5 response")
        }
        when (greeting[1].toInt() and 0xFF) {
            METHOD_NO_AUTH -> Unit
            METHOD_USER_PASS -> {
                val u = profile.username.toByteArray(Charsets.UTF_8)
                val p = profile.password.toByteArray(Charsets.UTF_8)
                if (u.size > 255 || p.size > 255) throw IOException("SOCKS5 credentials too long")
                val auth = ByteArrayOutputStream().apply {
                    write(0x01)
                    write(u.size)
                    write(u)
                    write(p.size)
                    write(p)
                }
                output.write(auth.toByteArray())
                output.flush()
                val reply = readExactly(input, 2)
                if (reply[1].toInt() != 0) throw IOException("SOCKS5 authentication failed")
            }
            else -> throw IOException("SOCKS5 auth method rejected")
        }

        val hostBytes = destHost.toByteArray(Charsets.UTF_8)
        if (hostBytes.size > 255) throw IOException("Domain name too long")
        val req = ByteArrayOutputStream().apply {
            write(SOCKS_VERSION)
            write(CMD_CONNECT)
            write(0x00)
            write(ATYP_DOMAIN)
            write(hostBytes.size)
            write(hostBytes)
            write((destPort shr 8) and 0xFF)
            write(destPort and 0xFF)
        }
        output.write(req.toByteArray())
        output.flush()

        val header = readExactly(input, 4)
        if (header[1].toInt() and 0xFF != 0) {
            throw IOException("SOCKS5 CONNECT failed (code=${header[1].toInt() and 0xFF})")
        }
        when (header[3].toInt() and 0xFF) {
            ATYP_IPV4 -> readExactly(input, 4)
            ATYP_IPV6 -> readExactly(input, 16)
            ATYP_DOMAIN -> {
                val len = readExactly(input, 1)[0].toInt() and 0xFF
                readExactly(input, len)
            }
            else -> throw IOException("Unknown SOCKS5 ATYP")
        }
        readExactly(input, 2)
    }

    private fun httpConnectDomain(socket: Socket, destHost: String, destPort: Int) {
        val target = if (destHost.contains(":")) "[$destHost]:$destPort" else "$destHost:$destPort"
        val req = buildString {
            append("CONNECT ").append(target).append(" HTTP/1.1\r\n")
            append("Host: ").append(target).append("\r\n")
            basicAuthHeader()?.let { append("Proxy-Authorization: ").append(it).append("\r\n") }
            append("Proxy-Connection: Keep-Alive\r\n\r\n")
        }
        socket.getOutputStream().apply {
            write(req.toByteArray(Charsets.ISO_8859_1))
            flush()
        }
        val input = socket.getInputStream()
        val statusLine = readAsciiLine(input) ?: throw IOException("Upstream proxy closed connection")
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
        }
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: throw IOException("Invalid proxy status: $statusLine")
        if (code !in 200..299) {
            throw IOException("Proxy CONNECT failed: $statusLine")
        }
    }

    private fun basicAuthHeader(): String? {
        if (!profile.requiresAuth) return null
        val encoded = Base64.encodeToString(
            "${profile.username}:${profile.password}".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP,
        )
        return "Basic $encoded"
    }

    private fun relayBidirectional(a: Socket, b: Socket) {
        val pool = executor ?: return
        val f1 = pool.submit {
            runCatching { copyStream(a.getInputStream(), b.getOutputStream(), isUpload = true) }
            runCatching { b.shutdownOutput() }
        }
        val f2 = pool.submit {
            runCatching { copyStream(b.getInputStream(), a.getOutputStream(), isUpload = false) }
            runCatching { a.shutdownOutput() }
        }
        runCatching { f1.get() }
        runCatching { f2.get() }
    }

    private fun copyStream(input: InputStream, output: OutputStream, isUpload: Boolean) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
            if (isUpload) {
                VpnStateHolder.uploadCounter.addAndGet(n.toLong())
            } else {
                VpnStateHolder.downloadCounter.addAndGet(n.toLong())
            }
        }
    }

    private fun copyFixedBytes(input: InputStream, output: OutputStream, total: Long, isUpload: Boolean) {
        var remaining = total
        val buf = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val maxRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, maxRead)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
            remaining -= n
            if (isUpload) VpnStateHolder.uploadCounter.addAndGet(n.toLong())
            else VpnStateHolder.downloadCounter.addAndGet(n.toLong())
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (sb.isEmpty()) null else sb.toString()
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_HEADER_LINE) throw IOException("Header line too long")
        }
        return sb.toString()
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n < 0) throw IOException("Unexpected EOF from proxy")
            offset += n
        }
        return out
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = authority.trim()
        if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 0) {
                val host = trimmed.substring(1, endBracket)
                val port = trimmed.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colon = trimmed.lastIndexOf(':')
        if (colon > 0) {
            val port = trimmed.substring(colon + 1).toIntOrNull()
            if (port != null) {
                return trimmed.substring(0, colon) to port
            }
        }
        return trimmed to defaultPort
    }

    private fun sendSimpleError(output: OutputStream, code: Int, reason: String) {
        val body = "$code $reason\r\n"
        val resp = "HTTP/1.1 $code $reason\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
        output.write(resp.toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private companion object {
        const val TAG = "BrowserOnlyProxy"
        const val SOCKS_VERSION = 0x05
        const val CMD_CONNECT = 0x01
        const val ATYP_IPV4 = 0x01
        const val ATYP_DOMAIN = 0x03
        const val ATYP_IPV6 = 0x04
        const val METHOD_NO_AUTH = 0x00
        const val METHOD_USER_PASS = 0x02
        const val CONNECT_TIMEOUT_MS = 10_000
        const val HANDSHAKE_TIMEOUT_MS = 15_000
        const val MAX_HEADER_LINE = 16_384
    }
}

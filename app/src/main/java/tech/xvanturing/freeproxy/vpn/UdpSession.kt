package tech.xvanturing.freeproxy.vpn

import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import tech.xvanturing.freeproxy.data.model.DnsMode
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.vpn.dns.DnsBlocker
import tech.xvanturing.freeproxy.vpn.log.TunnelLog
import tech.xvanturing.freeproxy.vpn.net.DnsMessage
import tech.xvanturing.freeproxy.vpn.net.DnsResponse
import tech.xvanturing.freeproxy.vpn.net.HostRegistry
import tech.xvanturing.freeproxy.vpn.net.PacketBuilder
import tech.xvanturing.freeproxy.vpn.net.SessionKey
import tech.xvanturing.freeproxy.vpn.net.toInetAddress
import tech.xvanturing.freeproxy.vpn.proxy.ProxyClient
import tech.xvanturing.freeproxy.vpn.proxy.SocketProtector
import tech.xvanturing.freeproxy.vpn.proxy.readExactly
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles DNS queries arriving over UDP port 53 on the TUN interface.
 *
 * Non-DNS UDP traffic is never forwarded (dropped immediately so apps fall back to TCP).
 * DNS queries are resolved either over TCP through the proxy (RFC 7766) or directly
 * when [DnsMode.DIRECT] is selected.
 */
class UdpSession(
    val key: SessionKey,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val proxyClient: ProxyClient,
    private val profile: ProxyProfile,
    private val protector: SocketProtector,
    private val tun: TunWriter,
    private val appResolver: AppResolver?,
    private val dnsBlocker: DnsBlocker?,
    private val onFinished: (SessionKey) -> Unit,
) {

    private val closed = AtomicBoolean(false)
    private val isDns = key.destPort == DNS_PORT

    private var packageResolved = false
    private var cachedPackage: String? = null

    @Volatile
    var lastActivity: Long = SystemClock.elapsedRealtime()
        private set

    val idleTimeoutMs: Long get() = DNS_IDLE_MS

    /** Handles a DNS payload received from TUN; drops any non-DNS packet. */
    fun send(payload: ByteArray) {
        lastActivity = SystemClock.elapsedRealtime()
        if (!isDns) {
            finish()
            return
        }
        logDnsQuery(payload)
        if (dnsBlocker != null && tryBlockDns(payload)) return
        when (profile.dnsMode) {
            DnsMode.DIRECT -> sendDnsDirect(payload)
            DnsMode.PROXY -> sendDnsOverTcp(payload)
        }
    }

    // -------------------------------------------------------- DNS / TCP

    /**
     * Resolves a DNS query over TCP through the proxy using a 2-byte length prefix (RFC 7766).
     */
    private fun sendDnsOverTcp(payload: ByteArray) {
        scope.launch(ioDispatcher) {
            try {
                proxyClient.connectTcp(key.destIp.toInetAddress(), key.destPort).use { socket ->
                    socket.soTimeout = DNS_TIMEOUT_MS
                    socket.getOutputStream().apply {
                        write((payload.size ushr 8) and 0xFF)
                        write(payload.size and 0xFF)
                        write(payload)
                        flush()
                    }
                    VpnStateHolder.uploadCounter.addAndGet(payload.size.toLong())

                    val input = socket.getInputStream()
                    val header = input.readExactly(2)
                    val length = ((header[0].toInt() and 0xFF) shl 8) or (header[1].toInt() and 0xFF)
                    if (length in 1..MAX_DATAGRAM) {
                        val response = input.readExactly(length)
                        VpnStateHolder.downloadCounter.addAndGet(length.toLong())
                        writeBackToTun(response, 0, length)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "DNS over TCP failed $key: ${e.message}")
            } finally {
                finish()
            }
        }
    }

    /**
     * Direct DNS resolution using a protected socket bypassing the proxy.
     */
    private fun sendDnsDirect(payload: ByteArray) {
        scope.launch(ioDispatcher) {
            try {
                DatagramSocket().use { socket ->
                    if (!protector.protect(socket)) return@launch
                    socket.soTimeout = DNS_TIMEOUT_MS
                    socket.send(
                        DatagramPacket(
                            payload,
                            payload.size,
                            key.destIp.toInetAddress(),
                            key.destPort,
                        ),
                    )
                    VpnStateHolder.uploadCounter.addAndGet(payload.size.toLong())

                    val buffer = ByteArray(MAX_DATAGRAM)
                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    VpnStateHolder.downloadCounter.addAndGet(response.length.toLong())
                    writeBackToTun(buffer, 0, response.length)
                }
            } catch (e: Exception) {
                Log.d(TAG, "Direct DNS failed $key: ${e.message}")
            } finally {
                finish()
            }
        }
    }

    // ------------------------------------------------------------ Logging

    private fun tryBlockDns(payload: ByteArray): Boolean {
        val blocker = dnsBlocker ?: return false
        val question = DnsMessage.readQuestion(payload, 0, payload.size) ?: return false
        val packageName = resolvePackage()
        val ip = blocker.resolve(question, packageName) ?: return false
        val response = DnsResponse.buildBlockedResponse(payload, payload.size, ip) ?: return false
        writeBackToTun(response, 0, response.size)
        val rule = if (blocker.isAppBlocked(packageName)) "app" else "domain"
        TunnelLog.dns(
            "DNS ${question.typeName} ${question.name} → $ip (blocked by $rule)",
            packageName,
            question.name,
        )
        finish()
        return true
    }

    private fun logDnsQuery(payload: ByteArray) {
        val question = DnsMessage.readQuestion(payload, 0, payload.size) ?: return
        TunnelLog.dns(
            "DNS ${question.typeName} ${question.name}",
            resolvePackage(),
            question.name,
        )
    }

    private fun resolvePackage(): String? {
        if (!packageResolved) {
            cachedPackage = appResolver?.resolve(OsConstants.IPPROTO_UDP, key)
            packageResolved = true
        }
        return cachedPackage
    }

    private fun rememberDnsAnswers(payload: ByteArray, offset: Int, length: Int) {
        if (!isDns) return
        DnsMessage.readAnswers(payload, offset, length).forEach { (name, address) ->
            HostRegistry.remember(address, name)
        }
    }

    // ------------------------------------------------------------ Write back

    private fun writeBackToTun(payload: ByteArray, offset: Int, length: Int) {
        rememberDnsAnswers(payload, offset, length)
        val output = ByteArray(28 + length)
        val size = PacketBuilder.writeUdp(
            output = output,
            sourceIp = key.destIp,
            sourcePort = key.destPort,
            destIp = key.sourceIp,
            destPort = key.sourcePort,
            payload = payload,
            payloadOffset = offset,
            payloadLength = length,
        )
        tun.enqueue(output, size)
    }

    fun finish() {
        if (!closed.compareAndSet(false, true)) return
        onFinished(key)
    }

    private companion object {
        const val TAG = "UdpSession"
        const val DNS_PORT = 53
        const val DNS_TIMEOUT_MS = 10_000
        const val MAX_DATAGRAM = 65507
        const val DNS_IDLE_MS = 20_000L
    }
}

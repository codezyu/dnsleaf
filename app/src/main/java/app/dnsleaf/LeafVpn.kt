// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

// Adapted for Baleen: app rules, foreground VPN handover, logging and IPv6 bypass.
package app.dnsleaf

import com.ybblab.jiumi.dns.DnsPacket
import com.ybblab.jiumi.dns.DnsTcp
import android.app.*
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.OsConstants
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class LeafVpn : VpnService() {
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy { Store.get(this) }
    private val app get() = application as Baleen
    private var running = false
    private var generation = 0
    private var retryDelay = INITIAL_DELAY
    private var revoking = false
    private val retry = Runnable { resumeIfFree() }
    private val finishRevoke = Runnable {
        if (running && revoking) {
            if (otherVpnPresent()) pauseForOther() else closeVpn()
        }
    }
    private val other = mutableSetOf<Network>()
    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.ownerUid == android.os.Process.myUid()) return
            other.add(network)
            if (running && (revoking || tun == null)) pauseForOther()
        }

        override fun onLost(network: Network) {
            if (other.remove(network) && other.isEmpty() && running && tun == null && app.wanted) {
                scheduleRecovery(INITIAL_DELAY)
            }
        }
    }

    // VpnService.prepare can switch the prepared VPN. Check the network snapshot as
    // well as callbacks so process startup cannot race the initial VPN notification.
    @Suppress("DEPRECATION")
    private fun otherVpnPresent(): Boolean = other.isNotEmpty() || connectivity.allNetworks.any { network ->
        val caps = connectivity.getNetworkCapabilities(network)
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.ownerUid != android.os.Process.myUid()
    }

    private fun pauseForOther() {
        main.removeCallbacks(retry)
        main.removeCallbacks(finishRevoke)
        revoking = false
        app.wanted = true
        status(PAUSED)
    }

    private fun status(text: String) {
        state = text
        store.onChange?.invoke()
        if (running) startForeground(7, notification(text))
    }

    private fun notification(text: String): Notification {
        val intent = PendingIntent.getActivity(this, 0, Intent(this, Main::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "vpn").setSmallIcon(R.drawable.whale_mask)
            .setContentTitle(getString(R.string.app_name) + " · $text").setContentIntent(intent).setOngoing(true)
            .setContentText(if (text == ON) "仅接管系统 DNS 查询" else "点按查看防护状态").build()
    }

    private fun scheduleRecovery(delay: Long) {
        if (!running || !app.wanted || revoking) return
        main.removeCallbacks(retry)
        status(RECOVERING)
        main.postDelayed(retry, delay)
    }

    private fun recoverAfterFailure() {
        shutdown()
        if (otherVpnPresent()) {
            pauseForOther()
        } else {
            scheduleRecovery(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
        }
    }

    private fun resumeIfFree() {
        if (!running || !app.wanted || revoking || tun != null) return
        if (otherVpnPresent()) { pauseForOther(); return }
        if (prepare(this) != null) { status(CONSENT); return }
        if (!establish()) { recoverAfterFailure(); return }
        status(ON)
    }

    private fun closeVpn() {
        running = false
        revoking = false
        app.wanted = false
        main.removeCallbacks(retry)
        main.removeCallbacks(finishRevoke)
        shutdown()
        status(OFF)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    @Volatile private var output: FileOutputStream? = null
    private var tcpEndpoint: DnsTcp? = null
    /**
     * One thread per query in flight. A page asks dozens of names at once, and each waits on the
     * network; with a queue in front, queries would wait on each other and apps would time out and
     * ask again. Only beyond [MAX_IN_FLIGHT] at once is a query dropped, which the asking app retries.
     */
    private val pool = ThreadPoolExecutor(4, MAX_IN_FLIGHT, 30, TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(),
        ThreadPoolExecutor.AbortPolicy())
    private var flusher: ScheduledExecutorService? = null
    private lateinit var connectivity: ConnectivityManager
    /** The networks the phone is on, apart from VPNs, with what the system says of each. */
    private val networks = java.util.concurrent.ConcurrentHashMap<Network, Pair<NetworkCapabilities?, LinkProperties?>>()
    private data class Upstream(val network: Network? = null, val servers: List<InetAddress> = emptyList())
    @Volatile private var upstream = Upstream()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            networks[network] = caps to (networks[network]?.second ?: connectivity.getLinkProperties(network)); choose()
        }
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            networks[network] = (networks[network]?.first ?: connectivity.getNetworkCapabilities(network)) to lp; choose()
        }
        override fun onLost(network: Network) { networks.remove(network); choose() }
    }

    /**
     * Queries go to the DNS servers of the network the phone would use: a validated Wi-Fi first,
     * then any validated network, then any.
     */
    private fun choose() {
        fun has(caps: NetworkCapabilities?, c: Int) = caps?.hasCapability(c) == true
        val best = networks.entries.sortedWith(compareByDescending<Map.Entry<Network, Pair<NetworkCapabilities?, LinkProperties?>>> {
            has(it.value.first, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.thenByDescending { it.value.first?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true })
            .firstOrNull { it.value.second?.dnsServers?.isNotEmpty() == true }
        upstream = Upstream(best?.key, best?.value?.second?.dnsServers.orEmpty().distinct().take(2))
        val strict = best?.value?.second?.privateDnsServerName != null
        if (strict != privateDns) { privateDns = strict; store.onChange?.invoke() }
    }

    override fun onCreate() {
        super.onCreate()
        connectivity = getSystemService(ConnectivityManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("vpn", "DNS 防护", NotificationManager.IMPORTANCE_LOW))
        connectivity.registerNetworkCallback(NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), watcher, main)
        connectivity.registerNetworkCallback(NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        app.starting = false
        val restore = intent == null || intent.action == RESTORE
        if (intent?.action == ACTION_STOP || (restore && !app.wanted && !revoking)) {
            closeVpn()
            return START_NOT_STICKY
        }
        if (restore && running) return START_STICKY
        running = true
        revoking = false
        main.removeCallbacks(finishRevoke)
        main.removeCallbacks(retry)
        if (!restore) app.wanted = true
        if (tun != null) status(ON)
        else if (restore) scheduleRecovery(INITIAL_DELAY)
        else {
            status("正在启动")
            resumeIfFree()
        }
        return START_STICKY
    }

    private fun establish(): Boolean {
        val fd = runCatching {
            Builder()
                .setMtu(MTU)
                .setSession(getString(R.string.app_name) + " DNS")
                .addAddress(VPN_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
                .addRoute(DNS_ADDRESS, 32)
                .addDisallowedApplication(packageName)
                .allowFamily(OsConstants.AF_INET6)
                .setBlocking(true)
                .setMetered(false)
                .establish()
        }.getOrNull() ?: return false
        tun = fd
        output = FileOutputStream(fd.fileDescriptor)
        val input = FileInputStream(fd.fileDescriptor)
        val epoch = ++generation
        val establishedAt = SystemClock.elapsedRealtime()
        val sink = output!!
        val tcp = DnsTcp(SystemClock::elapsedRealtime, { writePacket(sink, it) }, ::answerTcp)
        tcpEndpoint = tcp
        val timer = Executors.newSingleThreadScheduledExecutor()
        flusher = timer
        reader = Thread({
            try {
                readLoop(input, tcp, sink, timer)
            } finally {
                main.post {
                    // An intentional close invalidates the epoch before closing the descriptor.
                    if (epoch == generation && running && app.wanted) {
                        if (SystemClock.elapsedRealtime() - establishedAt > 30_000L) retryDelay = INITIAL_DELAY
                        recoverAfterFailure()
                    }
                }
            }
        }, "leaf-dns").apply { start() }
        return true
    }

    private fun readLoop(input: FileInputStream, tcp: DnsTcp, sink: FileOutputStream,
                         timer: ScheduledExecutorService) {
        // Tick only while a local TCP connection exists. Idle UDP needs no timer.
        val ticking = java.util.concurrent.atomic.AtomicBoolean()
        val tick = object : Runnable {
            override fun run() {
                tcp.tick()
                ticking.set(false)
                if (tcp.hasConnections && ticking.compareAndSet(false, true))
                    timer.schedule(this, 250, TimeUnit.MILLISECONDS)
            }
        }
        val buffer = ByteArray(MAX_PACKET)
        while (!Thread.currentThread().isInterrupted) {
            val n = runCatching { input.read(buffer) }.getOrElse { return }
            if (n <= 0) return
            val datagram = DnsPacket.readUdp4(buffer, n)
            if (datagram != null) {
                if (datagram.dstPort == 53 && datagram.dst.contentEquals(DNS_IP_BYTES)) submit { answerUdp(datagram, sink) }
            } else {
                DnsPacket.readTcp4(buffer, n)?.takeIf { it.dstPort == 53 && it.dst == DNS_IP }?.let {
                    tcp.receive(it)
                    if (tcp.hasConnections && ticking.compareAndSet(false, true))
                        runCatching { timer.schedule(tick, 250, TimeUnit.MILLISECONDS) }
                }
            }
        }
    }

    private fun submit(task: () -> Unit): Boolean = try {
        pool.execute(task)
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    private fun writePacket(sink: FileOutputStream, packet: ByteArray) {
        runCatching { synchronized(sink) { if (output === sink) sink.write(packet) } }
    }

    private fun answerUdp(q: DnsPacket.Datagram, sink: FileOutputStream) {
        val uid = ownerOf(OsConstants.IPPROTO_UDP, q.src, q.srcPort, q.dst, q.dstPort)
        val reply = answer(uid, q.payload, false) ?: return
        val payload = if (reply.size <= DnsPacket.udpLimit(q.payload, MTU)) reply
            else DnsPacket.errorReply(q.payload, 0, truncated = true)
        writePacket(sink, DnsPacket.writeUdp4(q.dst, q.dstPort, q.src, q.srcPort, payload))
    }

    private fun answerTcp(peer: DnsPacket.TcpSegment, message: ByteArray, complete: (ByteArray?) -> Unit) {
        if (!submit {
            val uid = ownerOf(OsConstants.IPPROTO_TCP, DnsPacket.address(peer.src), peer.srcPort,
                DnsPacket.address(peer.dst), peer.dstPort)
            complete(answer(uid, message, true))
        }) complete(null)
    }

    private fun answer(uid: Int, bytes: ByteArray, useTcp: Boolean): ByteArray? {
        val request = DnsPacket.readMessage(bytes) ?: return null
        val name = request.name ?: return null
        val blocked = store.rules.blocks(name) { store.origin(uid).names }
        val current = upstream
        val reply = when {
            blocked -> DnsPacket.errorReply(bytes, 3)
            !useTcp -> forward(bytes)
            else -> current.servers.firstNotNullOfOrNull { server ->
                runCatching { tcp(server, current.network, bytes) }.getOrNull()
            }
        }
        store.record(Lookup(System.currentTimeMillis(), name, uid, request.type, blocked,
            reply?.let { it[3].toInt() and 15 } ?: -1))
        return reply ?: DnsPacket.errorReply(bytes, 2)
    }

    /** The system resolver uses a socket owned by the app it asks for. */
    private fun ownerOf(protocol: Int, src: ByteArray, srcPort: Int, dst: ByteArray, dstPort: Int): Int = runCatching {
        connectivity.getConnectionOwnerUid(protocol, InetSocketAddress(InetAddress.getByAddress(src), srcPort),
            InetSocketAddress(InetAddress.getByAddress(dst), dstPort))
    }.getOrDefault(-1)

    /**
     * The answer from the network's own DNS servers, over TCP when it did not fit in UDP. The query
     * goes to the primary first. A slow primary triggers the secondary, then the existing retry.
     * Healthy lookups don't send a second copy over the network.
     */
    private fun forward(query: ByteArray): ByteArray? {
        val current = upstream
        val network = current.network
        val targets = current.servers
        if (targets.isEmpty() || query.size < 12) return null
        val (server, reply) = runCatching { udp(targets, network, query) }.getOrNull() ?: return null
        return if (reply[2].toInt() and 0x02 != 0)
            runCatching { tcp(server, network, query) }.getOrNull() ?: reply else reply
    }

    private fun udp(targets: List<InetAddress>, network: Network?, query: ByteArray): Pair<InetAddress, ByteArray>? {
        val socket = DatagramSocket()
        try {
            network?.bindSocket(socket)
            protect(socket)
            fun send(server: InetAddress) = runCatching {
                socket.send(DatagramPacket(query, query.size, server, 53))
            }.isSuccess
            val primarySent = send(targets.first())
            val secondary = targets.getOrNull(1)
            var fallbackSent = secondary == null || !primarySent
            if (!primarySent && (secondary == null || !send(secondary))) return null
            val buffer = ByteArray(MAX_DNS)
            val start = SystemClock.elapsedRealtime()
            var resent = false
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= UDP_TIMEOUT_MS) return null
                if (!fallbackSent && elapsed >= FALLBACK_MS) {
                    fallbackSent = true
                    secondary?.let { send(it) }
                }
                if (!resent && elapsed >= RESEND_MS) {
                    targets.forEach { send(it) }
                    resent = true
                }
                val deadline = when {
                    !fallbackSent -> FALLBACK_MS
                    !resent -> RESEND_MS
                    else -> UDP_TIMEOUT_MS
                }
                socket.soTimeout = (deadline - elapsed).toInt().coerceAtLeast(1)
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: java.net.SocketTimeoutException) { continue }
                // Only the answer to this query, from a server it was sent to.
                if (packet.port != 53 || !isAnswerTo(query, buffer, packet.length)) continue
                val from = packet.address
                if (from != targets.first() && !(fallbackSent && from == secondary)) continue
                return from to buffer.copyOf(packet.length)
            }
        } finally {
            socket.close()
        }
    }

    private fun tcp(server: InetAddress, network: Network?, query: ByteArray): ByteArray =
        Socket().use { socket ->
            network?.bindSocket(socket)
            protect(socket)
            socket.soTimeout = TCP_TIMEOUT_MS
            socket.connect(InetSocketAddress(server, 53), TCP_TIMEOUT_MS)
            DataOutputStream(socket.getOutputStream()).apply { writeShort(query.size); write(query); flush() }
            val input = DataInputStream(socket.getInputStream())
            ByteArray(input.readUnsignedShort()).also {
                input.readFully(it)
                check(isAnswerTo(query, it, it.size)) { "Unexpected DNS answer" }
            }
        }

    private fun isAnswerTo(query: ByteArray, response: ByteArray, length: Int): Boolean =
        length >= 12 && response[0] == query[0] && response[1] == query[1] && response[2].toInt() and 0x80 != 0

    override fun onRevoke() {
        main.post {
            if (!running) return@post
            main.removeCallbacks(retry)
            shutdown()
            // Android may notify revocation before the replacement VPN is registered.
            // Until takeover is confirmed, respect a possible manual system disconnect.
            if (otherVpnPresent()) {
                pauseForOther()
            } else {
                revoking = true
                app.wanted = false
                status(REVOKED)
                main.removeCallbacks(finishRevoke)
                main.postDelayed(finishRevoke, 4000L)
            }
        }
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        shutdown()
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        runCatching { connectivity.unregisterNetworkCallback(watcher) }
        pool.shutdownNow()
        status(OFF)
        app.serviceEnded()
        super.onDestroy()
    }

    private fun shutdown() {
        generation++
        reader?.interrupt(); reader = null
        flusher?.shutdownNow(); flusher = null
        runCatching { tun?.close() }; tun = null; output = null
        tcpEndpoint?.clear(); tcpEndpoint = null
        store.finishBatch()
    }

    companion object {
        const val ACTION_STOP = "app.dnsleaf.STOP"
        const val RESTORE = "app.dnsleaf.RESTORE"
        private const val INITIAL_DELAY = 1200L
        const val RECOVERING = "正在恢复防护"
        const val REVOKED = "VPN 已断开"
        const val OFF = "未开启"
        const val ON = "防护中"
        const val PAUSED = "等待其他 VPN 断开"
        const val CONSENT = "等待重新授权"
        @Volatile var state = OFF
            private set
        @Volatile var privateDns = false
            private set
        /** Private addresses of this VPN; only the DNS address is routed into it. */
        private const val VPN_ADDRESS = "10.215.173.1"
        private const val DNS_ADDRESS = "10.215.173.2"
        private const val DNS_IP = 0x0AD7AD02
        private val DNS_IP_BYTES = DnsPacket.address(DNS_IP)
        private const val MTU = 1_500
        private const val MAX_PACKET = 65_535
        private const val MAX_DNS = 4_096
        /** The resolver itself asks again after about 5 s; an answer later than this is of no use. */
        private const val UDP_TIMEOUT_MS = 4_000L
        private const val FALLBACK_MS = 180L
        private const val RESEND_MS = 1_000L
        private const val TCP_TIMEOUT_MS = 3_000
        private const val MAX_IN_FLIGHT = 64
    }
}

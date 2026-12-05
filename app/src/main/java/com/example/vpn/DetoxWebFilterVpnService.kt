package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.example.MainActivity
import com.example.R
import com.example.data.DetoxPreferencesRepository
import com.example.data.InstalledAppsRepository
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DetoxWebFilterVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var workerThread: Thread? = null
    private var dnsExecutor: ExecutorService? = null
    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    private val tunnelLock = Any()
    private var activeTargetPackages: Set<String> = emptySet()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            synchronized(tunnelLock) {
                stopVpnTunnel(removeForeground = true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        val explicitTargets = intent?.getStringArrayListExtra(EXTRA_TARGET_PACKAGES)?.toSet()
        serviceScope.launch {
            val configuredTargets = explicitTargets ?: runCatching {
                DetoxPreferencesRepository(applicationContext).preferencesFlow.first().webFilteredPackages
            }.getOrDefault(WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES)

            synchronized(tunnelLock) {
                startOrUpdateVpnTunnel(configuredTargets)
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        synchronized(tunnelLock) {
            stopVpnTunnel(removeForeground = true)
        }
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        synchronized(tunnelLock) {
            stopVpnTunnel(removeForeground = true)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Bảo vệ liên kết web Tĩnh Detox",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                description = "Đang chặn mở trang web trong các ứng dụng được chọn"
            }
            manager.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Tĩnh Detox · Đang lọc link web")
            .setContentText("Chỉ lọc DNS cho các app đã chọn (Zalo, MXH...); app khác giữ mạng bình thường")
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun startOrUpdateVpnTunnel(configuredTargets: Set<String>) {
        if (runCatching { prepare(this) != null }.getOrDefault(true)) {
            stopVpnTunnel(removeForeground = true)
            stopSelf()
            return
        }

        val installedPackageNames = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstalledPackages(0)
            }
        }.getOrDefault(emptyList()).mapNotNull { it.packageName }.toSet()

        val browserPackages = InstalledAppsRepository.resolveInstalledBrowserPackages(this)
        val targets = WebDomainPolicy.resolveVpnTargetPackages(
            ownPackage = packageName,
            configuredWebFilterPackages = configuredTargets,
            installedPackages = installedPackageNames,
            browserPackages = browserPackages
        )

        // Never establish a catch-all VPN when no target packages exist;
        // addAllowedApplication must be called at least once to isolate only selected apps.
        if (targets.isEmpty()) {
            stopVpnTunnel(removeForeground = true)
            stopSelf()
            return
        }

        if (running.get() && targets == activeTargetPackages && vpnInterface != null) {
            return
        }

        if (running.get() || vpnInterface != null) {
            stopVpnTunnel(removeForeground = false)
        }

        val builder = Builder()
            .setSession("Tĩnh Detox Web Blocker")
            .setMtu(1500)
            .addAddress(VPN_ADDR_V4, 32)
            .addDnsServer(VPN_DNS_V4)
            .addRoute(VPN_DNS_V4, 32)
            .addAddress(VPN_ADDR_V6, 128)
            .addDnsServer(VPN_DNS_V6)
            .addRoute(VPN_DNS_V6, 128)
            .setBlocking(false)

        // Route ONLY the selected link-heavy apps (Zalo, Messenger, browsers...) through the
        // DNS filter VPN using addAllowedApplication. Every other app bypasses VPN completely.
        var addedCount = 0
        for (pkg in targets) {
            val added = runCatching {
                builder.addAllowedApplication(pkg)
                true
            }.getOrDefault(false)
            if (added) {
                addedCount++
            }
        }

        if (addedCount == 0) {
            stopVpnTunnel(removeForeground = true)
            stopSelf()
            return
        }

        val established = runCatching { builder.establish() }.getOrNull() ?: return
        vpnInterface = established
        activeTargetPackages = targets
        running.set(true)
        dnsExecutor = Executors.newFixedThreadPool(4)

        workerThread = Thread({
            runTunnelLoop(established)
        }, "DetoxDnsVpnThread").apply { start() }
    }

    private fun runTunnelLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)
        val pollFd = StructPollfd().apply {
            fd = pfd.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val pollArray = arrayOf(pollFd)

        while (running.get() && !Thread.currentThread().isInterrupted) {
            pollFd.revents = 0
            val ready = try {
                Os.poll(pollArray, 500)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                break
            } catch (_: Throwable) {
                break
            }

            if (!running.get()) break
            if (ready == 0) continue

            val revents = pollFd.revents.toInt()
            if ((revents and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) {
                break
            }
            if ((revents and OsConstants.POLLIN) == 0) continue

            val len = try {
                input.read(buffer)
            } catch (e: Throwable) {
                val cause = e.cause as? ErrnoException
                if (cause?.errno == OsConstants.EAGAIN) {
                    continue
                }
                break
            }
            if (len < 0) break
            if (len == 0) continue

            val packetCopy = buffer.copyOf(len)
            val parsed = DnsPacketHandler.inspectPacket(packetCopy, len) ?: continue

            if (parsed.protocol == DnsPacketHandler.PROTO_TCP &&
                parsed.isTcpSyn &&
                (parsed.dstPort == DnsPacketHandler.DOT_PORT || parsed.dstPort == DnsPacketHandler.DNS_PORT)
            ) {
                val rst = DnsPacketHandler.buildTcpRstAckResponse(packetCopy, parsed)
                writePacketSafe(output, rst)
                continue
            }

            if (parsed.protocol == DnsPacketHandler.PROTO_UDP &&
                parsed.dstPort == DnsPacketHandler.DNS_PORT &&
                parsed.dnsPayload != null
            ) {
                val queryDomain = parsed.queryDomain
                if (queryDomain == null || !WebDomainPolicy.isDomainAllowed(queryDomain)) {
                    val nxPayload = DnsPacketHandler.buildNxDomainDnsPayload(parsed.dnsPayload)
                    if (nxPayload != null) {
                        val responsePacket = DnsPacketHandler.buildUdpResponsePacket(
                            requestPacket = packetCopy,
                            parsed = parsed,
                            dnsResponsePayload = nxPayload
                        )
                        writePacketSafe(output, responsePacket)
                    }
                } else {
                    val executor = dnsExecutor
                    if (executor != null && !executor.isShutdown) {
                        runCatching {
                            executor.execute {
                                forwardAllowedDns(
                                    requestPacket = packetCopy,
                                    parsed = parsed,
                                    dnsQuery = parsed.dnsPayload,
                                    output = output
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun forwardAllowedDns(
        requestPacket: ByteArray,
        parsed: ParsedDnsPacket,
        dnsQuery: ByteArray,
        output: FileOutputStream
    ) {
        val responseBytes = queryUpstreamDns(dnsQuery, UPSTREAM_DNS_PRIMARY)
            ?: queryUpstreamDns(dnsQuery, UPSTREAM_DNS_SECONDARY)
            ?: return

        val responsePacket = DnsPacketHandler.buildUdpResponsePacket(
            requestPacket = requestPacket,
            parsed = parsed,
            dnsResponsePayload = responseBytes
        )
        writePacketSafe(output, responsePacket)
    }

    private fun queryUpstreamDns(query: ByteArray, serverIp: String): ByteArray? {
        return runCatching {
            DatagramSocket().use { socket ->
                if (!protect(socket)) return null
                socket.soTimeout = 2_500
                val addr = InetAddress.getByName(serverIp)
                socket.send(DatagramPacket(query, query.size, addr, DnsPacketHandler.DNS_PORT))
                val respBuf = ByteArray(4096)
                val respPacket = DatagramPacket(respBuf, respBuf.size)
                socket.receive(respPacket)
                respBuf.copyOf(respPacket.length)
            }
        }.getOrNull()
    }

    private fun writePacketSafe(output: FileOutputStream, data: ByteArray) {
        if (!running.get()) return
        synchronized(writeLock) {
            runCatching { output.write(data) }
        }
    }

    private fun stopVpnTunnel(removeForeground: Boolean) {
        running.set(false)
        activeTargetPackages = emptySet()
        runCatching { workerThread?.interrupt() }
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        workerThread = null
        runCatching { dnsExecutor?.shutdownNow() }
        dnsExecutor = null
        if (removeForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
    }

    companion object {
        const val ACTION_START = "com.aistudio.tinhdetox.ACTION_START_WEB_VPN"
        const val ACTION_STOP = "com.aistudio.tinhdetox.ACTION_STOP_WEB_VPN"
        const val EXTRA_TARGET_PACKAGES = "extra_target_packages"

        private const val CHANNEL_ID = "tinh_detox_web_vpn"
        private const val NOTIFICATION_ID = 4109

        private const val VPN_ADDR_V4 = "10.10.10.1"
        private const val VPN_DNS_V4 = "10.10.10.2"
        private const val VPN_ADDR_V6 = "fd00:10:10::1"
        private const val VPN_DNS_V6 = "fd00:10:10::2"

        private const val UPSTREAM_DNS_PRIMARY = "1.1.1.1"
        private const val UPSTREAM_DNS_SECONDARY = "8.8.8.8"
    }
}

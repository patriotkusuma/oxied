package com.oxied.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.oxied.app.MainActivity
import com.oxied.app.R
import com.oxied.app.nativebridge.OxiedNative
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BlockedLogEntry(
    val domain: String,
    val timeLabel: String
)

object OxiedVpnState {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning

    private val _blockedCount = MutableStateFlow(0L)
    val blockedCount: StateFlow<Long> = _blockedCount

    private val _blockedLogs = MutableStateFlow<List<BlockedLogEntry>>(emptyList())
    val blockedLogs: StateFlow<List<BlockedLogEntry>> = _blockedLogs

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun initBlockedCount(context: Context) {
        _blockedCount.value = OxiedRulesStore.getTotalBlocked(context)
    }

    fun recordBlocked(context: Context, domain: String) {
        val next = _blockedCount.value + 1
        _blockedCount.value = next
        if (next % 5L == 0L || next == 1L) {
            OxiedRulesStore.saveTotalBlocked(context, next)
        }
        val entry = BlockedLogEntry(domain = domain, timeLabel = timeFormat.format(Date()))
        val updated = (listOf(entry) + _blockedLogs.value).take(50)
        _blockedLogs.value = updated
    }

    fun clearLogs() {
        _blockedLogs.value = emptyList()
    }
}

class OxiedDnsVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (vpnInterface != null) return

        OxiedRulesStore.syncToNative(this)
        OxiedVpnState.initBlockedCount(this)

        val builder = Builder()
            .setSession("Oxied Ad-Block")
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)
            .setMtu(1500)

        vpnInterface = builder.establish() ?: return
        OxiedVpnState.setRunning(true)

        val fd = vpnInterface ?: return
        serviceScope.launch {
            runDnsLoop(fd)
        }
    }

    private fun runDnsLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val packet = ByteArray(32767)
        val upstreamAddress = InetAddress.getByName("1.1.1.1")

        while (OxiedVpnState.isRunning.value) {
            val length = try {
                input.read(packet)
            } catch (_: Exception) {
                break
            }
            if (length <= 0) continue

            // Parse IPv4 header
            val version = (packet[0].toInt() ushr 4) and 0xF
            if (version != 4 || length < 28) continue

            val ipHeaderLen = (packet[0].toInt() and 0xF) * 4
            val protocol = packet[9].toInt() and 0xFF
            if (protocol != 17 || length < ipHeaderLen + 8) continue // UDP only

            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)
            val srcPort = ((packet[ipHeaderLen].toInt() and 0xFF) shl 8) or
                (packet[ipHeaderLen + 1].toInt() and 0xFF)
            val dstPort = ((packet[ipHeaderLen + 2].toInt() and 0xFF) shl 8) or
                (packet[ipHeaderLen + 3].toInt() and 0xFF)

            if (dstPort != 53) continue

            val dnsOffset = ipHeaderLen + 8
            val dnsLen = length - dnsOffset
            if (dnsLen < 12) continue

            val dnsPayload = packet.copyOfRange(dnsOffset, length)
            val domain = extractDnsQueryDomain(dnsPayload)

            val dnsResponse = if (domain != null && OxiedNative.shouldBlockDomain(domain)) {
                OxiedVpnState.recordBlocked(this@OxiedDnsVpnService, domain)
                buildNxDomainResponse(dnsPayload)
            } else {
                forwardDnsQuery(dnsPayload, upstreamAddress)
            }

            if (dnsResponse != null) {
                val replyPacket = buildIpv4UdpPacket(
                    srcIp = dstIp,
                    dstIp = srcIp,
                    srcPort = dstPort,
                    dstPort = srcPort,
                    payload = dnsResponse
                )
                try {
                    output.write(replyPacket)
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    private fun forwardDnsQuery(query: ByteArray, upstream: InetAddress): ByteArray? {
        return try {
            DatagramSocket().use { socket ->
                protect(socket)
                socket.soTimeout = 3000
                socket.send(DatagramPacket(query, query.size, upstream, 53))
                val respBuf = ByteArray(4096)
                val respPacket = DatagramPacket(respBuf, respBuf.size)
                socket.receive(respPacket)
                respBuf.copyOf(respPacket.length)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractDnsQueryDomain(dns: ByteArray): String? {
        if (dns.size < 13) return null
        val sb = StringBuilder()
        var idx = 12
        while (idx < dns.size) {
            val labelLen = dns[idx].toInt() and 0xFF
            if (labelLen == 0) break
            if ((labelLen and 0xC0) != 0) break
            idx++
            if (idx + labelLen > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, idx, labelLen, Charsets.UTF_8))
            idx += labelLen
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    private fun buildNxDomainResponse(query: ByteArray): ByteArray {
        val resp = query.copyOf()
        if (resp.size >= 4) {
            // Set QR=1 (Response) + preserve RD, set RCODE=3 (NXDOMAIN)
            resp[2] = ((resp[2].toInt() and 0x01) or 0x81).toByte()
            resp[3] = 0x83.toByte()
        }
        return resp
    }

    private fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val totalLen = 20 + 8 + payload.size
        val buf = ByteBuffer.allocate(totalLen)

        // IPv4 Header
        buf.put(0x45.toByte()) // Version 4, IHL 5
        buf.put(0x00.toByte())
        buf.putShort(totalLen.toShort())
        buf.putShort(0) // ID
        buf.putShort(0x4000.toShort()) // Don't fragment
        buf.put(64.toByte()) // TTL
        buf.put(17.toByte()) // UDP
        buf.putShort(0) // Checksum placeholder
        buf.put(srcIp)
        buf.put(dstIp)

        // Compute IPv4 header checksum
        val arr = buf.array()
        var sum = 0
        for (i in 0 until 20 step 2) {
            sum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        }
        while ((sum ushr 16) != 0) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        val checksum = sum.inv() and 0xFFFF
        arr[10] = (checksum ushr 8).toByte()
        arr[11] = (checksum and 0xFF).toByte()

        // UDP Header (checksum 0 allowed for IPv4)
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort((8 + payload.size).toShort())
        buf.putShort(0)
        buf.put(payload)

        return arr
    }

    private fun stopVpn() {
        OxiedVpnState.setRunning(false)
        OxiedRulesStore.saveTotalBlocked(this, OxiedVpnState.blockedCount.value)
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Oxied Ad-Block",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Oxied Shield Aktif")
            .setContentText("Memblokir iklan & pelacak di latar belakang")
            .setSmallIcon(R.drawable.ic_oxied_shield)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.oxied.app.STOP_VPN"
        private const val CHANNEL_ID = "oxied_vpn_channel"
        private const val NOTIFICATION_ID = 101
    }
}

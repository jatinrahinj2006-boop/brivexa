package io.github.jatinrahinj.brivexa.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

data class DiscoveredHost(
    val serviceName: String,
    val hostAddress: String,
    val port: Int,
)

class MdnsDiscovery(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val _hosts = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    val hosts: StateFlow<List<DiscoveredHost>> = _hosts

    private var listener: NsdManager.DiscoveryListener? = null
    private var udpJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        startUdpDiscovery()
        if (listener != null) return
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopNsd()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsdManager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo, code: Int) = Unit
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val ip = resolved.host?.hostAddress ?: return
                            addOrUpdateHost(resolved.serviceName, ip, resolved.port)
                        }
                    },
                )
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _hosts.value = _hosts.value.filterNot { it.serviceName == serviceInfo.serviceName }
            }
        }
        listener = dl
        runCatching {
            nsdManager.discoverServices("_brivexa._tcp.", NsdManager.PROTOCOL_DNS_SD, dl)
        }
    }

    fun rescan() {
        startUdpDiscovery()
    }

    private fun startUdpDiscovery() {
        udpJob?.cancel()
        udpJob = scope.launch {
            runCatching {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = 450
                    val probe = "BRIVEXA_DISCOVER".toByteArray(Charsets.UTF_8)

                    val targets = buildSet {
                        add("255.255.255.255")
                        add("127.0.0.1")
                        localIpv4Subnets().forEach { prefix ->
                            for (hostOctet in 1..254) {
                                add("$prefix.$hostOctet")
                            }
                        }
                    }

                    // Burst probe in <15ms; works even when router isolates broadcast/mDNS between Ethernet and Wi-Fi
                    targets.forEach { ip ->
                        runCatching {
                            val addr = InetAddress.getByName(ip)
                            sock.send(DatagramPacket(probe, probe.size, addr, 42582))
                        }
                    }

                    val buf = ByteArray(512)
                    val deadline = System.currentTimeMillis() + 2200L
                    while (isActive && System.currentTimeMillis() < deadline) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(pkt)
                            val text = String(buf, 0, pkt.length, Charsets.UTF_8)
                            val obj = JSONObject(text)
                            if (obj.optString("service") == "brivexa") {
                                val hostIp = pkt.address?.hostAddress ?: continue
                                val name = obj.optString("host_name", "Brivexa-PC")
                                val tcpPort = obj.optInt("tcp_port", 42580)
                                addOrUpdateHost(name, hostIp, tcpPort)
                            }
                        } catch (_: Exception) {
                            // timeout slice; continue until deadline
                        }
                    }
                }
            }
        }
    }

    private fun localIpv4Subnets(): List<String> = runCatching {
        val prefixes = mutableListOf<String>()
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val parts = (addr.hostAddress ?: continue).split(".")
                    if (parts.size == 4) {
                        prefixes.add("${parts[0]}.${parts[1]}.${parts[2]}")
                    }
                }
            }
        }
        prefixes.distinct()
    }.getOrDefault(emptyList())

    private fun addOrUpdateHost(name: String, ip: String, port: Int) {
        val entry = DiscoveredHost(serviceName = name, hostAddress = ip, port = port)
        val cur = _hosts.value.filterNot { it.hostAddress == ip }
        _hosts.value = cur + entry
    }

    private fun stopNsd() {
        val dl = listener ?: return
        listener = null
        runCatching { nsdManager.stopServiceDiscovery(dl) }
    }

    fun stop() {
        udpJob?.cancel()
        udpJob = null
        stopNsd()
    }
}

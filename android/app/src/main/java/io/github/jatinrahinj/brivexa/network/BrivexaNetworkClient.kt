package io.github.jatinrahinj.brivexa.network

import io.github.jatinrahinj.brivexa.protocol.ProtocolConstants
import io.github.jatinrahinj.brivexa.protocol.RawInputSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface ConnectionUiState {
    data object Disconnected : ConnectionUiState
    data object Pairing : ConnectionUiState
    data class Connected(val hostName: String, val playerSlot: Int) : ConnectionUiState
    data class Error(val message: String) : ConnectionUiState
}

private data class SessionSetup(
    val hostName: String,
    val sessionId: Int,
    val udpPort: Int,
    val playerSlot: Int,
    val sessionKey: ByteArray,
)

class BrivexaNetworkClient(
    private val identity: DeviceIdentity = DeviceIdentity.generate(),
    private val deviceId: String = "android-" + UUID.randomUUID().toString().take(8),
) {
    private val sequence = AtomicLong(0L)
    private val layoutSyncDue = AtomicBoolean(false)
    private val buttonEdgeSnapshots = Channel<RawInputSnapshot>(Channel.UNLIMITED)

    private val _state = MutableStateFlow<ConnectionUiState>(ConnectionUiState.Disconnected)
    val state: StateFlow<ConnectionUiState> = _state

    private val _measuredRttMs = MutableStateFlow<Float?>(null)
    val measuredRttMs: StateFlow<Float?> = _measuredRttMs

    private val _identifyEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val identifyEvents: SharedFlow<Unit> = _identifyEvents

    private var streamJob: Job? = null
    private var pongJob: Job? = null
    private var udpSocket: DatagramSocket? = null
    private var tcpSocket: Socket? = null
    private var tcpOutput: DataOutputStream? = null
    private var useTcpTransport: Boolean = false
    private var cipher: SessionCipher? = null
    private var remoteAddress: InetAddress? = null
    private var remoteUdpPort: Int = 42581

    @Volatile
    private var latestSnapshot: RawInputSnapshot = RawInputSnapshot.neutral()

    @Volatile
    private var equippedLayoutId: String? = null

    @Volatile
    private var equippedLayoutJson: String? = null

    @Volatile
    var targetHz: Int = 125

    fun updateSnapshot(snapshot: RawInputSnapshot, preserveButtonEdge: Boolean = false) {
        latestSnapshot = snapshot
        if (preserveButtonEdge && _state.value is ConnectionUiState.Connected) {
            buttonEdgeSnapshots.trySend(snapshot)
        }
    }

    /** Pushes the currently equipped controller so the desktop can mirror it exactly. */
    fun updateEquippedLayout(layoutId: String?, layoutJson: String?) {
        equippedLayoutId = layoutId
        equippedLayoutJson = layoutJson
        layoutSyncDue.set(true)
    }

    fun pairAndStream(
        scope: CoroutineScope,
        host: String,
        tcpPort: Int = 42580,
        pairingOtp: String,
        deviceName: String,
        hasGyro: Boolean,
        hasAccel: Boolean,
        usbReverse: Boolean = false,
        layoutId: String? = null,
        layoutJson: String? = null,
    ) {
        disconnect()
        if (!layoutId.isNullOrBlank()) equippedLayoutId = layoutId
        if (!layoutJson.isNullOrBlank()) equippedLayoutJson = layoutJson
        _state.value = ConnectionUiState.Pairing
        _measuredRttMs.value = null
        useTcpTransport = usbReverse

        streamJob = scope.launch(Dispatchers.IO) {
            val sock = Socket()
            try {
                connectSocket(sock, host, tcpPort)
                tcpSocket = sock
                val input = DataInputStream(sock.getInputStream())
                val output = DataOutputStream(sock.getOutputStream())
                tcpOutput = output

                val eph = EphemeralX25519()
                val setup = pairHandshake(
                    input = input,
                    output = output,
                    eph = eph,
                    pairingOtp = pairingOtp,
                    deviceName = deviceName,
                    hasGyro = hasGyro,
                    hasAccel = hasAccel,
                ) ?: return@launch

                activateSession(host, setup, usbReverse, sock, input)
                streamLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ConnectionUiState.Error(e.message ?: "Connection failed")
            } finally {
                closeTcpTransport()
            }
        }
    }

    /**
     * One-tap reconnect to a previously approved desktop. The signed
     * `ReconnectHello` is verified against the pinned Ed25519 key on the
     * desktop, so no new 6-digit OTP is needed.
     */
    fun reconnectAndStream(
        scope: CoroutineScope,
        host: String,
        tcpPort: Int = 42580,
        hasGyro: Boolean,
        hasAccel: Boolean,
        usbReverse: Boolean = false,
    ) {
        disconnect()
        _state.value = ConnectionUiState.Pairing
        _measuredRttMs.value = null
        useTcpTransport = usbReverse

        streamJob = scope.launch(Dispatchers.IO) {
            val sock = Socket()
            try {
                connectSocket(sock, host, tcpPort)
                tcpSocket = sock
                val input = DataInputStream(sock.getInputStream())
                val output = DataOutputStream(sock.getOutputStream())
                tcpOutput = output

                val eph = EphemeralX25519()
                val setup = reconnectHandshake(input, output, eph, host) ?: return@launch

                activateSession(host, setup, usbReverse, sock, input)
                streamLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ConnectionUiState.Error(e.message ?: "Reconnect failed")
            } finally {
                closeTcpTransport()
            }
        }
    }

    private fun connectSocket(sock: Socket, host: String, tcpPort: Int) {
        sock.tcpNoDelay = true
        sock.soTimeout = 65_000
        sock.connect(InetSocketAddress(host, tcpPort), 4000)
    }

    private fun pairHandshake(
        input: DataInputStream,
        output: DataOutputStream,
        eph: EphemeralX25519,
        pairingOtp: String,
        deviceName: String,
        hasGyro: Boolean,
        hasAccel: Boolean,
    ): SessionSetup? {
        val hello = JSONObject().apply {
            put("type", "pair_hello")
            put("proto_ver", 1)
            put("device_id", deviceId)
            put("device_name", deviceName)
            put("ed25519_pubkey", bytesToJsonArray(identity.publicKeyBytes))
            put("x25519_ephemeral", bytesToJsonArray(eph.publicKeyBytes))
            put("has_gyro", hasGyro)
            put("has_accel", hasAccel)
            equippedLayoutId?.let { put("layout_id", it) }
            layoutJsonObject()?.let { put("layout", it) }
        }
        writeFrame(output, hello.toString().toByteArray(Charsets.UTF_8))

        val challengeBytes = readFrame(input)
        val challenge = JSONObject(String(challengeBytes, Charsets.UTF_8))
        val hostName = challenge.optString("host_name", "Desktop")
        val hostEph = jsonArrayToBytes(challenge.getJSONArray("host_x25519_ephemeral"))

        val sig = identity.sign(pairingOtp.toByteArray(Charsets.UTF_8))
        val verify = JSONObject().apply {
            put("type", "pair_verify")
            put("otp_hmac_or_code", pairingOtp)
            put("signature", bytesToJsonArray(sig))
        }
        writeFrame(output, verify.toString().toByteArray(Charsets.UTF_8))

        val resultBytes = readFrame(input)
        val result = JSONObject(String(resultBytes, Charsets.UTF_8))
        if (!result.optBoolean("approved", false)) {
            _state.value = ConnectionUiState.Error(result.optString("reason", "Pairing rejected"))
            return null
        }

        val sessionId = result.getInt("session_id")
        val sessionKey = eph.deriveSessionKey(
            hostEph,
            sessionId,
            pairingOtp.toByteArray(Charsets.UTF_8),
        )
        return SessionSetup(
            hostName = hostName,
            sessionId = sessionId,
            udpPort = result.getInt("udp_port"),
            playerSlot = result.getInt("player_slot"),
            sessionKey = sessionKey,
        )
    }

    private fun reconnectHandshake(
        input: DataInputStream,
        output: DataOutputStream,
        eph: EphemeralX25519,
        host: String,
    ): SessionSetup? {
        val timestampUs = System.currentTimeMillis() * 1000L
        val idBytes = deviceId.toByteArray(Charsets.UTF_8)
        val signed = ByteArray(idBytes.size + eph.publicKeyBytes.size + 8)
        System.arraycopy(idBytes, 0, signed, 0, idBytes.size)
        System.arraycopy(eph.publicKeyBytes, 0, signed, idBytes.size, eph.publicKeyBytes.size)
        ByteBuffer.wrap(signed, idBytes.size + eph.publicKeyBytes.size, 8)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(timestampUs)

        val hello = JSONObject().apply {
            put("type", "reconnect_hello")
            put("proto_ver", 1)
            put("device_id", deviceId)
            put("x25519_ephemeral", bytesToJsonArray(eph.publicKeyBytes))
            put("timestamp_us", timestampUs)
            put("signature", bytesToJsonArray(identity.sign(signed)))
            equippedLayoutId?.let { put("layout_id", it) }
            layoutJsonObject()?.let { put("layout", it) }
        }
        writeFrame(output, hello.toString().toByteArray(Charsets.UTF_8))

        val ack = JSONObject(String(readFrame(input), Charsets.UTF_8))
        if (!ack.optBoolean("accepted", false)) {
            _state.value = ConnectionUiState.Error(
                ack.optString("reason", "Desktop no longer trusts this phone"),
            )
            return null
        }

        val sessionId = ack.getInt("session_id")
        val hostEph = jsonArrayToBytes(ack.getJSONArray("host_x25519_ephemeral"))
        val binding = ByteBuffer.allocate(8)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(timestampUs)
            .array()
        return SessionSetup(
            hostName = host,
            sessionId = sessionId,
            udpPort = ack.getInt("udp_port"),
            playerSlot = ack.getInt("player_slot"),
            sessionKey = eph.deriveSessionKey(hostEph, sessionId, binding),
        )
    }

    private suspend fun CoroutineScope.activateSession(
        host: String,
        setup: SessionSetup,
        usbReverse: Boolean,
        sock: Socket,
        input: DataInputStream,
    ) {
        val activeCipher = SessionCipher(setup.sessionId, setup.sessionKey)
        cipher = activeCipher
        remoteAddress = InetAddress.getByName(host)
        remoteUdpPort = setup.udpPort
        sequence.set(0L)
        layoutSyncDue.set(true)
        _state.value = ConnectionUiState.Connected(setup.hostName, setup.playerSlot)

        if (usbReverse) {
            // USB ADB reverse-tether fallback: keep TCP open for encrypted input + pong frames.
            pongJob = launch(Dispatchers.IO) {
                while (isActive) {
                    try {
                        val raw = readFrame(input)
                        handleIncomingControlOrDatagram(activeCipher, raw)
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        } else {
            runCatching { sock.close() }
            tcpSocket = null
            tcpOutput = null
            val uSock = DatagramSocket()
            udpSocket = uSock
            pongJob = launch(Dispatchers.IO) {
                val buf = ByteArray(256)
                while (isActive) {
                    val pkt = DatagramPacket(buf, buf.size)
                    runCatching { uSock.receive(pkt) }.onSuccess {
                        handleIncomingControlOrDatagram(activeCipher, buf.copyOfRange(0, pkt.length))
                    }.onFailure {
                        if (!isActive) return@launch
                    }
                }
            }
        }
    }

    private suspend fun streamLoop() {
        var tick = 0
        while (currentCoroutineContext().isActive) {
            val hz = targetHz.coerceIn(60, 250)
            val buttonEdge = withTimeoutOrNull(1000L / hz) {
                buttonEdgeSnapshots.receive()
            }
            if (buttonEdge != null) {
                sendSnapshot(buttonEdge)
                continue
            }

            sendCurrentSnapshot()
            // Re-send the equipped layout right after connecting and then every
            // two seconds so a layout change on the phone appears on the desktop.
            if (layoutSyncDue.getAndSet(false) || tick % (hz * 2) == 0) {
                sendLayoutSync()
            }
            tick++
            if (tick % (hz * 2) == 0) {
                sendPing()
            }
            delay(1000L / hz)
        }
    }

    private fun handleIncomingControlOrDatagram(activeCipher: SessionCipher, raw: ByteArray) {
        val opened = activeCipher.openDatagram(raw) ?: return
        when (opened.first) {
            ProtocolConstants.PACKET_PONG -> {
                if (opened.second.size == ProtocolConstants.PING_PONG_LEN) {
                    val t1 = ByteBuffer.wrap(opened.second).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
                    val rttUs = (System.nanoTime() / 1000L) - t1
                    if (rttUs in 0..5_000_000L) {
                        _measuredRttMs.value = rttUs / 1000f
                    }
                }
            }
            ProtocolConstants.PACKET_RUMBLE_FEEDBACK -> {
                _identifyEvents.tryEmit(Unit)
            }
            ProtocolConstants.PACKET_LAYOUT_REQUEST -> {
                // Desktop pressed Refresh: push the current layout immediately,
                // including user-made custom controllers.
                layoutSyncDue.set(true)
                sendLayoutSync()
            }
        }
    }

    fun disconnect() {
        val activeCipher = cipher
        if (activeCipher != null) {
            val seq = sequence.incrementAndGet()
            val pkt = activeCipher.sealDatagram(
                ProtocolConstants.PACKET_INPUT_STATE,
                seq,
                RawInputSnapshot.neutral().encode(),
            )
            sendSealedPacket(pkt)
        }
        pongJob?.cancel()
        pongJob = null
        streamJob?.cancel()
        streamJob = null
        while (buttonEdgeSnapshots.tryReceive().isSuccess) { }
        udpSocket?.close()
        udpSocket = null
        closeTcpTransport()
        useTcpTransport = false
        cipher = null
        _measuredRttMs.value = null
        _state.value = ConnectionUiState.Disconnected
    }

    private fun closeTcpTransport() {
        runCatching { tcpSocket?.close() }
        tcpSocket = null
        tcpOutput = null
    }

    private fun sendSealedPacket(pkt: ByteArray) {
        if (useTcpTransport) {
            val out = tcpOutput ?: return
            synchronized(out) {
                runCatching { writeFrame(out, pkt) }
            }
        } else {
            val s = udpSocket ?: return
            val addr = remoteAddress ?: return
            runCatching { s.send(DatagramPacket(pkt, pkt.size, addr, remoteUdpPort)) }
        }
    }

    private fun sendCurrentSnapshot() {
        sendSnapshot(latestSnapshot)
    }

    private fun sendSnapshot(snapshot: RawInputSnapshot) {
        val c = cipher ?: return
        val seq = sequence.incrementAndGet()
        val datagram = c.sealDatagram(
            ProtocolConstants.PACKET_INPUT_STATE,
            seq,
            snapshot.encode(),
        )
        sendSealedPacket(datagram)
    }

    private fun sendLayoutSync() {
        val c = cipher ?: return
        val json = equippedLayoutJson ?: return
        val seq = sequence.incrementAndGet()
        val datagram = c.sealDatagram(
            ProtocolConstants.PACKET_LAYOUT_SYNC,
            seq,
            json.toByteArray(Charsets.UTF_8),
        )
        // Custom controllers can produce layout snapshots that exceed a safe
        // UDP MTU. Prefer the encrypted control TCP stream for large packets
        // when it is available (it is kept open after pairing on both sides).
        if (datagram.size > 1200) {
            val out = tcpOutput
            if (out != null) {
                val sent = synchronized(out) {
                    runCatching { writeFrame(out, datagram) }.isSuccess
                }
                if (sent) return
            }
        }
        sendSealedPacket(datagram)
    }

    private fun sendPing() {
        val c = cipher ?: return
        val seq = sequence.incrementAndGet()
        val t1 = System.nanoTime() / 1000L
        val payload = ByteBuffer.allocate(ProtocolConstants.PING_PONG_LEN)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(t1)
            .putLong(0L)
            .putLong(0L)
            .array()
        val datagram = c.sealDatagram(ProtocolConstants.PACKET_PING, seq, payload)
        sendSealedPacket(datagram)
    }

    private fun layoutJsonObject(): JSONObject? =
        equippedLayoutJson?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun writeFrame(out: DataOutputStream, payload: ByteArray) {
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    private fun readFrame(input: DataInputStream): ByteArray {
        val len = input.readInt()
        require(len in 1..524288) { "Invalid control frame size: $len" }
        return ByteArray(len).also { input.readFully(it) }
    }

    private fun bytesToJsonArray(bytes: ByteArray): JSONArray =
        JSONArray().apply { bytes.forEach { put(it.toInt() and 0xFF) } }

    private fun jsonArrayToBytes(arr: JSONArray): ByteArray =
        ByteArray(arr.length()) { i -> arr.getInt(i).toByte() }
}

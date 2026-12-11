package io.github.jatinrahinj.brivexa.network

import android.content.Context
import android.util.Base64
import io.github.jatinrahinj.brivexa.protocol.ProtocolConstants
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

class DeviceIdentity(private val privateKey: Ed25519PrivateKeyParameters) {
    val publicKeyBytes: ByteArray = privateKey.generatePublicKey().encoded

    fun sign(message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, privateKey)
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    /** Raw 32-byte Ed25519 seed, persisted so the desktop keeps trusting this phone. */
    fun toSeed(): ByteArray = privateKey.encoded

    companion object {
        fun generate(): DeviceIdentity = DeviceIdentity(Ed25519PrivateKeyParameters(SecureRandom()))

        fun fromSeed(seed: ByteArray): DeviceIdentity {
            require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
            return DeviceIdentity(Ed25519PrivateKeyParameters(seed, 0))
        }
    }
}

/**
 * Stable per-installation phone identity. The desktop's TrustedDeviceStore pins
 * both the device id and the Ed25519 public key, so both must survive restarts
 * for one-tap reconnect to work.
 */
object DeviceIdentityStore {
    private const val PREFS = "brivexa_device_identity"
    private const val KEY_SEED = "ed25519_seed"
    private const val KEY_ID = "device_id"

    fun load(context: Context): Pair<DeviceIdentity, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedId = prefs.getString(KEY_ID, null)
        val storedSeed = prefs.getString(KEY_SEED, null)
        if (!storedId.isNullOrBlank() && storedSeed != null) {
            val seed = runCatching { Base64.decode(storedSeed, Base64.NO_WRAP) }.getOrNull()
            if (seed != null && seed.size == 32) {
                return DeviceIdentity.fromSeed(seed) to storedId
            }
        }

        val identity = DeviceIdentity.generate()
        val deviceId = "android-" + UUID.randomUUID().toString().replace("-", "").take(12)
        prefs.edit()
            .putString(KEY_SEED, Base64.encodeToString(identity.toSeed(), Base64.NO_WRAP))
            .putString(KEY_ID, deviceId)
            .apply()
        return identity to deviceId
    }
}

class EphemeralX25519 {
    private val priv = X25519PrivateKeyParameters(SecureRandom())
    val publicKeyBytes: ByteArray = priv.generatePublicKey().encoded

    fun deriveSessionKey(peerPublic: ByteArray, sessionId: Int, binding: ByteArray): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(priv)
        val shared = ByteArray(32)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), shared, 0)

        val sidLe = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sessionId).array()
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("brivexa-v1-session-key".toByteArray(Charsets.UTF_8))
        digest.update(shared)
        digest.update(sidLe)
        digest.update(binding)
        return digest.digest()
    }
}

class SessionCipher(
    val sessionId: Int,
    private val keyBytes: ByteArray,
) {
    fun sealDatagram(packetType: Byte, sequence: Long, plaintext: ByteArray): ByteArray {
        val aad = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.MAGIC_0)
            put(ProtocolConstants.MAGIC_1)
            put(ProtocolConstants.PROTO_VERSION)
            put(packetType)
            putInt(sessionId)
            putLong(sequence)
        }.array()

        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0)
            putLong(sequence)
        }.array()

        val aead = ChaCha20Poly1305()
        aead.init(true, AEADParameters(KeyParameter(keyBytes), 128, nonce, aad))
        val out = ByteArray(aead.getOutputSize(plaintext.size))
        val len = aead.processBytes(plaintext, 0, plaintext.size, out, 0)
        val finalLen = len + aead.doFinal(out, len)

        return ByteArray(16 + finalLen).apply {
            System.arraycopy(aad, 0, this, 0, 16)
            System.arraycopy(out, 0, this, 16, finalLen)
        }
    }

    fun openDatagram(datagram: ByteArray): Pair<Byte, ByteArray>? {
        if (datagram.size < 32) return null
        if (datagram[0] != ProtocolConstants.MAGIC_0 || datagram[1] != ProtocolConstants.MAGIC_1) return null
        val packetType = datagram[3]
        val hdrBuf = ByteBuffer.wrap(datagram, 0, 16).order(ByteOrder.LITTLE_ENDIAN)
        val sid = hdrBuf.getInt(4)
        if (sid != sessionId) return null
        val seq = hdrBuf.getLong(8)

        val aad = datagram.copyOfRange(0, 16)
        val ct = datagram.copyOfRange(16, datagram.size)
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0)
            putLong(seq)
        }.array()

        return runCatching {
            val aead = ChaCha20Poly1305()
            aead.init(false, AEADParameters(KeyParameter(keyBytes), 128, nonce, aad))
            val out = ByteArray(aead.getOutputSize(ct.size))
            val len = aead.processBytes(ct, 0, ct.size, out, 0)
            val finalLen = len + aead.doFinal(out, len)
            packetType to out.copyOfRange(0, finalLen)
        }.getOrNull()
    }
}

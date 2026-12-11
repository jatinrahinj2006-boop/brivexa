use crate::wire::{PacketHeader, PacketType, HEADER_LEN};
use crate::{ProtocolError, PROTO_VERSION};
use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{ChaCha20Poly1305, Key, Nonce};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use rand::rngs::OsRng;
use sha2::{Digest, Sha256};
use x25519_dalek::{EphemeralSecret, PublicKey as X25519Public};

pub const AEAD_TAG_LEN: usize = 16;

#[derive(Clone)]
pub struct SessionCipher {
    session_id: u32,
    cipher: ChaCha20Poly1305,
}

impl std::fmt::Debug for SessionCipher {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SessionCipher")
            .field("session_id", &self.session_id)
            .finish_non_exhaustive()
    }
}

impl SessionCipher {
    pub fn new(session_id: u32, key_bytes: &[u8; 32]) -> Self {
        let key = Key::from_slice(key_bytes);
        Self {
            session_id,
            cipher: ChaCha20Poly1305::new(key),
        }
    }

    pub fn session_id(&self) -> u32 {
        self.session_id
    }

    pub fn seal_datagram(
        &self,
        packet_type: PacketType,
        sequence: u64,
        plaintext: &[u8],
    ) -> Result<Vec<u8>, ProtocolError> {
        let header = PacketHeader {
            proto_ver: PROTO_VERSION,
            packet_type,
            session_id: self.session_id,
            sequence,
        };
        let aad = header.encode();
        let nonce = nonce_from_seq(sequence);
        let ciphertext = self
            .cipher
            .encrypt(
                &nonce,
                Payload {
                    msg: plaintext,
                    aad: &aad,
                },
            )
            .map_err(|_| ProtocolError::EncryptionFailed)?;

        let mut out = Vec::with_capacity(HEADER_LEN + ciphertext.len());
        out.extend_from_slice(&aad);
        out.extend_from_slice(&ciphertext);
        Ok(out)
    }

    pub fn open_datagram(&self, datagram: &[u8]) -> Result<(PacketHeader, Vec<u8>), ProtocolError> {
        let header = PacketHeader::decode(datagram)?;
        if header.session_id != self.session_id {
            return Err(ProtocolError::SessionMismatch);
        }
        if datagram.len() < HEADER_LEN + AEAD_TAG_LEN {
            return Err(ProtocolError::PacketTooShort {
                expected: HEADER_LEN + AEAD_TAG_LEN,
                actual: datagram.len(),
            });
        }
        let aad = &datagram[..HEADER_LEN];
        let ciphertext = &datagram[HEADER_LEN..];
        let nonce = nonce_from_seq(header.sequence);
        let plaintext = self
            .cipher
            .decrypt(
                &nonce,
                Payload {
                    msg: ciphertext,
                    aad,
                },
            )
            .map_err(|_| ProtocolError::DecryptionFailed)?;
        Ok((header, plaintext))
    }
}

fn nonce_from_seq(sequence: u64) -> Nonce {
    let mut n = [0u8; 12];
    n[4..12].copy_from_slice(&sequence.to_le_bytes());
    Nonce::from(n)
}

/// Long-term Ed25519 device identity used for pairing and trusted-device auth.
#[derive(Clone)]
pub struct DeviceIdentity {
    signing_key: SigningKey,
}

impl DeviceIdentity {
    pub fn generate() -> Self {
        let mut csprng = OsRng;
        Self {
            signing_key: SigningKey::generate(&mut csprng),
        }
    }

    pub fn from_seed(seed: [u8; 32]) -> Self {
        Self {
            signing_key: SigningKey::from_bytes(&seed),
        }
    }

    pub fn to_seed(&self) -> [u8; 32] {
        self.signing_key.to_bytes()
    }

    pub fn public_key_bytes(&self) -> [u8; 32] {
        self.signing_key.verifying_key().to_bytes()
    }

    pub fn fingerprint_short(&self) -> String {
        let digest = Sha256::digest(self.public_key_bytes());
        format!(
            "{:02X}{:02X}-{:02X}{:02X}",
            digest[0], digest[1], digest[2], digest[3]
        )
    }

    pub fn sign(&self, msg: &[u8]) -> [u8; 64] {
        self.signing_key.sign(msg).to_bytes()
    }
}

pub fn verify_device_signature(
    pubkey_bytes: &[u8; 32],
    msg: &[u8],
    sig_bytes: &[u8; 64],
) -> Result<(), ProtocolError> {
    let vk = VerifyingKey::from_bytes(pubkey_bytes).map_err(|_| ProtocolError::InvalidSignature)?;
    let sig = Signature::from_bytes(sig_bytes);
    vk.verify(msg, &sig)
        .map_err(|_| ProtocolError::InvalidSignature)
}

pub struct EphemeralKeypair {
    secret: EphemeralSecret,
    public: X25519Public,
}

impl EphemeralKeypair {
    pub fn generate() -> Self {
        let secret = EphemeralSecret::random_from_rng(OsRng);
        let public = X25519Public::from(&secret);
        Self { secret, public }
    }

    pub fn public_bytes(&self) -> [u8; 32] {
        self.public.to_bytes()
    }

    pub fn derive_session_key(
        self,
        peer_public: [u8; 32],
        session_id: u32,
        transcript_binding: &[u8],
    ) -> [u8; 32] {
        let peer = X25519Public::from(peer_public);
        let shared = self.secret.diffie_hellman(&peer);
        let mut hasher = Sha256::new();
        hasher.update(b"brivexa-v1-session-key");
        hasher.update(shared.as_bytes());
        hasher.update(session_id.to_le_bytes());
        hasher.update(transcript_binding);
        hasher.finalize().into()
    }
}

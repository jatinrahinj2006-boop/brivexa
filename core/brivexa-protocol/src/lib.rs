//! Brivexa versioned wire protocol, AEAD session crypto, anti-replay window,
//! and declarative layout/profile schemas.

pub mod control;
pub mod crypto;
pub mod layout;
pub mod replay;
pub mod schema;
pub mod wire;

use thiserror::Error;

pub const PROTO_VERSION: u8 = 1;
pub const SCHEMA_VERSION: u32 = 1;
pub const MAGIC: [u8; 2] = *b"BX";

#[derive(Debug, Error)]
pub enum ProtocolError {
    #[error("packet too short: expected at least {expected} bytes, got {actual}")]
    PacketTooShort { expected: usize, actual: usize },

    #[error("invalid protocol magic")]
    InvalidMagic,

    #[error("unsupported protocol version: {0}")]
    UnsupportedVersion(u8),

    #[error("unknown packet type: {0}")]
    UnknownPacketType(u8),

    #[error("session id mismatch")]
    SessionMismatch,

    #[error("authenticated decryption failed")]
    DecryptionFailed,

    #[error("encryption failed")]
    EncryptionFailed,

    #[error("replayed or stale sequence number: {0}")]
    ReplayOrStale(u64),

    #[error("non-finite or out-of-range sensor/axis value")]
    InvalidValue,

    #[error("schema validation failed: {0}")]
    SchemaValidation(String),

    #[error("pairing signature verification failed")]
    InvalidSignature,

    #[error("json codec error: {0}")]
    Json(#[from] serde_json::Error),
}

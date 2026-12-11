//! Compact, render-ready layout snapshot exchanged over the control channel.
//!
//! The Android app owns the authoritative controller layout. This snapshot is
//! intentionally permissive (string kind/shape) so it mirrors exactly what the
//! phone renders, including custom layouts, without coupling the desktop to the
//! stricter import/export Schema v1 enums.

use crate::schema::MAX_JSON_IMPORT_BYTES;
use crate::ProtocolError;
use serde::{Deserialize, Serialize};

pub const MAX_SNAPSHOT_WIDGETS: usize = 96;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct LayoutWidgetSnapshot {
    pub id: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub label: String,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    #[serde(default)]
    pub binding: String,
    #[serde(default)]
    pub shape: String,
    #[serde(default)]
    pub color: Option<String>,
    #[serde(default)]
    pub page: u8,
    #[serde(default)]
    pub ps_symbol: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct LayoutSnapshot {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default = "default_orientation")]
    pub orientation: String,
    #[serde(default)]
    pub widgets: Vec<LayoutWidgetSnapshot>,
}

impl LayoutSnapshot {
    /// Parses a snapshot from the phone, applying a small safety cap.
    pub fn parse_json(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() > MAX_JSON_IMPORT_BYTES {
            return Err(ProtocolError::SchemaValidation(
                "layout snapshot exceeds maximum size".into(),
            ));
        }
        let snapshot: Self = serde_json::from_slice(bytes)?;
        if snapshot.widgets.len() > MAX_SNAPSHOT_WIDGETS {
            return Err(ProtocolError::SchemaValidation(format!(
                "layout snapshot exceeds {MAX_SNAPSHOT_WIDGETS} widgets"
            )));
        }
        Ok(snapshot)
    }

    pub fn orientation_is_portrait(&self) -> bool {
        self.orientation.eq_ignore_ascii_case("portrait")
    }
}

fn default_orientation() -> String {
    "landscape".into()
}

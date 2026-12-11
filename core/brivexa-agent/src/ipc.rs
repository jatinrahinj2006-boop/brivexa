use crate::pairing::PendingApproval;
use crate::slots::SlotStatus;
use crate::AgentRuntime;
use brivexa_protocol::wire::PacketType;
use serde::{Deserialize, Serialize};
use std::sync::Arc;
use tokio::sync::watch;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum IpcRequest {
    GetStatus,
    CreatePairingCode,
    ApprovePairing { request_id: String, player_slot: u8 },
    RejectPairing { request_id: String },
    DisconnectSlot { player_slot: u8 },
    IdentifyPlayer { player_slot: u8 },
    RequestSlotLayout { player_slot: u8 },
    SetSlotMotion { player_slot: u8, enabled: bool },
    RevokeDevice { device_id: String },
    ShutdownAgent,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum IpcResponse {
    Status {
        host_name: String,
        tcp_port: u16,
        udp_port: u16,
        dsu_port: u16,
        slots: Vec<SlotStatus>,
        pending_approvals: Vec<PendingApproval>,
    },
    PairingCode {
        code: String,
        ttl_seconds: u64,
    },
    Ok,
    Error {
        message: String,
    },
}

pub async fn handle_ipc_request(
    rt: &Arc<AgentRuntime>,
    req: IpcRequest,
    shutdown_tx: &watch::Sender<bool>,
) -> IpcResponse {
    match req {
        IpcRequest::GetStatus => {
            let slots = rt.slots.lock().await.statuses();
            let pending = rt.pairing.lock().await.pending_approvals();
            IpcResponse::Status {
                host_name: rt.config.host_name.clone(),
                tcp_port: rt.config.tcp_port,
                udp_port: rt.config.udp_port,
                dsu_port: rt.config.dsu_port,
                slots,
                pending_approvals: pending,
            }
        }
        IpcRequest::CreatePairingCode => {
            let code = rt.pairing.lock().await.issue_pairing_code();
            IpcResponse::PairingCode {
                code,
                ttl_seconds: 120,
            }
        }
        IpcRequest::ApprovePairing {
            request_id,
            player_slot,
        } => match rt.pairing.lock().await.approve(&request_id, player_slot) {
            Ok(()) => IpcResponse::Ok,
            Err(message) => IpcResponse::Error { message },
        },
        IpcRequest::RejectPairing { request_id } => {
            match rt
                .pairing
                .lock()
                .await
                .reject(&request_id, "rejected by desktop user")
            {
                Ok(()) => IpcResponse::Ok,
                Err(message) => IpcResponse::Error { message },
            }
        }
        IpcRequest::DisconnectSlot { player_slot } => {
            rt.slots.lock().await.disconnect_slot(player_slot);
            IpcResponse::Ok
        }
        IpcRequest::IdentifyPlayer { player_slot } => {
            let rumble =
                rt.slots
                    .lock()
                    .await
                    .build_rumble_for_slot(player_slot, 55000, 55000, 320);
            if let Some((peer, pkt)) = rumble {
                if let Some(sock) = rt.udp_socket.lock().await.as_ref() {
                    let _ = sock.send_to(&pkt, peer).await;
                }
            }
            IpcResponse::Ok
        }
        IpcRequest::RequestSlotLayout { player_slot } => {
            let datagram = rt.slots.lock().await.control_datagram_for_slot(
                player_slot,
                PacketType::LayoutRequest,
                &[],
            );
            if let Some((packet, peer)) = datagram {
                if let Some(sock) = rt.udp_socket.lock().await.as_ref() {
                    let _ = sock.send_to(&packet, peer).await;
                }
            }
            IpcResponse::Ok
        }
        IpcRequest::SetSlotMotion {
            player_slot,
            enabled,
        } => {
            rt.slots
                .lock()
                .await
                .set_motion_enabled(player_slot, enabled);
            IpcResponse::Ok
        }
        IpcRequest::RevokeDevice { device_id } => {
            rt.trusted.lock().await.revoke(&device_id);
            IpcResponse::Ok
        }
        IpcRequest::ShutdownAgent => {
            let _ = shutdown_tx.send(true);
            IpcResponse::Ok
        }
    }
}

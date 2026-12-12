pub mod ipc;
pub mod pairing;
pub mod platform;
pub mod slots;
pub mod watcher;

use crate::pairing::{PairingManager, TrustedDeviceStore};
use crate::slots::SlotManager;
use brivexa_outputs::dsu::{run_dsu_server, DsuSharedState};
use brivexa_protocol::control::ControlMessage;
use brivexa_protocol::crypto::{
    verify_device_signature, DeviceIdentity, EphemeralKeypair, SessionCipher,
};
use brivexa_protocol::layout::LayoutSnapshot;
use brivexa_protocol::wire::PacketType;
use brivexa_protocol::PROTO_VERSION;
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream, UdpSocket};
use tokio::sync::{watch, Mutex};
use tracing::{info, warn};

async fn serve_ipc_connection<S>(rt: Arc<AgentRuntime>, shutdown_tx: watch::Sender<bool>, stream: S)
where
    S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    let (reader, mut writer) = tokio::io::split(stream);
    let mut lines = BufReader::new(reader).lines();
    while let Ok(Some(line)) = lines.next_line().await {
        let response = match serde_json::from_str::<crate::ipc::IpcRequest>(&line) {
            Ok(request) => crate::ipc::handle_ipc_request(&rt, request, &shutdown_tx).await,
            Err(error) => crate::ipc::IpcResponse::Error {
                message: error.to_string(),
            },
        };
        if let Ok(mut output) = serde_json::to_vec(&response) {
            output.push(b'\n');
            if writer.write_all(&output).await.is_err() {
                break;
            }
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgentConfig {
    pub host_name: String,
    pub tcp_port: u16,
    pub udp_port: u16,
    pub dsu_port: u16,
    pub watchdog_timeout_ms: u64,
    pub config_dir: PathBuf,
    /// Override the per-user IPC socket path. `None` uses
    /// [`default_ipc_socket_path`]. Tests must set a unique path so they never
    /// unlink the socket of a live production agent.
    #[cfg(unix)]
    #[serde(default)]
    pub ipc_socket_path: Option<PathBuf>,
}

impl Default for AgentConfig {
    fn default() -> Self {
        let config_dir = default_config_dir();
        Self {
            host_name: "Brivexa-PC".into(),
            tcp_port: 42580,
            udp_port: 42581,
            dsu_port: 26760,
            watchdog_timeout_ms: 200,
            config_dir,
            #[cfg(unix)]
            ipc_socket_path: None,
        }
    }
}

pub fn default_config_dir() -> PathBuf {
    if let Ok(xdg) = std::env::var("XDG_CONFIG_HOME") {
        PathBuf::from(xdg).join("brivexa")
    } else if let Ok(home) = std::env::var("HOME") {
        PathBuf::from(home).join(".config").join("brivexa")
    } else {
        PathBuf::from(".brivexa")
    }
}

pub struct AgentRuntime {
    pub config: AgentConfig,
    pub host_identity: DeviceIdentity,
    pub pairing: Mutex<PairingManager>,
    pub trusted: Mutex<TrustedDeviceStore>,
    pub slots: Mutex<SlotManager>,
    pub dsu: DsuSharedState,
    pub udp_socket: Mutex<Option<Arc<UdpSocket>>>,
}

impl AgentRuntime {
    pub fn new(config: AgentConfig) -> Self {
        let trusted =
            TrustedDeviceStore::load_or_default(&config.config_dir.join("trusted_devices.json"));
        let host_identity = load_or_create_identity(&config.config_dir.join("host_identity.key"));
        let dsu = DsuSharedState::default();
        let slots = SlotManager::new(dsu.clone());
        Self {
            config,
            host_identity,
            pairing: Mutex::new(PairingManager::new()),
            trusted: Mutex::new(trusted),
            slots: Mutex::new(slots),
            dsu,
            udp_socket: Mutex::new(None),
        }
    }

    pub async fn run_until_shutdown(
        self: Arc<Self>,
        shutdown_tx: watch::Sender<bool>,
        mut shutdown_rx: watch::Receiver<bool>,
    ) -> std::io::Result<()> {
        let tcp_addr = format!("0.0.0.0:{}", self.config.tcp_port);
        let udp_addr = format!("0.0.0.0:{}", self.config.udp_port);
        let dsu_addr = format!("0.0.0.0:{}", self.config.dsu_port);

        let tcp_listener = TcpListener::bind(&tcp_addr).await?;
        let udp_socket = Arc::new(UdpSocket::bind(&udp_addr).await?);
        *self.udp_socket.lock().await = Some(udp_socket.clone());
        info!("brivexa-agent listening TCP {tcp_addr}, UDP {udp_addr}, DSU {dsu_addr}");

        let dsu_state = self.dsu.clone();
        tokio::spawn(async move {
            if let Err(e) = run_dsu_server(&dsu_addr, dsu_state).await {
                warn!("DSU server stopped: {e}");
            }
        });

        // Instant LAN discovery responder (UDP tcp_port + 2 = 42582): works across Ethernet <-> Wi-Fi
        if self.config.tcp_port >= 1024 {
            let disc_port = self.config.tcp_port + 2;
            let disc_host = self.config.host_name.clone();
            let disc_tcp = self.config.tcp_port;
            let disc_udp = self.config.udp_port;
            let mut disc_shutdown = shutdown_rx.clone();
            if let Ok(disc_sock) = UdpSocket::bind(format!("0.0.0.0:{disc_port}")).await {
                let _ = disc_sock.set_broadcast(true);
                info!("brivexa-agent LAN discovery listening UDP 0.0.0.0:{disc_port}");
                let reply_json = serde_json::json!({
                    "service": "brivexa",
                    "host_name": disc_host,
                    "tcp_port": disc_tcp,
                    "udp_port": disc_udp,
                })
                .to_string();
                tokio::spawn(async move {
                    let mut buf = [0u8; 128];
                    loop {
                        tokio::select! {
                            res = disc_sock.recv_from(&mut buf) => {
                                if let Ok((len, peer)) = res {
                                    if &buf[..len] == b"BRIVEXA_DISCOVER" {
                                        let _ = disc_sock.send_to(reply_json.as_bytes(), peer).await;
                                    }
                                }
                            }
                            _ = disc_shutdown.changed() => {
                                if *disc_shutdown.borrow() {
                                    break;
                                }
                            }
                        }
                    }
                });
            }
        }

        let watchdog_rt = self.clone();
        let mut watchdog_shutdown = shutdown_rx.clone();
        let timeout = Duration::from_millis(self.config.watchdog_timeout_ms);
        tokio::spawn(async move {
            let mut interval = tokio::time::interval(Duration::from_millis(50));
            loop {
                tokio::select! {
                    _ = interval.tick() => {
                        let mut slots = watchdog_rt.slots.lock().await;
                        slots.tick_watchdogs(timeout);
                    }
                    _ = watchdog_shutdown.changed() => {
                        if *watchdog_shutdown.borrow() {
                            break;
                        }
                    }
                }
            }
        });

        let udp_rt = self.clone();
        let udp_sock_rx = udp_socket.clone();
        let mut udp_shutdown = shutdown_rx.clone();
        tokio::spawn(async move {
            // Large enough for a full controller-layout snapshot (custom layouts
            // can easily exceed the classic 512-byte input packet size).
            let mut buf = [0u8; 65536];
            loop {
                tokio::select! {
                    res = udp_sock_rx.recv_from(&mut buf) => {
                        if let Ok((len, peer)) = res {
                            udp_rt.handle_udp_packet(&buf[..len], peer, &udp_sock_rx).await;
                        }
                    }
                    _ = udp_shutdown.changed() => {
                        if *udp_shutdown.borrow() {
                            break;
                        }
                    }
                }
            }
        });

        #[cfg(unix)]
        {
            let ipc_rt = self.clone();
            let ipc_tx = shutdown_tx.clone();
            let mut ipc_stop = shutdown_rx.clone();
            let sock_path = self
                .config
                .ipc_socket_path
                .clone()
                .unwrap_or_else(default_ipc_socket_path);
            if let Some(parent) = sock_path.parent() {
                let _ = std::fs::create_dir_all(parent);
            }
            // Never steal the socket of an agent that is still serving it
            // (e.g. a second instance or a test run). Only remove a stale file
            // left behind by a crashed process.
            if sock_path.exists() && std::os::unix::net::UnixStream::connect(&sock_path).is_ok() {
                warn!(
                    "another brivexa-agent is already listening on {}; not starting a second IPC server",
                    sock_path.display()
                );
                return Ok(());
            }
            let _ = std::fs::remove_file(&sock_path);
            if let Ok(listener) = tokio::net::UnixListener::bind(&sock_path) {
                info!("brivexa-agent IPC listening on {}", sock_path.display());
                tokio::spawn(async move {
                    loop {
                        tokio::select! {
                            res = listener.accept() => {
                                if let Ok((stream, _)) = res {
                                    let rt_conn = ipc_rt.clone();
                                    let tx = ipc_tx.clone();
                                    tokio::spawn(serve_ipc_connection(rt_conn, tx, stream));
                                }
                            }
                            _ = ipc_stop.changed() => {
                                if *ipc_stop.borrow() {
                                    let _ = std::fs::remove_file(&sock_path);
                                    break;
                                }
                            }
                        }
                    }
                });
            }
        }

        #[cfg(windows)]
        {
            let ipc_rt = self.clone();
            let ipc_tx = shutdown_tx.clone();
            let mut ipc_stop = shutdown_rx.clone();
            let pipe_name = default_ipc_pipe_name();
            tokio::spawn(async move {
                let mut first_pipe_instance = true;
                loop {
                    let pipe = match tokio::net::windows::named_pipe::ServerOptions::new()
                        .first_pipe_instance(first_pipe_instance)
                        .create(pipe_name)
                    {
                        Ok(pipe) => pipe,
                        Err(error) => {
                            warn!("brivexa-agent could not create IPC pipe {pipe_name}: {error}");
                            break;
                        }
                    };
                    first_pipe_instance = false;

                    let connection = tokio::select! {
                        result = pipe.connect() => Some(result),
                        result = ipc_stop.changed() => {
                            if result.is_err() || *ipc_stop.borrow() {
                                None
                            } else {
                                continue;
                            }
                        }
                    };

                    match connection {
                        Some(Ok(())) => {
                            let rt_conn = ipc_rt.clone();
                            let tx = ipc_tx.clone();
                            tokio::spawn(serve_ipc_connection(rt_conn, tx, pipe));
                        }
                        Some(Err(error)) => {
                            warn!("brivexa-agent IPC pipe connection failed: {error}");
                        }
                        None => break,
                    }
                }
            });
        }

        loop {
            tokio::select! {
                res = tcp_listener.accept() => {
                    if let Ok((stream, peer)) = res {
                        let rt = self.clone();
                        tokio::spawn(async move {
                            if let Err(e) = rt.handle_tcp_client(stream, peer).await {
                                warn!("TCP session {peer} ended: {e}");
                            }
                        });
                    }
                }
                _ = shutdown_rx.changed() => {
                    if *shutdown_rx.borrow() {
                        info!("shutting down brivexa-agent: neutralizing all player outputs");
                        let mut slots = self.slots.lock().await;
                        slots.neutralize_all();
                        break;
                    }
                }
            }
        }
        Ok(())
    }

    pub async fn handle_udp_packet(&self, datagram: &[u8], peer: SocketAddr, socket: &UdpSocket) {
        let mut slots = self.slots.lock().await;
        if let Some((packet_type, payload, cipher, seq)) =
            slots.process_udp_datagram(datagram, peer)
        {
            match packet_type {
                PacketType::Ping if payload.len() == 24 => {
                    let now_us = now_unix_us();
                    let mut resp = [0u8; 24];
                    resp[0..8].copy_from_slice(&payload[0..8]);
                    resp[8..16].copy_from_slice(&now_us.to_le_bytes());
                    resp[16..24].copy_from_slice(&now_us.to_le_bytes());
                    if let Ok(sealed) = cipher.seal_datagram(PacketType::Pong, seq, &resp) {
                        let _ = socket.send_to(&sealed, peer).await;
                    }
                }
                PacketType::LayoutSync => {
                    if let Ok(layout) = LayoutSnapshot::parse_json(&payload) {
                        slots.set_layout_for_session(cipher.session_id(), layout);
                    }
                }
                _ => {}
            }
        }
    }

    async fn handle_tcp_client(
        &self,
        mut stream: TcpStream,
        peer: SocketAddr,
    ) -> Result<(), String> {
        let msg = read_control_frame(&mut stream).await?;
        match msg {
            ControlMessage::PairHello {
                proto_ver,
                device_id,
                device_name,
                ed25519_pubkey,
                x25519_ephemeral,
                has_gyro,
                has_accel,
                layout_id,
                layout,
            } => {
                if proto_ver != PROTO_VERSION {
                    let _ = write_control_frame(
                        &mut stream,
                        &ControlMessage::Error {
                            code: "unsupported_version".into(),
                            message: format!("expected protocol v{PROTO_VERSION}"),
                        },
                    )
                    .await;
                    return Err("incompatible protocol version".into());
                }

                let host_ephem = EphemeralKeypair::generate();
                let host_ephem_pub = host_ephem.public_bytes();
                let sas_code = self.host_identity.fingerprint_short();
                write_control_frame(
                    &mut stream,
                    &ControlMessage::PairChallenge {
                        proto_ver: PROTO_VERSION,
                        host_name: self.config.host_name.clone(),
                        host_ed25519_pubkey: self.host_identity.public_key_bytes(),
                        host_x25519_ephemeral: host_ephem_pub,
                        sas_code,
                    },
                )
                .await?;

                let verify = read_control_frame(&mut stream).await?;
                let ControlMessage::PairVerify {
                    otp_hmac_or_code,
                    signature,
                } = verify
                else {
                    return Err("expected PairVerify".into());
                };

                let sig_arr: [u8; 64] = signature
                    .try_into()
                    .map_err(|_| "invalid signature length".to_string())?;
                verify_device_signature(&ed25519_pubkey, otp_hmac_or_code.as_bytes(), &sig_arr)
                    .map_err(|e| e.to_string())?;

                let approved_slot = {
                    let mut pairing = self.pairing.lock().await;
                    pairing.verify_otp_and_request_approval(
                        device_id.clone(),
                        device_name.clone(),
                        ed25519_pubkey,
                        has_gyro,
                        has_accel,
                        &otp_hmac_or_code,
                    )?
                };

                // Wait for explicit desktop approval (polling notification cleanly with timeout)
                let decision = {
                    let mut waited = 0;
                    loop {
                        {
                            let mut pairing = self.pairing.lock().await;
                            if let Some(dec) = pairing.take_decision(&approved_slot) {
                                break Some(dec);
                            }
                        }
                        if waited >= 60_000 {
                            break None;
                        }
                        tokio::time::sleep(Duration::from_millis(100)).await;
                        waited += 100;
                    }
                };

                match decision {
                    Some(Ok(player_slot)) => {
                        let session_id: u32 = rand::random();
                        let key = host_ephem.derive_session_key(
                            x25519_ephemeral,
                            session_id,
                            otp_hmac_or_code.as_bytes(),
                        );
                        {
                            let mut trusted = self.trusted.lock().await;
                            trusted.upsert_device(
                                device_id.clone(),
                                device_name.clone(),
                                ed25519_pubkey,
                                has_gyro,
                                has_accel,
                            );
                        }
                        {
                            let mut slots = self.slots.lock().await;
                            slots.attach_session(
                                player_slot,
                                device_id,
                                device_name,
                                SessionCipher::new(session_id, &key),
                            )?;
                            slots.set_layout(player_slot, layout_id, layout);
                        }
                        write_control_frame(
                            &mut stream,
                            &ControlMessage::PairResult {
                                approved: true,
                                session_id,
                                udp_port: self.config.udp_port,
                                player_slot: Some(player_slot),
                                reason: None,
                            },
                        )
                        .await?;
                        // Keep TCP open for USB ADB Reverse encapsulated input fallback
                        self.run_tcp_input_fallback(&mut stream, peer).await;
                    }
                    Some(Err(reason)) => {
                        write_control_frame(
                            &mut stream,
                            &ControlMessage::PairResult {
                                approved: false,
                                session_id: 0,
                                udp_port: 0,
                                player_slot: None,
                                reason: Some(reason),
                            },
                        )
                        .await?;
                    }
                    None => {
                        write_control_frame(
                            &mut stream,
                            &ControlMessage::PairResult {
                                approved: false,
                                session_id: 0,
                                udp_port: 0,
                                player_slot: None,
                                reason: Some("desktop approval timed out".into()),
                            },
                        )
                        .await?;
                    }
                }
            }
            ControlMessage::ReconnectHello {
                proto_ver,
                device_id,
                x25519_ephemeral,
                timestamp_us,
                signature,
                layout_id,
                layout,
            } => {
                if proto_ver != PROTO_VERSION {
                    return Err("unsupported protocol version".into());
                }
                let trusted_dev = {
                    let trusted = self.trusted.lock().await;
                    trusted.get(&device_id).cloned()
                };
                let Some(dev) = trusted_dev else {
                    write_control_frame(
                        &mut stream,
                        &ControlMessage::ReconnectAck {
                            accepted: false,
                            session_id: 0,
                            udp_port: 0,
                            player_slot: 0,
                            host_x25519_ephemeral: [0u8; 32],
                            reason: Some("device is not trusted or was revoked".into()),
                        },
                    )
                    .await?;
                    return Ok(());
                };
                let sig_arr: [u8; 64] = signature
                    .try_into()
                    .map_err(|_| "invalid signature".to_string())?;
                let mut signed_msg = Vec::from(device_id.as_bytes());
                signed_msg.extend_from_slice(&x25519_ephemeral);
                signed_msg.extend_from_slice(&timestamp_us.to_le_bytes());
                verify_device_signature(&dev.ed25519_pubkey, &signed_msg, &sig_arr)
                    .map_err(|e| e.to_string())?;

                let session_id: u32 = rand::random();
                let host_ephem = EphemeralKeypair::generate();
                let host_ephem_pub = host_ephem.public_bytes();
                let key = host_ephem.derive_session_key(
                    x25519_ephemeral,
                    session_id,
                    &timestamp_us.to_le_bytes(),
                );
                let mut slots = self.slots.lock().await;
                let assigned_slot = slots
                    .find_free_or_device_slot(&device_id)
                    .ok_or("all 4 player slots busy")?;
                slots.attach_session(
                    assigned_slot,
                    dev.device_id,
                    dev.device_name,
                    SessionCipher::new(session_id, &key),
                )?;
                slots.set_layout(assigned_slot, layout_id, layout);

                write_control_frame(
                    &mut stream,
                    &ControlMessage::ReconnectAck {
                        accepted: true,
                        session_id,
                        udp_port: self.config.udp_port,
                        player_slot: assigned_slot,
                        host_x25519_ephemeral: host_ephem_pub,
                        reason: None,
                    },
                )
                .await?;
                self.run_tcp_input_fallback(&mut stream, peer).await;
            }
            _ => {
                return Err("unexpected initial control message".into());
            }
        }
        Ok(())
    }

    /// Reads length-prefixed encrypted `BrivexaUdpFrame` packets over TCP (used by USB ADB Reverse mode).
    async fn run_tcp_input_fallback(&self, stream: &mut TcpStream, peer: SocketAddr) {
        let mut len_buf = [0u8; 4];
        while stream.read_exact(&mut len_buf).await.is_ok() {
            let len = u32::from_be_bytes(len_buf) as usize;
            if len == 0 || len > 1024 * 1024 {
                break;
            }
            let mut datagram = vec![0u8; len];
            if stream.read_exact(&mut datagram).await.is_err() {
                break;
            }
            let resp = {
                let mut slots = self.slots.lock().await;
                if let Some((packet_type, payload, cipher, seq)) =
                    slots.process_udp_datagram(&datagram, peer)
                {
                    match packet_type {
                        PacketType::Ping if payload.len() == 24 => {
                            let now_us = now_unix_us();
                            let mut p = [0u8; 24];
                            p[0..8].copy_from_slice(&payload[0..8]);
                            p[8..16].copy_from_slice(&now_us.to_le_bytes());
                            p[16..24].copy_from_slice(&now_us.to_le_bytes());
                            cipher.seal_datagram(PacketType::Pong, seq, &p).ok()
                        }
                        PacketType::LayoutSync => {
                            if let Ok(layout) = LayoutSnapshot::parse_json(&payload) {
                                slots.set_layout_for_session(cipher.session_id(), layout);
                            }
                            None
                        }
                        _ => None,
                    }
                } else {
                    None
                }
            };
            if let Some(pong_bytes) = resp {
                let l = (pong_bytes.len() as u32).to_be_bytes();
                if stream.write_all(&l).await.is_err()
                    || stream.write_all(&pong_bytes).await.is_err()
                {
                    break;
                }
            }
        }
    }
}

fn load_or_create_identity(path: &PathBuf) -> DeviceIdentity {
    if let Ok(bytes) = std::fs::read(path) {
        if bytes.len() == 32 {
            let mut seed = [0u8; 32];
            seed.copy_from_slice(&bytes);
            return DeviceIdentity::from_seed(seed);
        }
    }
    let id = DeviceIdentity::generate();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, id.to_seed());
    id
}

async fn read_control_frame(stream: &mut TcpStream) -> Result<ControlMessage, String> {
    let mut len_buf = [0u8; 4];
    stream
        .read_exact(&mut len_buf)
        .await
        .map_err(|e| e.to_string())?;
    let len = u32::from_be_bytes(len_buf) as usize;
    if len == 0 || len > 512 * 1024 {
        return Err("control frame size out of bounds".into());
    }
    let mut payload = vec![0u8; len];
    stream
        .read_exact(&mut payload)
        .await
        .map_err(|e| e.to_string())?;
    serde_json::from_slice(&payload).map_err(|e| e.to_string())
}

async fn write_control_frame(stream: &mut TcpStream, msg: &ControlMessage) -> Result<(), String> {
    let payload = serde_json::to_vec(msg).map_err(|e| e.to_string())?;
    let len = (payload.len() as u32).to_be_bytes();
    stream.write_all(&len).await.map_err(|e| e.to_string())?;
    stream
        .write_all(&payload)
        .await
        .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn now_unix_us() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_micros() as u64)
        .unwrap_or(0)
}

#[cfg(unix)]
pub fn default_ipc_socket_path() -> PathBuf {
    if let Ok(rt_dir) = std::env::var("XDG_RUNTIME_DIR") {
        PathBuf::from(rt_dir).join("brivexa-agent.sock")
    } else {
        std::env::temp_dir().join("brivexa-agent.sock")
    }
}

#[cfg(windows)]
pub fn default_ipc_pipe_name() -> &'static str {
    r"\\.\pipe\brivexa-agent"
}

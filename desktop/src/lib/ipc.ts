import { invoke } from "@tauri-apps/api/core";

export interface LayoutWidgetSnapshot {
  id: string;
  kind?: string;
  label?: string;
  x: number;
  y: number;
  width: number;
  height: number;
  binding?: string;
  shape?: string;
  color?: string | null;
  page?: number;
  ps_symbol?: string | null;
}

export interface LayoutSnapshot {
  id: string;
  name: string;
  orientation: string;
  widgets: LayoutWidgetSnapshot[];
}

export interface SlotStatus {
  player_slot: number;
  connected: boolean;
  device_id: string | null;
  device_name: string | null;
  profile_id: string;
  layout_id: string | null;
  layout: LayoutSnapshot | null;
  packets_received: number;
  packets_dropped: number;
  battery_pct: number | null;
  adapter_ready: boolean;
  adapter_detail: string;
  last_rtt_ms: number | null;
  jitter_ms: number | null;
  live_buttons: number;
  live_lx: number;
  live_ly: number;
  live_rx: number;
  live_ry: number;
  live_gyro: [number, number, number];
  live_accel: [number, number, number];
  motion_active: boolean;
  motion_rotation: number;
  motion_enabled: boolean;
}

export interface PendingApproval {
  request_id: string;
  device_id: string;
  device_name: string;
  has_gyro: boolean;
  has_accel: boolean;
}

export interface AgentStatusResponse {
  op: "status";
  host_name: string;
  tcp_port: number;
  udp_port: number;
  dsu_port: number;
  slots: SlotStatus[];
  pending_approvals: PendingApproval[];
}

export interface PairingCodeResponse {
  op: "pairing_code";
  code: string;
  ttl_seconds: number;
}

export interface VirtualGamepad {
  name: string;
  event_nodes: string[];
}

export interface SnapJoystickStatus {
  snap: string;
  connected: boolean;
  emulator: boolean;
}

export interface SystemHealth {
  os: string;
  uinput_accessible: boolean;
  uinput_detail: string;
  lan_ips: string[];
  virtual_gamepads: VirtualGamepad[];
  snap_joystick: SnapJoystickStatus[];
}

export function isTauriRuntime(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
}

export async function fetchAgentStatus(): Promise<AgentStatusResponse | null> {
  if (!isTauriRuntime()) return null;
  return await invoke<AgentStatusResponse>("agent_status");
}

export async function createPairingCode(): Promise<PairingCodeResponse | null> {
  if (!isTauriRuntime()) return null;
  return await invoke<PairingCodeResponse>("create_pairing_code");
}

export async function approvePairing(requestId: string, playerSlot: number): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("approve_pairing", { requestId, playerSlot });
}

export async function rejectPairing(requestId: string): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("reject_pairing", { requestId });
}

export async function disconnectSlot(playerSlot: number): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("disconnect_slot", { playerSlot });
}

export async function identifyPlayer(playerSlot: number): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("identify_player", { playerSlot });
}

export async function requestSlotLayout(playerSlot: number): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("request_slot_layout", { playerSlot });
}

export async function setSlotMotion(playerSlot: number, enabled: boolean): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("set_slot_motion", { playerSlot, enabled });
}

export async function pauseAllSlots(): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("pause_all_slots");
}

export async function scanRunningProcesses(): Promise<string[]> {
  if (!isTauriRuntime()) return [];
  return await invoke<string[]>("scan_running_processes");
}

export async function fetchSystemHealth(): Promise<SystemHealth | null> {
  if (!isTauriRuntime()) return null;
  return await invoke<SystemHealth>("check_system_health");
}

export async function grantSnapJoystick(snap: string): Promise<string> {
  if (!isTauriRuntime()) return "Run in Tauri";
  return await invoke<string>("grant_snap_joystick", { snap });
}

export async function restartAgent(): Promise<void> {
  if (!isTauriRuntime()) return;
  await invoke("restart_agent");
}

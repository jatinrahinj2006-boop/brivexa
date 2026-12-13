import { useEffect, useRef, useState } from "react";
import {
  Activity,
  Compass,
  Cpu,
  Gamepad2,
  Globe,
  HelpCircle,
  Layers,
  LayoutDashboard,
  Library,
  MonitorSmartphone,
  Settings,
  ShieldCheck,
  SlidersHorizontal,
  type LucideIcon,
} from "lucide-react";
import brivexaMark from "./assets/brivexa-mark.png";
import ControllerStudioView from "./components/ControllerStudioView";
import EquippedLayoutMirror from "./components/EquippedLayoutMirror";
import GamepadVisualizer from "./components/GamepadVisualizer";
import GyroViewer from "./components/GyroViewer";
import QrCodeBox from "./components/QrCodeBox";
import {
  approvePairing,
  createPairingCode,
  disconnectSlot,
  fetchAgentStatus,
  fetchSystemHealth,
  grantSnapJoystick,
  identifyPlayer,
  isTauriRuntime,
  pauseAllSlots,
  rejectPairing,
  requestSlotLayout,
  restartAgent,
  scanRunningProcesses,
  setSlotMotion,
  type AgentStatusResponse,
  type SystemHealth,
} from "./lib/ipc";

type NavId =
  | "dashboard"
  | "devices"
  | "controller_manager"
  | "game_library"
  | "profiles"
  | "controller_studio"
  | "motion_center"
  | "emulator_center"
  | "driver_center"
  | "diagnostics"
  | "community"
  | "settings"
  | "help";

type ThemePref = "system" | "dark" | "light";
type ExperienceMode = "beginner" | "advanced";

const SLOT_COLORS = ["#3B82F6", "#E11D48", "#22C55E", "#F59E0B"];

const TABS: { id: NavId; label: string; icon: LucideIcon; advancedOnly?: boolean }[] = [
  { id: "dashboard", label: "Lobby", icon: LayoutDashboard },
  { id: "devices", label: "Pair", icon: MonitorSmartphone },
  { id: "controller_manager", label: "Controller", icon: Gamepad2 },
  { id: "game_library", label: "Games", icon: Library },
  { id: "profiles", label: "Profiles", icon: SlidersHorizontal, advancedOnly: true },
  { id: "controller_studio", label: "Studio", icon: Layers, advancedOnly: true },
  { id: "motion_center", label: "Motion", icon: Compass, advancedOnly: true },
  { id: "emulator_center", label: "Emulators", icon: Cpu, advancedOnly: true },
  { id: "driver_center", label: "Drivers", icon: ShieldCheck, advancedOnly: true },
  { id: "diagnostics", label: "Diagnostics", icon: Activity, advancedOnly: true },
  { id: "community", label: "Community", icon: Globe },
  { id: "settings", label: "Settings", icon: Settings },
  { id: "help", label: "Help", icon: HelpCircle },
];

export default function App() {
  const [nav, setNav] = useState<NavId>("dashboard");
  const [selectedSlot, setSelectedSlot] = useState<number>(1);
  const [themePref, setThemePref] = useState<ThemePref>("system");
  const [mode, setMode] = useState<ExperienceMode>("beginner");
  const [pairingOtp, setPairingOtp] = useState<string>("—");
  const [agentStatus, setAgentStatus] = useState<AgentStatusResponse | null>(null);
  const [sysHealth, setSysHealth] = useState<SystemHealth | null>(null);
  const [ipcError, setIpcError] = useState<string | null>(null);
  const [approvalSlot, setApprovalSlot] = useState<Record<string, number>>({});
  const [statusRefreshing, setStatusRefreshing] = useState(false);
  const [lastRefresh, setLastRefresh] = useState<string | null>(null);
  const [gyroBusy, setGyroBusy] = useState(false);

  const [deadzone, setDeadzone] = useState(8);
  const [antiDeadzone, setAntiDeadzone] = useState(0);
  const [squareProjection, setSquareProjection] = useState(true);
  const [motionMode, setMotionMode] = useState("dsu_passthrough");
  const [gyroSens, setGyroSens] = useState(1.5);
  const [games, setGames] = useState<{ id: string; name: string; path: string; profile: string }[]>(() => {
    try {
      const raw = localStorage.getItem("brivexa_games_v1");
      return raw ? JSON.parse(raw) : [];
    } catch {
      return [];
    }
  });
  const [newGameName, setNewGameName] = useState("");
  const [newGamePath, setNewGamePath] = useState("");
  const [runningProcs, setRunningProcs] = useState<string[]>([]);
  const [diagNote, setDiagNote] = useState<string | null>(null);
  const [snapBusy, setSnapBusy] = useState<string | null>(null);
  const [healthNote, setHealthNote] = useState<string | null>(null);
  const railRef = useRef<HTMLElement | null>(null);
  const dragState = useRef({ active: false, startX: 0, scrollLeft: 0, moved: false });
  const [isDraggingRail, setIsDraggingRail] = useState(false);

  useEffect(() => {
    const mq = window.matchMedia("(prefers-color-scheme: dark)");
    const apply = () => {
      const resolved = themePref === "system" ? (mq.matches ? "dark" : "light") : themePref;
      document.documentElement.setAttribute("data-theme", resolved);
    };
    apply();
    mq.addEventListener("change", apply);
    return () => mq.removeEventListener("change", apply);
  }, [themePref]);

  useEffect(() => {
    if (mode === "beginner") {
      const current = TABS.find((t) => t.id === nav);
      if (current?.advancedOnly) setNav("dashboard");
    }
  }, [mode, nav]);

  // Keep a fresh 6-digit code in the Pair QR so scanning it can connect in one
  // step. The code is embedded in the QR and validated by the agent as usual.
  useEffect(() => {
    if (nav !== "devices") return;
    let active = true;
    const issue = async () => {
      try {
        const res = await createPairingCode();
        if (active && res) setPairingOtp(res.code);
      } catch (e) {
        if (active) setIpcError(String(e));
      }
    };
    issue();
    const timer = setInterval(issue, 100_000);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, [nav]);

  useEffect(() => {
    let active = true;
    let polling = false;
    const poll = async () => {
      if (polling) return;
      polling = true;
      try {
        const st = await fetchAgentStatus();
        if (active) {
          setAgentStatus(st);
          setIpcError(null);
        }
      } catch (e) {
        if (active) setIpcError(String(e));
      } finally {
        polling = false;
      }
    };
    poll();
    fetchSystemHealth().then((h) => active && setSysHealth(h)).catch(() => {});
    const timer = setInterval(poll, 120);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, []);

  const refreshSystemHealth = async () => {
    try {
      const health = await fetchSystemHealth();
      if (health) setSysHealth(health);
    } catch (e) {
      setIpcError(String(e));
    }
  };

  const handleGrantSnapJoystick = async (snap: string) => {
    setSnapBusy(snap);
    setHealthNote(null);
    try {
      const message = await grantSnapJoystick(snap);
      setHealthNote(message);
      await refreshSystemHealth();
    } catch (e) {
      setHealthNote(String(e));
    } finally {
      setSnapBusy(null);
    }
  };

  const slots =
    agentStatus?.slots ??
    [1, 2, 3, 4].map((n) => ({
      player_slot: n,
      connected: false,
      device_id: null,
      device_name: null,
      profile_id: "default_gamepad",
      layout_id: null,
      layout: null,
      packets_received: 0,
      packets_dropped: 0,
      battery_pct: null,
      adapter_ready: false,
      adapter_detail: isTauriRuntime() ? "Awaiting agent..." : "Preview",
      last_rtt_ms: null,
      jitter_ms: null,
      live_buttons: 0,
      live_lx: 0,
      live_ly: 0,
      live_rx: 0,
      live_ry: 0,
      live_gyro: [0, 0, 0] as [number, number, number],
      live_accel: [0, 0, 0] as [number, number, number],
      motion_active: false,
      motion_rotation: 0,
      motion_enabled: true,
    }));

  const connectedSlots = slots.filter((s) => s.connected);
  const activeSlotObj =
    slots.find((s) => s.player_slot === selectedSlot && s.connected) ??
    connectedSlots[0] ??
    null;

  const disconnectedAdapters = agentStatus ? slots.filter((s) => !s.adapter_ready) : [];
  const blockedEmulatorSnaps = (sysHealth?.snap_joystick ?? []).filter(
    (s) => s.emulator && !s.connected,
  );
  const missingVirtualPads =
    sysHealth != null &&
    sysHealth.os === "linux" &&
    sysHealth.uinput_accessible &&
    sysHealth.virtual_gamepads.length === 0;

  const visibleTabs = TABS.filter((t) => mode === "advanced" || !t.advancedOnly);

  const gyroEnabled =
    connectedSlots.length > 0 && connectedSlots.every((s) => s.motion_enabled);
  const gyroMixed =
    connectedSlots.some((s) => s.motion_enabled) && !gyroEnabled;
  const toggleGyro = async () => {
    const targets = slots.filter((s) => s.connected);
    if (targets.length === 0 || gyroBusy) return;
    const next = !targets.every((s) => s.motion_enabled);
    setGyroBusy(true);
    try {
      await Promise.all(
        targets.map((s) => setSlotMotion(s.player_slot, next)),
      );
      const st = await fetchAgentStatus();
      if (st) {
        setAgentStatus(st);
        setIpcError(null);
      }
    } catch (e) {
      setIpcError(String(e));
    } finally {
      setGyroBusy(false);
    }
  };

  const handleGenerateOtp = async () => {
    try {
      const res = await createPairingCode();
      setPairingOtp(res ? res.code : "Launch via Tauri");
    } catch (e) {
      setIpcError(String(e));
    }
  };

  const refreshControllerStatus = async () => {
    setStatusRefreshing(true);
    try {
      // Ask every connected phone to resend its currently equipped layout.
      // Forcing the resend (instead of only asking slots with no layout) makes
      // Refresh reliable after switching presets, edited layouts or custom
      // controllers on the phone.
      const targets = slots.filter((s) => s.connected);
      for (const target of targets) {
        try {
          await requestSlotLayout(target.player_slot);
        } catch {
          // Older agents may not support the request packet; status still refreshes.
        }
      }
      if (targets.length > 0) {
        await new Promise((resolve) => setTimeout(resolve, 260));
      }

      const st = await fetchAgentStatus();
      if (st) {
        setAgentStatus(st);
        setIpcError(null);
        // Follow the phone that actually reported an equipped layout so the
        // Controller tab always mirrors the controller chosen on the device.
        const withLayout = st.slots.filter(
          (s) => s.connected && s.layout && (s.layout.widgets?.length ?? 0) > 0,
        );
        const current = st.slots.find((s) => s.player_slot === selectedSlot && s.connected);
        const currentHasLayout = Boolean(current?.layout && (current.layout.widgets?.length ?? 0) > 0);
        if (withLayout.length > 0 && !currentHasLayout) {
          setSelectedSlot(withLayout[0].player_slot);
        }
      }
      setLastRefresh(new Date().toLocaleTimeString());
    } catch (e) {
      setIpcError(String(e));
    } finally {
      setStatusRefreshing(false);
    }
  };

  const handleAddGame = () => {
    if (!newGameName.trim() || !newGamePath.trim()) return;
    setGames((prev) => {
      const next = [
        ...prev,
        { id: `${Date.now()}`, name: newGameName.trim(), path: newGamePath.trim(), profile: "Standard Gamepad" },
      ];
      try { localStorage.setItem("brivexa_games_v1", JSON.stringify(next)); } catch {}
      return next;
    });
    setNewGameName("");
    setNewGamePath("");
  };

  const handleRemoveGame = (id: string) => {
    setGames((prev) => {
      const next = prev.filter((g) => g.id !== id);
      try { localStorage.setItem("brivexa_games_v1", JSON.stringify(next)); } catch {}
      return next;
    });
  };

  return (
    <div className="console-shell">
      <header className="cmd-header">
        <div className="brand-lockup">
          <img src={brivexaMark} alt="Brivexa" className="brand-emblem" />
          <div>
            <div className="brand-title">BRIVEXA</div>
            <div className="brand-sub">
              {agentStatus ? `Live · :${agentStatus.tcp_port}` : ipcError ?? "Controller Bridge"}
            </div>
          </div>
        </div>

        <nav
          ref={railRef}
          className={`cmd-rail ${isDraggingRail ? "dragging" : ""}`}
          aria-label="Primary navigation"
          onMouseDown={(e) => {
            const el = railRef.current;
            if (!el) return;
            dragState.current = {
              active: true,
              startX: e.pageX - el.offsetLeft,
              scrollLeft: el.scrollLeft,
              moved: false,
            };
            setIsDraggingRail(true);
          }}
          onMouseMove={(e) => {
            const el = railRef.current;
            if (!el || !dragState.current.active) return;
            const x = e.pageX - el.offsetLeft;
            const delta = x - dragState.current.startX;
            if (Math.abs(delta) > 4) dragState.current.moved = true;
            el.scrollLeft = dragState.current.scrollLeft - delta;
          }}
          onMouseUp={() => {
            dragState.current.active = false;
            setIsDraggingRail(false);
          }}
          onMouseLeave={() => {
            dragState.current.active = false;
            setIsDraggingRail(false);
          }}
          onWheel={(e) => {
            const el = railRef.current;
            if (!el) return;
            if (Math.abs(e.deltaY) > Math.abs(e.deltaX)) {
              el.scrollLeft += e.deltaY;
            }
          }}
        >
          {visibleTabs.map((tab) => {
            const Icon = tab.icon;
            return (
              <button
                key={tab.id}
                type="button"
                className={`rail-tab ${nav === tab.id ? "active" : ""}`}
                onClick={() => {
                  if (!dragState.current.moved) setNav(tab.id);
                }}
              >
                <Icon size={14} />
                <span>{tab.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="cmd-controls">
          <div className="segmented" role="group" aria-label="Experience mode">
            <button
              type="button"
              className={mode === "beginner" ? "active" : ""}
              onClick={() => setMode("beginner")}
            >
              Beginner
            </button>
            <button
              type="button"
              className={mode === "advanced" ? "active" : ""}
              onClick={() => setMode("advanced")}
            >
              Advanced
            </button>
          </div>

          <select
            className="select-control"
            aria-label="Theme selection"
            value={themePref}
            onChange={(e) => setThemePref(e.target.value as ThemePref)}
          >
            <option value="system">System</option>
            <option value="dark">Dark</option>
            <option value="light">Light</option>
          </select>
        </div>
      </header>

      <main className="stage-scroll">
        <div className="stage-inner view-enter" key={`${nav}-${mode}`}>
          {agentStatus && agentStatus.pending_approvals.length > 0 && (
            <div className="panel" style={{ borderColor: "var(--accent-primary)" }}>
              <div className="panel-header">
                <div>
                  <h2 className="panel-title">Approve Pairing Request</h2>
                  <p className="panel-sub">Assign a player bay before accepting controller input.</p>
                </div>
              </div>
              {agentStatus.pending_approvals.map((req) => (
                <div
                  key={req.request_id}
                  style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12, flexWrap: "wrap" }}
                >
                  <div style={{ fontSize: 13 }}>
                    <strong>{req.device_name}</strong> <span className="mono">({req.device_id})</span>
                  </div>
                  <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
                    <select
                      className="select-control"
                      value={approvalSlot[req.request_id] ?? 1}
                      onChange={(e) =>
                        setApprovalSlot({ ...approvalSlot, [req.request_id]: Number(e.target.value) })
                      }
                    >
                      <option value={1}>Bay 01</option>
                      <option value={2}>Bay 02</option>
                      <option value={3}>Bay 03</option>
                      <option value={4}>Bay 04</option>
                    </select>
                    <button
                      type="button"
                      className="btn btn-primary"
                      onClick={() => approvePairing(req.request_id, approvalSlot[req.request_id] ?? 1)}
                    >
                      Approve
                    </button>
                    <button type="button" className="btn" onClick={() => rejectPairing(req.request_id)}>
                      Reject
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}

          {(blockedEmulatorSnaps.length > 0 ||
            disconnectedAdapters.length > 0 ||
            missingVirtualPads) && (
            <div
              className="panel"
              style={{
                borderColor: "var(--accent-primary)",
                display: "flex",
                flexDirection: "column",
                gap: 12,
              }}
            >
              <div>
                <h2 className="panel-title">Emulator cannot see the virtual controller</h2>
                <p className="panel-sub">
                  DSU/Cemuhook only carries motion. Buttons and sticks come from a virtual
                  gamepad, which must be visible to the emulator.
                </p>
              </div>

              {blockedEmulatorSnaps.map((snap) => (
                <div
                  key={snap.snap}
                  style={{
                    display: "flex",
                    flexWrap: "wrap",
                    alignItems: "center",
                    justifyContent: "space-between",
                    gap: 12,
                  }}
                >
                  <div style={{ fontSize: 13, maxWidth: 640 }}>
                    <strong>{snap.snap}</strong> is installed as a Snap and its{" "}
                    <span className="mono">joystick</span> interface is disconnected, so it is
                    blocked from reading <span className="mono">/dev/input</span> and shows no
                    gamepad.
                  </div>
                  <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                    <button
                      type="button"
                      className="btn btn-primary"
                      disabled={snapBusy !== null}
                      onClick={() => handleGrantSnapJoystick(snap.snap)}
                    >
                      {snapBusy === snap.snap ? "Waiting for authentication…" : "Grant joystick access"}
                    </button>
                    <button
                      type="button"
                      className="btn"
                      onClick={() =>
                        navigator.clipboard?.writeText(`sudo snap connect ${snap.snap}:joystick`)
                      }
                    >
                      Copy command
                    </button>
                  </div>
                </div>
              ))}

              {missingVirtualPads && (
                <div style={{ display: "flex", alignItems: "center", gap: 10, flexWrap: "wrap", fontSize: 13 }}>
                  <span>
                    <span className="mono">/dev/uinput</span> is accessible but the agent has not
                    created a Brivexa gamepad yet.
                  </span>
                  <button
                    type="button"
                    className="btn"
                    onClick={async () => {
                      await restartAgent();
                      await refreshSystemHealth();
                    }}
                  >
                    Restart agent
                  </button>
                </div>
              )}

              {disconnectedAdapters.length > 0 && (
                <div style={{ fontSize: 13 }}>
                  Output adapter not ready for bay{" "}
                  <span className="mono">
                    {disconnectedAdapters.map((s) => `0${s.player_slot}`).join(", ")}
                  </span>
                  : <span className="mono">{disconnectedAdapters[0].adapter_detail}</span>
                </div>
              )}

              {healthNote && <div className="status-pill">{healthNote}</div>}
            </div>
          )}

          {nav === "dashboard" && (
            <>
              <div className="bay-grid">
                {slots.map((s) => (
                  <button
                    key={s.player_slot}
                    type="button"
                    className={`bay-card ${selectedSlot === s.player_slot ? "selected" : ""}`}
                    onClick={() => setSelectedSlot(s.player_slot)}
                  >
                    <div className="bay-led" style={{ background: SLOT_COLORS[s.player_slot - 1] }} />
                    <div className="kv-row">
                      <span className="bay-num">0{s.player_slot}</span>
                      <span className={`dot ${s.connected ? "ok" : ""}`} />
                    </div>
                    <div style={{ fontSize: 12.5, fontWeight: 600 }}>
                      {s.connected ? s.device_name ?? "Connected" : "Standby"}
                    </div>
                    <div className="mono tabular" style={{ fontSize: 11, color: "var(--text-muted)" }}>
                      {s.connected
                        ? mode === "advanced"
                          ? `${s.packets_received} pkts`
                          : "Ready"
                        : "Tap to inspect"}
                    </div>
                  </button>
                ))}
              </div>

              <div className="panel">
                <div className="panel-header">
                  <div>
                    <h2 className="panel-title">Equipped Controller Stage</h2>
                    <p className="panel-sub">
                      {activeSlotObj
                        ? `Streaming live state from Player ${activeSlotObj.player_slot}.`
                        : "Connect a phone to view and test your equipped controller layout."}
                    </p>
                  </div>
                  <div className="sync-controls">
                    <div className="sync-actions">
                      {activeSlotObj && (
                        <>
                          <button
                            type="button"
                            className="btn"
                            onClick={() => identifyPlayer(activeSlotObj.player_slot)}
                          >
                            Identify Phone
                          </button>
                          <button
                            type="button"
                            className="btn"
                            onClick={() => disconnectSlot(activeSlotObj.player_slot)}
                          >
                            Disconnect P{activeSlotObj.player_slot}
                          </button>
                        </>
                      )}
                      <button
                        type="button"
                        className="btn"
                        onClick={refreshControllerStatus}
                        disabled={statusRefreshing}
                      >
                        {statusRefreshing ? "Refreshing…" : "Refresh"}
                      </button>
                    </div>
                    <span className="sync-stamp mono">
                      {lastRefresh ? `Synced ${lastRefresh}` : "Not synced yet"}
                    </span>
                  </div>
                </div>
                {activeSlotObj?.layout && (activeSlotObj.layout.widgets?.length ?? 0) > 0 ? (
                  <EquippedLayoutMirror slot={activeSlotObj} />
                ) : (
                  <>
                    {activeSlotObj && (
                      <div className="layout-waiting">
                        Connected, but this phone has not reported its controller layout yet.
                        Choose or equip a controller on the phone, then press Refresh.
                      </div>
                    )}
                    <GamepadVisualizer slot={activeSlotObj} onPairClick={() => setNav("devices")} />
                  </>
                )}
              </div>
            </>
          )}

          {nav === "devices" && (
            <div className="grid-2">
              <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
                <div className="panel-header" style={{ marginBottom: 0 }}>
                  <div>
                    <h2 className="panel-title">Pair Android Phone</h2>
                    <p className="panel-sub">6-digit code expires in 120 seconds.</p>
                  </div>
                </div>
                <div style={{ display: "flex", gap: 10, alignItems: "center", flexWrap: "wrap" }}>
                  <button type="button" className="btn btn-primary" onClick={handleGenerateOtp}>
                    Generate Code
                  </button>
                  <span className="status-pill mono" style={{ fontSize: 16, fontWeight: 700 }}>
                    {pairingOtp}
                  </span>
                </div>
                <div className="kv-row">
                  <span className="kv-label">Host LAN IP</span>
                  <span className="mono">{sysHealth?.lan_ips.join(", ") || "Local IP"} : {agentStatus?.tcp_port ?? 42580}</span>
                </div>
                <div className="kv-row">
                  <span className="kv-label">USB ADB</span>
                  <span className="mono">adb reverse tcp:42580 tcp:42580</span>
                </div>
                <div style={{ display: "flex", alignItems: "center", gap: 14, marginTop: 4, padding: 10, borderRadius: 10, border: "1px solid var(--border-subtle)", background: "var(--bg-elevated)" }}>
                  <QrCodeBox
                    value={JSON.stringify({
                      v: 1,
                      type: "brivexa_pair",
                      host: sysHealth?.lan_ips?.[0] ?? "127.0.0.1",
                      tcp: agentStatus?.tcp_port ?? 42580,
                      udp: agentStatus?.udp_port ?? 42581,
                      code: /^\d{6}$/.test(pairingOtp) ? pairingOtp : undefined,
                    })}
                    size={132}
                  />
                  <div style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                    <div style={{ fontWeight: 600, fontSize: 13 }}>Instant QR Pair</div>
                    <div className="muted" style={{ fontSize: 12 }}>
                      Scan from the Brivexa Android app — it connects automatically and sends an
                      approval request here. The 6-digit code is embedded in the QR.
                    </div>
                  </div>
                </div>
              </div>

              <div className="panel">
                <div className="panel-header">
                  <div>
                    <h2 className="panel-title">Receiver Bays</h2>
                    <p className="panel-sub">Independent 4-player slots.</p>
                  </div>
                </div>
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Bay</th>
                      <th>Device</th>
                      <th>Action</th>
                    </tr>
                  </thead>
                  <tbody>
                    {slots.map((s) => (
                      <tr key={s.player_slot}>
                        <td className="mono">0{s.player_slot}</td>
                        <td>{s.device_name ?? "Empty"}</td>
                        <td>
                          {s.connected ? (
                            <button type="button" className="btn" onClick={() => disconnectSlot(s.player_slot)}>
                              Disconnect
                            </button>
                          ) : (
                            "—"
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {nav === "controller_manager" && (
            <div className="controller-tab">
              <div className="grid-2">
                <div className="panel">
                <div className="panel-header">
                  <div>
                    <h2 className="panel-title">Equipped Controller</h2>
                    <p className="panel-sub">Mirrors the layout active on your connected phone.</p>
                  </div>
                  <div className="sync-controls">
                    <div className="sync-actions">
                      <button
                        type="button"
                        className="btn"
                        onClick={refreshControllerStatus}
                        disabled={statusRefreshing}
                      >
                        {statusRefreshing ? "Refreshing…" : "Refresh"}
                      </button>
                    </div>
                    <span className="sync-stamp mono">
                      {lastRefresh ? `Synced ${lastRefresh}` : "Not synced yet"}
                    </span>
                  </div>
                </div>
                {activeSlotObj?.layout && (activeSlotObj.layout.widgets?.length ?? 0) > 0 ? (
                  <EquippedLayoutMirror slot={activeSlotObj} />
                ) : (
                  <>
                    {activeSlotObj && (
                      <div className="layout-waiting">
                        Connected, but this phone has not reported its controller layout yet.
                        Choose or equip a controller on the phone, then press Refresh.
                      </div>
                    )}
                    <GamepadVisualizer slot={activeSlotObj} onPairClick={() => setNav("devices")} />
                  </>
                )}
              </div>

              <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 14 }}>
                <div className="panel-header" style={{ marginBottom: 0 }}>
                  <div>
                    <h2 className="panel-title">Stick Response</h2>
                    <p className="panel-sub">
                      {mode === "beginner"
                        ? "Recommended defaults. Switch to Advanced for pro shaping."
                        : "Deadzone, anti-deadzone & square projection."}
                    </p>
                  </div>
                </div>
                <div>
                  <div className="kv-row">
                    <span className="kv-label">Inner Deadzone</span>
                    <span className="mono tabular">{deadzone}%</span>
                  </div>
                  <input
                    type="range"
                    min={0}
                    max={30}
                    value={deadzone}
                    onChange={(e) => setDeadzone(Number(e.target.value))}
                    className="range-input"
                  />
                </div>
                {mode === "advanced" && (
                  <>
                    <div>
                      <div className="kv-row">
                        <span className="kv-label">Anti-Deadzone</span>
                        <span className="mono tabular">{antiDeadzone}%</span>
                      </div>
                      <input
                        type="range"
                        min={0}
                        max={25}
                        value={antiDeadzone}
                        onChange={(e) => setAntiDeadzone(Number(e.target.value))}
                        className="range-input"
                      />
                    </div>
                    <label className="kv-row" style={{ cursor: "pointer" }}>
                      <span className="kv-label">Circular-to-Square Projection</span>
                      <input
                        type="checkbox"
                        checked={squareProjection}
                        onChange={(e) => setSquareProjection(e.target.checked)}
                      />
                    </label>
                  </>
                )}
              </div>
            </div>

              <div className="panel">
                <div className="panel-header" style={{ marginBottom: 0 }}>
                  <div>
                    <h2 className="panel-title">Gyroscope / Motion</h2>
                    <p className="panel-sub">
                      Live tilt and angular velocity from the connected phone. Tilt the device to test it.
                    </p>
                  </div>
                </div>
                <GyroViewer slot={activeSlotObj} />
              </div>
            </div>
          )}

          {nav === "game_library" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 14 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Games &amp; Emulators</h2>
                  <p className="panel-sub">Automatic process detection without modifying game files.</p>
                </div>
                <button
                  type="button"
                  className="btn"
                  onClick={async () => setRunningProcs(await scanRunningProcesses())}
                >
                  Scan Running Processes
                </button>
              </div>
              {runningProcs.length > 0 && (
                <div className="kv-row">
                  <span className="kv-label">Detected Active</span>
                  <span className="mono">{runningProcs.join(", ")}</span>
                </div>
              )}
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1.4fr auto", gap: 8 }}>
                <input
                  className="text-input"
                  placeholder="Name (e.g. Dolphin)"
                  value={newGameName}
                  onChange={(e) => setNewGameName(e.target.value)}
                />
                <input
                  className="text-input mono"
                  placeholder="Executable path"
                  value={newGamePath}
                  onChange={(e) => setNewGamePath(e.target.value)}
                />
                <button type="button" className="btn btn-primary" onClick={handleAddGame}>
                  Add
                </button>
              </div>
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Name</th>
                    <th>Executable</th>
                    <th>Profile</th>
                    <th>Action</th>
                  </tr>
                </thead>
                <tbody>
                  {games.length === 0 ? (
                    <tr>
                      <td colSpan={4} className="muted">No games added yet. Add a game or emulator path above, or scan running processes.</td>
                    </tr>
                  ) : games.map((g) => (
                    <tr key={g.id}>
                      <td><strong>{g.name}</strong></td>
                      <td className="mono">{g.path}</td>
                      <td>{g.profile}</td>
                      <td>
                        <button type="button" className="btn" onClick={() => handleRemoveGame(g.id)}>
                          Remove
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {nav === "profiles" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Game &amp; Emulator Profiles</h2>
                  <p className="panel-sub">Versioned per-game mappings, motion rules, and output adapters.</p>
                </div>
              </div>
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Profile</th>
                    <th>Layout</th>
                    <th>Output</th>
                    <th>Motion</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td><strong>Default Gamepad</strong></td>
                    <td className="mono">Xbox-style (Modern)</td>
                    <td className="mono">Linux uinput / XInput</td>
                    <td className="mono">Off</td>
                  </tr>
                  <tr>
                    <td><strong>Yuzu / Nintendo-style</strong></td>
                    <td className="mono">Nintendo-style (Modern)</td>
                    <td className="mono">uinput + DSU 26760</td>
                    <td className="mono">DSU Passthrough</td>
                  </tr>
                  <tr>
                    <td><strong>Cemu / Tablet-style</strong></td>
                    <td className="mono">Wii U-style (Tablet)</td>
                    <td className="mono">uinput + DSU Touch</td>
                    <td className="mono">DSU Passthrough</td>
                  </tr>
                </tbody>
              </table>
              <p className="panel-sub" style={{ marginTop: 0 }}>
                Brivexa is independent and not affiliated with Microsoft, Sony, Nintendo, or Sega.
                Console and product names are trademarks of their respective owners and are used
                only to describe compatibility or layout styles.
              </p>
            </div>
          )}

          {nav === "controller_studio" && <ControllerStudioView />}

          {nav === "motion_center" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 14 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Motion &amp; Gyro Pipeline</h2>
                  <p className="panel-sub">Select gyro routing and sensitivity.</p>
                </div>
              </div>
              <label className="kv-row">
                <span className="kv-label">Mode</span>
                <select className="select-control" value={motionMode} onChange={(e) => setMotionMode(e.target.value)}>
                  <option value="dsu_passthrough">DSU Passthrough (Yuzu / Cemu / Dolphin)</option>
                  <option value="gyro_to_mouse">Gyro to Mouse Aim</option>
                  <option value="gyro_to_right_stick">Gyro to Right Stick</option>
                  <option value="tilt_steering">Tilt Steering</option>
                  <option value="off">Off</option>
                </select>
              </label>
              <div>
                <div className="kv-row">
                  <span className="kv-label">Sensitivity</span>
                  <span className="mono tabular">{gyroSens.toFixed(1)}x</span>
                </div>
                <input
                  type="range"
                  min={0.5}
                  max={5.0}
                  step={0.1}
                  value={gyroSens}
                  onChange={(e) => setGyroSens(Number(e.target.value))}
                  className="range-input"
                />
              </div>
            </div>
          )}

          {nav === "emulator_center" && (
            <div className="panel">
              <div className="panel-header">
                <div>
                  <h2 className="panel-title">Emulator Compatibility Matrix</h2>
                  <p className="panel-sub">CemuhookUDP native 6-DoF motion on 127.0.0.1:26760.</p>
                </div>
              </div>
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Emulator</th>
                    <th>Input</th>
                    <th>Motion</th>
                    <th>Status</th>
                  </tr>
                </thead>
                <tbody>
                  <tr><td><strong>Yuzu / Eden / Forks</strong></td><td>uinput / XInput</td><td className="mono">DSU 26760</td><td>Motion verified; gamepad needs SDL/joystick access</td></tr>
                  <tr><td><strong>Ryujinx</strong></td><td>uinput / XInput</td><td className="mono">DSU 26760</td><td>Pending Test</td></tr>
                  <tr><td><strong>Dolphin</strong></td><td>uinput / XInput</td><td className="mono">DSU 26760</td><td>Pending Test</td></tr>
                  <tr><td><strong>Cemu</strong></td><td>uinput / XInput</td><td className="mono">DSU 26760 + Touch</td><td>Pending Test</td></tr>
                </tbody>
              </table>
              <p className="panel-sub" style={{ marginTop: 10 }}>
                Cemuhook/DSU is a motion protocol only. Buttons and sticks come from the virtual
                gamepad; Snap-confined emulators also need the <span className="mono">joystick</span>{" "}
                interface before <span className="mono">/dev/input</span> is visible.
              </p>
              <p className="panel-sub" style={{ marginTop: 4 }}>
                Emulator and console names are trademarks of their respective owners and are used
                only to describe compatibility. Brivexa is not affiliated with or endorsed by them.
              </p>
            </div>
          )}

          {nav === "driver_center" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Driver &amp; Adapter Status</h2>
                  <p className="panel-sub">User-consented driver setup only; never silent.</p>
                </div>
                <button type="button" className="btn" onClick={refreshSystemHealth}>
                  Re-check
                </button>
              </div>
              <div className="kv-row">
                <span className="kv-label">Linux /dev/uinput</span>
                <span className="mono">{sysHealth ? sysHealth.uinput_detail : "Run in Tauri"}</span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Virtual gamepads</span>
                <span className="mono">
                  {sysHealth == null
                    ? "Run in Tauri"
                    : sysHealth.virtual_gamepads.length > 0
                      ? sysHealth.virtual_gamepads.map((pad) => pad.name).join(" · ")
                      : sysHealth.os === "linux"
                        ? "None — restart the agent"
                        : "Not applicable on this OS"}
                </span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Cemuhook DSU Server</span>
                <span className="mono">
                  Built-in ({`127.0.0.1:${agentStatus?.dsu_port ?? 26760}`}) · motion + touch
                </span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Windows 11 XInput</span>
                <span className="mono">
                  ViGEmBus modular boundary · requires the ViGEmBus driver + ViGEmClient.dll
                </span>
              </div>

              <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                <div className="kv-label">Snap-confined emulators</div>
                {sysHealth == null ? (
                  <span className="mono" style={{ fontSize: 12 }}>
                    Run in Tauri to inspect Snap interfaces
                  </span>
                ) : sysHealth.snap_joystick.length === 0 ? (
                  <span className="mono" style={{ fontSize: 12 }}>
                    No Snap applications expose a joystick plug
                  </span>
                ) : (
                  sysHealth.snap_joystick.map((snap) => (
                    <div
                      key={snap.snap}
                      style={{
                        display: "flex",
                        alignItems: "center",
                        justifyContent: "space-between",
                        gap: 10,
                        flexWrap: "wrap",
                      }}
                    >
                      <span style={{ fontSize: 13 }}>
                        <span className="mono">{snap.snap}</span>{" "}
                        <span className="mono" style={{ color: "var(--text-muted)" }}>
                          {snap.connected ? "joystick connected" : "joystick blocked"}
                        </span>
                        {!snap.connected && snap.emulator && (
                          <span style={{ color: "var(--text-muted)" }}>
                            {" "}
                            — cannot read /dev/input
                          </span>
                        )}
                      </span>
                      {!snap.connected && snap.emulator && (
                        <button
                          type="button"
                          className="btn btn-primary"
                          disabled={snapBusy !== null}
                          onClick={() => handleGrantSnapJoystick(snap.snap)}
                        >
                          {snapBusy === snap.snap ? "Waiting…" : "Grant access"}
                        </button>
                      )}
                    </div>
                  ))
                )}
              </div>

              {healthNote && <div className="status-pill">{healthNote}</div>}
            </div>
          )}

          {nav === "diagnostics" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Packet &amp; Adapter Diagnostics</h2>
                  <p className="panel-sub">Measured counters only. Exported reports exclude pairing secrets.</p>
                </div>
                <div style={{ display: "flex", gap: 8 }}>
                  <button
                    type="button"
                    className="btn"
                    onClick={async () => {
                      await pauseAllSlots();
                      setDiagNote("All 4 player slots neutralized");
                      setTimeout(() => setDiagNote(null), 2500);
                    }}
                  >
                    Neutralize All (Stuck Check)
                  </button>
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => {
                      const report = {
                        generated_at: new Date().toISOString(),
                        os: sysHealth?.os ?? "unknown",
                        uinput_detail: sysHealth?.uinput_detail ?? "unknown",
                        slots: slots.map((s) => ({
                          player_slot: s.player_slot,
                          connected: s.connected,
                          packets_received: s.packets_received,
                          packets_dropped: s.packets_dropped,
                          last_rtt_ms: s.last_rtt_ms,
                          jitter_ms: s.jitter_ms,
                          adapter_detail: s.adapter_detail,
                        })),
                      };
                      navigator.clipboard?.writeText(JSON.stringify(report, null, 2)).catch(() => {});
                      setDiagNote("Copied secret-scrubbed diagnostic JSON to clipboard");
                      setTimeout(() => setDiagNote(null), 2500);
                    }}
                  >
                    Export Report
                  </button>
                </div>
              </div>
              {diagNote && <div className="status-pill">{diagNote}</div>}
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Bay</th>
                    <th>Received</th>
                    <th>Dropped</th>
                    <th>RTT / Jitter</th>
                    <th>Adapter</th>
                  </tr>
                </thead>
                <tbody>
                  {slots.map((s) => (
                    <tr key={s.player_slot}>
                      <td className="mono">0{s.player_slot}</td>
                      <td className="mono tabular">{s.packets_received}</td>
                      <td className="mono tabular">{s.packets_dropped}</td>
                      <td className="mono tabular">
                        {s.last_rtt_ms != null ? `${s.last_rtt_ms.toFixed(1)} ms` : "—"} / {s.jitter_ms != null ? `${s.jitter_ms.toFixed(1)} ms` : "—"}
                      </td>
                      <td>{s.adapter_detail}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {nav === "community" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Community Hub (Local-First)</h2>
                  <p className="panel-sub">Layouts and profiles remain data-only Schema v1 JSON. Local play never requires an account.</p>
                </div>
              </div>
              <div className="kv-row">
                <span className="kv-label">Offline Safety</span>
                <span className="mono">Zero cloud dependency · Schema validated</span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Peer Share</span>
                <span className="mono">Use Studio → QR Share or Import JSON</span>
              </div>
            </div>
          )}

          {nav === "settings" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Settings &amp; Quick Setup</h2>
                  <p className="panel-sub">Closing this window minimizes to tray while brivexa-agent stays running.</p>
                </div>
              </div>
              <div className="kv-row">
                <span className="kv-label">Theme</span>
                <div className="segmented">
                  {(["system", "dark", "light"] as const).map((t) => (
                    <button
                      key={t}
                      type="button"
                      className={themePref === t ? "active" : ""}
                      onClick={() => setThemePref(t)}
                    >
                      {t[0].toUpperCase() + t.slice(1)}
                    </button>
                  ))}
                </div>
              </div>
              <div className="kv-row">
                <span className="kv-label">Gyroscope</span>
                <div className="sync-actions">
                  <span className={`status-pill ${gyroEnabled ? "gyro-live" : "gyro-idle"}`}>
                    <span className="gyro-status-dot" />
                    {connectedSlots.length === 0
                      ? "No phone"
                      : gyroEnabled
                        ? "On"
                        : gyroMixed
                          ? "Mixed"
                          : "Off"}
                  </span>
                  <button
                    type="button"
                    className={`btn ${gyroEnabled ? "" : "btn-primary"}`}
                    disabled={connectedSlots.length === 0 || gyroBusy}
                    onClick={toggleGyro}
                  >
                    {connectedSlots.length === 0
                      ? "Connect a phone"
                      : gyroBusy
                        ? "Applying…"
                        : gyroEnabled
                          ? "Turn Gyroscope Off"
                          : "Turn Gyroscope On"}
                  </button>
                </div>
              </div>
              <p className="panel-sub" style={{ marginTop: -4 }}>
                Turning this off stops gyro and motion data from reaching the PC for
                every connected phone. Buttons, sticks and touch keep working.
              </p>
              <div className="kv-row">
                <span className="kv-label">Window Close</span>
                <span className="mono">Minimize to System Tray</span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Yuzu Motion</span>
                <span className="mono">CemuhookUDP → 127.0.0.1:26760</span>
              </div>
              {mode === "advanced" && (
                <div className="kv-row">
                  <span className="kv-label">Watchdog Neutralization</span>
                  <span className="mono">200 ms</span>
                </div>
              )}
            </div>
          )}

          {nav === "help" && (
            <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="panel-header" style={{ marginBottom: 0 }}>
                <div>
                  <h2 className="panel-title">Help &amp; Compatibility Matrix</h2>
                  <p className="panel-sub">Quick setup, USB ADB reverse-tether, and emulator notes.</p>
                </div>
              </div>
              <div className="kv-row">
                <span className="kv-label">USB ADB Tether</span>
                <span className="mono">adb reverse tcp:42580 tcp:42580</span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Linux uinput</span>
                <span className="mono">Ensure user is in input/uinput udev group</span>
              </div>
              <div className="kv-row">
                <span className="kv-label">Yuzu / Cemu</span>
                <span className="mono">Enable Cemuhook DSU at 127.0.0.1:26760</span>
              </div>
              <p className="panel-sub" style={{ marginTop: 4 }}>
                Brivexa is independent and not affiliated with Microsoft, Sony, Nintendo, or Sega.
                Console and product names are trademarks of their respective owners and are used
                only to describe compatibility or layout styles.
              </p>
            </div>
          )}
        </div>
      </main>
    </div>
  );
}

import brivexaMark from "../assets/brivexa-mark.png";
import type { SlotStatus } from "../lib/ipc";

interface EquippedControllerProps {
  slot: SlotStatus | null;
  onPairClick: () => void;
}

const BIT = {
  SOUTH: 1 << 0,
  EAST: 1 << 1,
  WEST: 1 << 2,
  NORTH: 1 << 3,
  LB: 1 << 4,
  RB: 1 << 5,
  START: 1 << 8,
  SELECT: 1 << 9,
  DPAD_UP: 1 << 12,
  DPAD_DOWN: 1 << 13,
  DPAD_LEFT: 1 << 14,
  DPAD_RIGHT: 1 << 15,
};

export default function GamepadVisualizer({ slot, onPairClick }: EquippedControllerProps) {
  if (!slot || !slot.connected) {
    return (
      <div className="standby-stage">
        <img src={brivexaMark} alt="Brivexa" className="standby-logo" />
        <div className="standby-title">No Equipped Controller Active</div>
        <p className="standby-sub">
          Connect your Android phone over Wi-Fi or USB ADB to render your equipped layout and live inputs here.
        </p>
        <button type="button" className="btn btn-primary" onClick={onPairClick}>
          Pair Android Phone
        </button>
      </div>
    );
  }

  const b = slot.live_buttons;
  const isPressed = (mask: number) => (b & mask) !== 0;

  // Render the user's equipped layout dynamically from layout_id / profile
  const layoutName = slot.layout_id ?? "standard_gamepad_v1";

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
      <div className="kv-row">
        <span className="kv-label">
          Equipped Layout: <strong style={{ color: "var(--text-primary)" }}>{layoutName}</strong>
        </span>
        <span className="status-pill mono">
          P{slot.player_slot} · {slot.device_name ?? "Phone"}
        </span>
      </div>

      <div className="equipped-surface">
        {/* Left Cluster: LB + Left Stick + D-Pad */}
        <div className="surface-cluster">
          <div className={`ctrl-pill ${isPressed(BIT.LB) ? "active" : ""}`}>LB</div>
          <div className="stick-well">
            <div
              className="stick-knob"
              style={{
                transform: `translate(${slot.live_lx * 22}px, ${-slot.live_ly * 22}px)`,
              }}
            />
          </div>
          <div className="dpad-cross">
            <div className={`ctrl-chip ${isPressed(BIT.DPAD_UP) ? "active" : ""}`}>▲</div>
            <div style={{ display: "flex", gap: 16 }}>
              <div className={`ctrl-chip ${isPressed(BIT.DPAD_LEFT) ? "active" : ""}`}>◀</div>
              <div className={`ctrl-chip ${isPressed(BIT.DPAD_RIGHT) ? "active" : ""}`}>▶</div>
            </div>
            <div className={`ctrl-chip ${isPressed(BIT.DPAD_DOWN) ? "active" : ""}`}>▼</div>
          </div>
        </div>

        {/* Center Cluster */}
        <div className="surface-center">
          <div className={`ctrl-pill ${isPressed(BIT.SELECT) ? "active" : ""}`}>VIEW</div>
          <div className={`ctrl-pill ${isPressed(BIT.START) ? "active" : ""}`}>MENU</div>
        </div>

        {/* Right Cluster: RB + Right Stick + Face Buttons (N/E/S/W) */}
        <div className="surface-cluster">
          <div className={`ctrl-pill ${isPressed(BIT.RB) ? "active" : ""}`}>RB</div>
          <div className="face-diamond">
            <div className={`ctrl-btn ${isPressed(BIT.NORTH) ? "active" : ""}`}>N</div>
            <div style={{ display: "flex", gap: 22 }}>
              <div className={`ctrl-btn ${isPressed(BIT.WEST) ? "active" : ""}`}>W</div>
              <div className={`ctrl-btn ${isPressed(BIT.EAST) ? "active" : ""}`}>E</div>
            </div>
            <div className={`ctrl-btn ${isPressed(BIT.SOUTH) ? "active" : ""}`}>S</div>
          </div>
          <div className="stick-well small">
            <div
              className="stick-knob"
              style={{
                transform: `translate(${slot.live_rx * 16}px, ${-slot.live_ry * 16}px)`,
              }}
            />
          </div>
        </div>
      </div>

      <div className="kv-row mono tabular" style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
        <span>LS ({slot.live_lx.toFixed(2)}, {slot.live_ly.toFixed(2)})</span>
        <span>RS ({slot.live_rx.toFixed(2)}, {slot.live_ry.toFixed(2)})</span>
      </div>
    </div>
  );
}

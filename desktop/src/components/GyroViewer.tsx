import type { SlotStatus } from "../lib/ipc";

interface GyroViewerProps {
  slot: SlotStatus | null;
}

const AXES: { key: string; label: string; index: number; color: string }[] = [
  { key: "X", label: "Roll rate", index: 0, color: "#22D3EE" },
  { key: "Y", label: "Pitch rate", index: 1, color: "#A78BFA" },
  { key: "Z", label: "Yaw rate", index: 2, color: "#F59E0B" },
];

const GYRO_FULL_SCALE = 8; // rad/s

function clamp(value: number, min: number, max: number) {
  return Math.min(max, Math.max(min, value));
}

function fixed(value: number, digits = 2) {
  return Number.isFinite(value) ? value.toFixed(digits) : "0.00";
}

function normalizeRotation(value: number) {
  const rotation = Math.round((Number.isFinite(value) ? value : 0) / 90) * 90;
  return ((rotation % 360) + 360) % 360;
}

function orientationLabel(rotation: number) {
  switch (normalizeRotation(rotation)) {
    case 90:
      return "Landscape · left";
    case 180:
      return "Portrait · upside down";
    case 270:
      return "Landscape · right";
    default:
      return "Portrait";
  }
}

export default function GyroViewer({ slot }: GyroViewerProps) {
  const connected = Boolean(slot?.connected);
  const enabled = slot?.motion_enabled ?? true;
  const motion = connected && enabled && Boolean(slot?.motion_active);
  const gyro = slot?.live_gyro ?? [0, 0, 0];
  const accel = slot?.live_accel ?? [0, 0, 0];
  const rotation = normalizeRotation(slot?.motion_rotation ?? 0);
  const isLandscape = rotation === 90 || rotation === 270;
  const orientation = orientationLabel(rotation);

  // Accelerometer gravity vector -> intuitive tilt. Flat on a table means
  // accel ≈ (0, 0, +9.81); tilting left/right or forward/back moves the bubble.
  const tiltX = clamp(accel[0] / 9.81, -1, 1);
  const tiltY = clamp(accel[1] / 9.81, -1, 1);
  const rollDeg = (Math.atan2(accel[0], accel[2]) * 180) / Math.PI;
  const pitchDeg =
    (Math.atan2(-accel[1], Math.hypot(accel[0], accel[2])) * 180) / Math.PI;
  const magnitude = Math.hypot(gyro[0], gyro[1], gyro[2]);
  const hasAccel = Math.hypot(accel[0], accel[1], accel[2]) > 1.5;

  const bubbleStyle = {
    left: `${50 + tiltX * 36}%`,
    top: `${50 + tiltY * 36}%`,
    boxShadow: motion
      ? `0 0 ${12 + Math.min(22, magnitude * 5)}px rgba(34, 211, 238, 0.65)`
      : "0 0 10px rgba(148, 163, 184, 0.35)",
  };

  return (
    <div className="gyro-viewer">
      <div className="gyro-viewer-head">
        <div className="gyro-pills">
          <span className={`status-pill ${motion ? "gyro-live" : "gyro-idle"}`}>
            <span className="gyro-status-dot" />
            {!connected
              ? "No phone connected"
              : !enabled
                ? "Gyroscope disabled"
                : motion
                  ? "Motion streaming"
                  : "No motion data"}
          </span>
          <span className="status-pill gyro-orientation">
            <span
              className={`gyro-phone ${isLandscape ? "landscape" : ""}`}
              aria-hidden="true"
            />
            {orientation}
          </span>
        </div>
        <span className="mono gyro-device">
          {slot ? `P${slot.player_slot} · ${slot.device_name ?? "Phone"}` : "—"}
        </span>
      </div>

      <div className="gyro-viewer-grid">
        <div className="gyro-level-wrap">
          <div className={`gyro-level ${motion ? "active" : ""}`}>
            <span className="gyro-ring ring-1" />
            <span className="gyro-ring ring-2" />
            <span className="gyro-ring ring-3" />
            <span className="gyro-cross hair-h" />
            <span className="gyro-cross hair-v" />
            <span
              className="gyro-horizon"
              style={{ transform: `translate(-50%, -50%) rotate(${rollDeg}deg)` }}
            />
            <span className="gyro-bubble" style={bubbleStyle} />
            <span className="gyro-nose" style={{ transform: `rotate(${pitchDeg}deg)` }} />
            <span className="gyro-level-label">
              {!enabled
                ? "DISABLED"
                : hasAccel
                  ? "TILT"
                  : motion
                    ? "LEVEL"
                    : "WAITING"}
            </span>
          </div>
          <div className="gyro-tilt-readout mono tabular">
            <span>Roll {fixed(rollDeg, 1)}°</span>
            <span>Pitch {fixed(pitchDeg, 1)}°</span>
          </div>
        </div>

        <div className="gyro-axis-list">
          {AXES.map((axis) => {
            const value = gyro[axis.index] ?? 0;
            const pct = Math.min(1, Math.abs(value) / GYRO_FULL_SCALE);
            const positive = value >= 0;
            return (
              <div className="gyro-axis" key={axis.key}>
                <div className="gyro-axis-head">
                  <span className="gyro-axis-key" style={{ color: axis.color }}>
                    {axis.key}
                  </span>
                  <span className="gyro-axis-label">{axis.label}</span>
                  <span className="mono tabular gyro-axis-value">
                    {positive ? "+" : ""}
                    {fixed(value)} rad/s
                  </span>
                </div>
                <div className="gyro-axis-track">
                  <span className="gyro-axis-center" />
                  <span
                    className="gyro-axis-fill"
                    style={{
                      left: positive ? "50%" : `${50 - pct * 50}%`,
                      width: `${pct * 50}%`,
                      background: axis.color,
                      opacity: motion || Math.abs(value) > 0.001 ? 0.95 : 0.35,
                    }}
                  />
                </div>
                <div className="gyro-axis-foot mono tabular">
                  <span>{fixed((value * 180) / Math.PI, 0)}°/s</span>
                  <span>±{GYRO_FULL_SCALE} rad/s</span>
                </div>
              </div>
            );
          })}
          <div className="gyro-total mono tabular">
            <span>Angular speed</span>
            <strong>{fixed(magnitude)} rad/s</strong>
          </div>
        </div>
      </div>

      <p className="gyro-hint">
        {connected
          ? !enabled
            ? "Gyroscope output is turned off for this PC. Enable it in Settings to see live tilt again."
            : motion
              ? `Tilt the phone to move the bubble. Values follow its ${orientation.toLowerCase()} orientation.`
              : "Gyro streaming is off (or the phone has no motion sensor). Enable it in the phone's Motion tab."
          : "Connect a phone on the Pair tab to check its gyroscope here."}
      </p>
    </div>
  );
}

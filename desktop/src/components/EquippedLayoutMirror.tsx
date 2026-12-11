import { useEffect, useMemo, useRef, useState } from "react";
import type { LayoutWidgetSnapshot, SlotStatus } from "../lib/ipc";

interface EquippedLayoutMirrorProps {
  slot: SlotStatus;
}

const BINDING_BITS: Record<string, number> = {
  south: 1 << 0,
  east: 1 << 1,
  west: 1 << 2,
  north: 1 << 3,
  lb: 1 << 4,
  rb: 1 << 5,
  ls: 1 << 6,
  rs: 1 << 7,
  start: 1 << 8,
  select: 1 << 9,
  system: 1 << 10,
  capture: 1 << 11,
  lt: 1 << 16,
  rt: 1 << 17,
  gyro_hold: 1 << 18,
  shift_l1: 1 << 19,
};

const DPAD_BITS = {
  up: 1 << 12,
  down: 1 << 13,
  left: 1 << 14,
  right: 1 << 15,
};

function isOff(x: number, y: number) {
  return Math.hypot(x, y) > 0.12;
}

function hexToRgba(hex: string | null | undefined, alpha: number) {
  const clean = (hex ?? "#E11D48").replace("#", "");
  const value = clean.length === 3
    ? clean.split("").map((c) => c + c).join("")
    : clean.padEnd(6, "0").slice(0, 6);
  const num = Number.parseInt(value, 16);
  if (Number.isNaN(num)) return `rgba(225, 29, 72, ${alpha})`;
  const r = (num >> 16) & 0xff;
  const g = (num >> 8) & 0xff;
  const b = num & 0xff;
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

function widgetRadius(widget: LayoutWidgetSnapshot) {
  const shape = (widget.shape ?? "").toUpperCase();
  const kind = (widget.kind ?? "").toUpperCase();
  if (kind === "TOUCHPAD") return 12;
  if (kind === "TRIGGER_PADDLE") return 10;
  if (shape.includes("SQUARE") || shape.includes("PILL_SLIM")) return 12;
  if (shape.includes("KIDNEY")) return "42% 58% 58% 42% / 50% 50% 50% 50%";
  return "999px";
}

function widgetActive(widget: LayoutWidgetSnapshot, slot: SlotStatus) {
  const bit = BINDING_BITS[widget.binding?.toLowerCase?.() ?? ""];
  if (bit != null) return (slot.live_buttons & bit) !== 0;
  if (widget.kind?.toUpperCase() === "DPAD" || widget.binding === "dpad") {
    const dpadMask =
      DPAD_BITS.up | DPAD_BITS.down | DPAD_BITS.left | DPAD_BITS.right;
    return (slot.live_buttons & dpadMask) !== 0;
  }
  if (widget.binding === "left_stick") return isOff(slot.live_lx, slot.live_ly);
  if (widget.binding === "right_stick") return isOff(slot.live_rx, slot.live_ry);
  return false;
}

export default function EquippedLayoutMirror({ slot }: EquippedLayoutMirrorProps) {
  const layout = slot.layout!;
  const [page, setPage] = useState(0);
  const stageRef = useRef<HTMLDivElement | null>(null);
  const [stage, setStage] = useState({ w: 0, h: 0 });

  useEffect(() => {
    const el = stageRef.current;
    if (!el) return;
    const update = () => setStage({ w: el.clientWidth, h: el.clientHeight });
    update();
    const observer = new ResizeObserver(update);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const pages = useMemo(
    () => Array.from(new Set((layout.widgets ?? []).map((w) => w.page ?? 0))).sort((a, b) => a - b),
    [layout.widgets],
  );
  const activePage = pages.includes(page) ? page : pages[0] ?? 0;
  const widgets = (layout.widgets ?? []).filter((w) => (w.page ?? 0) === activePage);
  const portrait = (layout.orientation ?? "landscape").toLowerCase() === "portrait";
  const minDim = Math.min(stage.w, stage.h);
  const dpadMask = DPAD_BITS.up | DPAD_BITS.down | DPAD_BITS.left | DPAD_BITS.right;

  return (
    <div className="layout-mirror">
      <div className="kv-row" style={{ alignItems: "flex-start", gap: 12 }}>
        <div>
          <div style={{ fontSize: 13, fontWeight: 600 }}>
            Detected Layout: <span style={{ color: "var(--text-primary)" }}>{layout.name || layout.id}</span>
          </div>
          <div className="mono" style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 2 }}>
            {layout.id} · {portrait ? "Portrait" : "Landscape"} · {layout.widgets?.length ?? 0} controls
          </div>
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          {pages.length > 1 && (
            <div className="segmented" role="group" aria-label="Controller page">
              {pages.map((p) => (
                <button
                  key={p}
                  type="button"
                  className={activePage === p ? "active" : ""}
                  onClick={() => setPage(p)}
                >
                  P{p + 1}
                </button>
              ))}
            </div>
          )}
          <span className="status-pill mono">P{slot.player_slot} · {slot.device_name ?? "Phone"}</span>
        </div>
      </div>

      <div
        ref={stageRef}
        className={`layout-mirror-stage ${portrait ? "portrait" : ""}`}
        aria-label={`Equipped controller mirror: ${layout.name || layout.id}`}
      >
        {stage.w > 0 &&
          widgets.map((widget) => {
            const wPx = Math.max(18, (widget.width ?? 0.1) * minDim);
            const hPx = Math.max(18, (widget.height ?? widget.width ?? 0.1) * minDim);
            const left = widget.x * stage.w - wPx / 2;
            const top = widget.y * stage.h - hPx / 2;
            const active = widgetActive(widget, slot);
            const color = widget.color ?? "#E11D48";
            const isStick = widget.kind?.toUpperCase() === "ANALOG_STICK";
            const isDpad = widget.kind?.toUpperCase() === "DPAD" || widget.binding === "dpad";
            const isTouchpad = widget.kind?.toUpperCase() === "TOUCHPAD";
            const isLeftStick = widget.binding !== "right_stick";
            const sx = isLeftStick ? slot.live_lx : slot.live_rx;
            const sy = isLeftStick ? slot.live_ly : slot.live_ry;

            if (isDpad) {
              return (
                <div
                  key={widget.id}
                  className="layout-mirror-widget layout-mirror-dpad"
                  style={{ left, top, width: wPx, height: hPx, color }}
                  title={widget.label ?? "D-Pad"}
                >
                  <span className={`lm-dpad-dir up ${(slot.live_buttons & DPAD_BITS.up) !== 0 ? "active" : ""}`}>▲</span>
                  <span className={`lm-dpad-dir left ${(slot.live_buttons & DPAD_BITS.left) !== 0 ? "active" : ""}`}>◀</span>
                  <span className={`lm-dpad-dir right ${(slot.live_buttons & DPAD_BITS.right) !== 0 ? "active" : ""}`}>▶</span>
                  <span className={`lm-dpad-dir down ${(slot.live_buttons & DPAD_BITS.down) !== 0 ? "active" : ""}`}>▼</span>
                  <span
                    className="lm-dpad-core"
                    style={{
                      opacity: (slot.live_buttons & dpadMask) !== 0 ? 1 : 0.35,
                      background: hexToRgba(color, 0.4),
                    }}
                  />
                </div>
              );
            }

            return (
              <div
                key={widget.id}
                className={`layout-mirror-widget ${isStick ? "stick" : ""} ${isTouchpad ? "touchpad" : ""}`}
                style={{
                  left,
                  top,
                  width: wPx,
                  height: hPx,
                  borderRadius: widgetRadius(widget),
                  borderColor: hexToRgba(color, active ? 0.95 : 0.5),
                  background: isTouchpad
                    ? "linear-gradient(135deg, rgba(148,163,184,0.16), rgba(148,163,184,0.05))"
                    : hexToRgba(color, active ? 0.42 : 0.12),
                  boxShadow: active ? `0 0 18px ${hexToRgba(color, 0.55)}` : "none",
                  color: active ? "#ffffff" : "var(--text-secondary)",
                }}
                title={`${widget.label ?? widget.id} · ${widget.binding || widget.kind || "control"}`}
              >
                {isStick ? (
                  <>
                    <span className="lm-stick-ring" style={{ borderColor: hexToRgba(color, 0.55) }} />
                    <span
                      className="lm-stick-knob"
                      style={{
                        width: Math.max(10, wPx * 0.34),
                        height: Math.max(10, wPx * 0.34),
                        background: hexToRgba(color, active ? 0.95 : 0.65),
                        transform: `translate(${sx * wPx * 0.24}px, ${-sy * wPx * 0.24}px)`,
                      }}
                    />
                    <span className="lm-widget-label">{widget.label ?? ""}</span>
                  </>
                ) : isTouchpad ? (
                  <>
                    <span className="lm-touchpad-grid" />
                    <span className="lm-widget-label">{widget.label ?? ""}</span>
                  </>
                ) : (
                  <span className="lm-widget-label">
                    {widget.ps_symbol ? psGlyph(widget.ps_symbol) : widget.label ?? widget.kind ?? ""}
                  </span>
                )}
              </div>
            );
          })}
      </div>

      <div className="kv-row mono tabular" style={{ fontSize: 11, color: "var(--text-muted)" }}>
        <span>LS ({slot.live_lx.toFixed(2)}, {slot.live_ly.toFixed(2)})</span>
        <span>RS ({slot.live_rx.toFixed(2)}, {slot.live_ry.toFixed(2)})</span>
        <span>BTN 0x{(slot.live_buttons ?? 0).toString(16).toUpperCase().padStart(4, "0")}</span>
      </div>
    </div>
  );
}

function psGlyph(symbol: string) {
  switch (symbol.toLowerCase()) {
    case "cross":
      return "✕";
    case "circle":
      return "◯";
    case "square":
      return "□";
    case "triangle":
      return "△";
    default:
      return symbol;
  }
}

import { useState } from "react";
import QrCodeBox from "./QrCodeBox";

interface StudioWidget {
  id: string;
  label: string;
  kind: "analog_stick" | "button" | "dpad" | "trigger" | "touchpad" | "shift_button" | "radial_menu";
  x: number;
  y: number;
  w: number;
  h: number;
  shape: "circle" | "pill" | "rounded_rect";
  binding: string;
  shiftedBinding?: string;
  page: number;
}

const PRESETS: Record<string, { name: string; widgets: StudioWidget[] }> = {
  standard: {
    name: "Standard Dual-Stick",
    widgets: [
      { id: "lb", label: "LB", kind: "button", x: 14, y: 16, w: 12, h: 11, shape: "pill", binding: "lb", page: 0 },
      { id: "lt", label: "LT", kind: "trigger", x: 28, y: 16, w: 12, h: 11, shape: "pill", binding: "lt", page: 0 },
      { id: "rb", label: "RB", kind: "button", x: 72, y: 16, w: 12, h: 11, shape: "pill", binding: "rb", page: 0 },
      { id: "rt", label: "RT", kind: "trigger", x: 86, y: 16, w: 12, h: 11, shape: "pill", binding: "rt", page: 0 },
      { id: "ls", label: "LS", kind: "analog_stick", x: 18, y: 60, w: 18, h: 30, shape: "circle", binding: "left_stick", page: 0 },
      { id: "rs", label: "RS", kind: "analog_stick", x: 64, y: 68, w: 16, h: 27, shape: "circle", binding: "right_stick", page: 0 },
      { id: "n", label: "N", kind: "button", x: 84, y: 42, w: 8, h: 14, shape: "circle", binding: "north", shiftedBinding: "save_state", page: 0 },
      { id: "e", label: "E", kind: "button", x: 91, y: 56, w: 8, h: 14, shape: "circle", binding: "east", shiftedBinding: "load_state", page: 0 },
      { id: "s", label: "S", kind: "button", x: 84, y: 70, w: 8, h: 14, shape: "circle", binding: "south", page: 0 },
      { id: "w", label: "W", kind: "button", x: 77, y: 56, w: 8, h: 14, shape: "circle", binding: "west", page: 0 },
      { id: "shift", label: "SHIFT", kind: "shift_button", x: 50, y: 20, w: 13, h: 11, shape: "pill", binding: "shift_layer_1", page: 0 },
      { id: "radial", label: "RADIAL", kind: "radial_menu", x: 50, y: 54, w: 26, h: 42, shape: "circle", binding: "radial_menu_4", page: 1 },
    ],
  },
  wiiu_yuzu: {
    name: "Handheld Touchpad (Wii U / Switch)",
    widgets: [
      { id: "ls", label: "LS", kind: "analog_stick", x: 14, y: 60, w: 16, h: 28, shape: "circle", binding: "left_stick", page: 0 },
      { id: "touch", label: "EMULATOR TOUCHPAD", kind: "touchpad", x: 50, y: 55, w: 38, h: 52, shape: "rounded_rect", binding: "dsu_touch", page: 0 },
      { id: "n", label: "N", kind: "button", x: 85, y: 42, w: 8, h: 14, shape: "circle", binding: "north", page: 0 },
      { id: "e", label: "E", kind: "button", x: 92, y: 56, w: 8, h: 14, shape: "circle", binding: "east", page: 0 },
      { id: "s", label: "S", kind: "button", x: 85, y: 70, w: 8, h: 14, shape: "circle", binding: "south", page: 0 },
      { id: "w", label: "W", kind: "button", x: 78, y: 56, w: 8, h: 14, shape: "circle", binding: "west", page: 0 },
      { id: "radial", label: "RADIAL", kind: "radial_menu", x: 50, y: 54, w: 26, h: 42, shape: "circle", binding: "radial_menu_4", page: 1 },
    ],
  },
};

export default function ControllerStudioView() {
  const [presetKey, setPresetKey] = useState<string>("standard");
  const [widgets, setWidgets] = useState<StudioWidget[]>(PRESETS.standard.widgets);
  const [selectedId, setSelectedId] = useState<string>("ls");
  const [orientation, setOrientation] = useState<"landscape" | "portrait">("landscape");
  const [page, setPage] = useState<number>(0);
  const [shiftPreview, setShiftPreview] = useState(false);
  const [showQr, setShowQr] = useState(false);
  const [exportNote, setExportNote] = useState<string | null>(null);
  const [showImport, setShowImport] = useState(false);
  const [importText, setImportText] = useState("");

  const selected = widgets.find((w) => w.id === selectedId) ?? widgets[0];

  const loadPreset = (key: string) => {
    setPresetKey(key);
    const list = PRESETS[key].widgets.map((w) => ({ ...w }));
    setWidgets(list);
    setSelectedId(list[0].id);
  };

  const updateSelected = (patch: Partial<StudioWidget>) => {
    if (!selected) return;
    setWidgets((prev) => prev.map((w) => (w.id === selected.id ? { ...w, ...patch } : w)));
  };

  const handleImportJson = () => {
    try {
      if (importText.length > 65536) throw new Error("Layout file exceeds 64 KB limit");
      const parsed = JSON.parse(importText);
      if (parsed?.schema_version !== 1 || !Array.isArray(parsed.landscape_widgets)) {
        throw new Error("Invalid schema_version or missing landscape_widgets");
      }
      if (parsed.landscape_widgets.length > 64) {
        throw new Error("Widget count exceeds maximum (64)");
      }
      const allowedKinds = new Set(["analog_stick", "button", "dpad", "trigger", "touchpad", "shift_button", "radial_menu"]);
      const allowedShapes = new Set(["circle", "pill", "rounded_rect"]);
      const loaded: StudioWidget[] = parsed.landscape_widgets.map((w: Record<string, unknown>, i: number) => {
        const kind = typeof w.kind === "string" && allowedKinds.has(w.kind) ? (w.kind as StudioWidget["kind"]) : "button";
        const shape = typeof w.shape === "string" && allowedShapes.has(w.shape) ? (w.shape as StudioWidget["shape"]) : "circle";
        const x = Math.min(95, Math.max(5, Number(w.x ?? 0.5) * 100));
        const y = Math.min(95, Math.max(5, Number(w.y ?? 0.5) * 100));
        const wd = Math.min(80, Math.max(4, Number(w.width ?? 0.12) * 100));
        const h = Math.min(80, Math.max(4, Number(w.height ?? 0.14) * 100));
        return {
          id: String(w.id ?? `imp_${i}`).slice(0, 32),
          label: String(w.label ?? "BTN").slice(0, 20),
          kind,
          x,
          y,
          w: wd,
          h,
          shape,
          binding: String(w.binding ?? "south").slice(0, 32),
          shiftedBinding: typeof w.shifted_binding === "string" ? w.shifted_binding.slice(0, 32) : undefined,
          page: Number(w.page ?? 0) === 1 ? 1 : 0,
        };
      });
      if (loaded.length === 0) throw new Error("Layout contains no widgets");
      setWidgets(loaded);
      setSelectedId(loaded[0].id);
      setShowImport(false);
      setImportText("");
      setExportNote(`Imported ${loaded.length} validated widgets`);
      setTimeout(() => setExportNote(null), 2500);
    } catch (e) {
      setExportNote(e instanceof Error ? e.message : "Invalid layout JSON");
      setTimeout(() => setExportNote(null), 3500);
    }
  };

  const handleExportJson = () => {
    const payload = {
      schema_version: 1,
      id: `studio_${presetKey}`,
      name: PRESETS[presetKey].name,
      orientation: "adaptive",
      landscape_widgets: widgets.map((w) => ({
        id: w.id,
        kind: w.kind,
        label: w.label,
        x: Number((w.x / 100).toFixed(3)),
        y: Number((w.y / 100).toFixed(3)),
        width: Number((w.w / 100).toFixed(3)),
        height: Number((w.h / 100).toFixed(3)),
        shape: w.shape,
        binding: w.binding,
        shifted_binding: w.shiftedBinding ?? null,
      })),
    };
    navigator.clipboard?.writeText(JSON.stringify(payload, null, 2)).catch(() => {});
    setExportNote("Copied Schema v1 JSON layout to clipboard");
    setTimeout(() => setExportNote(null), 2500);
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 14 }}>
      <div className="panel" style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: 10 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
          <select
            className="select-control"
            value={presetKey}
            onChange={(e) => loadPreset(e.target.value)}
            aria-label="Layout preset"
          >
            <option value="standard">Preset: Standard Dual-Stick</option>
            <option value="wiiu_yuzu">Preset: Handheld Touchpad (Wii U / Switch)</option>
          </select>
          <div className="segmented">
            <button
              className={orientation === "landscape" ? "active" : ""}
              onClick={() => setOrientation("landscape")}
            >
              Landscape
            </button>
            <button
              className={orientation === "portrait" ? "active" : ""}
              onClick={() => setOrientation("portrait")}
            >
              Portrait
            </button>
          </div>
          <div className="segmented">
            <button className={page === 0 ? "active" : ""} onClick={() => setPage(0)}>Page 1</button>
            <button className={page === 1 ? "active" : ""} onClick={() => setPage(1)}>Page 2</button>
          </div>
          <button
            className={`btn ${shiftPreview ? "btn-primary" : ""}`}
            onClick={() => setShiftPreview((v) => !v)}
          >
            {shiftPreview ? "Shift Layer: ON" : "Shift Layer: OFF"}
          </button>
        </div>

        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          {exportNote && <span className="status-pill">{exportNote}</span>}
          <button className="btn" onClick={() => setShowImport((v) => !v)}>
            {showImport ? "Close Import" : "Import JSON"}
          </button>
          <button className="btn" onClick={() => setShowQr((q) => !q)}>
            {showQr ? "Hide QR" : "QR Share"}
          </button>
          <button className="btn btn-primary" onClick={handleExportJson}>
            Export Schema v1 JSON
          </button>
        </div>
      </div>

      {showImport && (
        <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <h3 className="panel-title">Import Schema v1 Layout (Data-Only Validated)</h3>
          <textarea
            className="input"
            rows={4}
            placeholder="Paste Schema v1 JSON layout here..."
            value={importText}
            onChange={(e) => setImportText(e.target.value)}
            style={{ fontFamily: "var(--font-mono)", fontSize: 12 }}
          />
          <div style={{ display: "flex", gap: 8 }}>
            <button className="btn btn-primary" onClick={handleImportJson}>Validate &amp; Load</button>
            <button className="btn" onClick={() => setShowImport(false)}>Cancel</button>
          </div>
        </div>
      )}

      {showQr && (
        <div className="panel" style={{ display: "flex", alignItems: "center", gap: 16 }}>
          <QrCodeBox
            value={JSON.stringify({ schema_version: 1, id: `studio_${presetKey}`, name: PRESETS[presetKey].name })}
            size={128}
          />
          <div>
            <h3 className="panel-title">Peer-to-Peer QR Layout Share</h3>
            <p className="panel-sub">Scan or export Schema v1 JSON directly without any cloud server.</p>
          </div>
        </div>
      )}

      <div className="studio-workspace">
        <div className="studio-stage">
          <div
            className="studio-canvas"
            style={{
              aspectRatio: orientation === "landscape" ? "16 / 9" : "9 / 16",
              maxWidth: orientation === "landscape" ? "100%" : 290,
            }}
          >
            {widgets.filter((w) => w.page === page).map((w) => {
              const displayLabel =
                shiftPreview && w.shiftedBinding ? w.shiftedBinding.toUpperCase() : w.label;
              return (
                <button
                  key={w.id}
                  type="button"
                  onClick={() => setSelectedId(w.id)}
                  className={`studio-widget ${selected?.id === w.id ? "selected" : ""}`}
                  style={{
                    left: `${w.x}%`,
                    top: `${w.y}%`,
                    width: `${w.w}%`,
                    height: `${w.h}%`,
                    borderRadius:
                      w.shape === "circle" ? "999px" : w.shape === "pill" ? "999px" : "10px",
                  }}
                >
                  {displayLabel}
                </button>
              );
            })}
          </div>
        </div>

        {selected && (
          <div className="panel" style={{ display: "flex", flexDirection: "column", gap: 12 }}>
            <div className="panel-header" style={{ marginBottom: 4 }}>
              <div>
                <h3 className="panel-title">Widget Inspector</h3>
                <p className="panel-sub mono">
                  id: {selected.id} ({selected.kind})
                </p>
              </div>
            </div>

            <label className="kv-row">
              <span className="kv-label">Label</span>
              <input
                className="text-input"
                style={{ width: 140 }}
                value={selected.label}
                onChange={(e) => updateSelected({ label: e.target.value.slice(0, 20) })}
              />
            </label>

            <label className="kv-row">
              <span className="kv-label">Binding</span>
              <input
                className="text-input mono"
                style={{ width: 140 }}
                value={selected.binding}
                onChange={(e) => updateSelected({ binding: e.target.value })}
              />
            </label>

            <div>
              <div className="kv-row">
                <span className="kv-label">X Position</span>
                <span className="mono tabular">{selected.x}%</span>
              </div>
              <input
                type="range"
                min={5}
                max={95}
                value={selected.x}
                onChange={(e) => updateSelected({ x: Number(e.target.value) })}
                className="range-input"
              />
            </div>

            <div>
              <div className="kv-row">
                <span className="kv-label">Y Position</span>
                <span className="mono tabular">{selected.y}%</span>
              </div>
              <input
                type="range"
                min={5}
                max={95}
                value={selected.y}
                onChange={(e) => updateSelected({ y: Number(e.target.value) })}
                className="range-input"
              />
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

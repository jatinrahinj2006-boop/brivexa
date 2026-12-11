import { useEffect, useState } from "react";
import QRCode from "qrcode";

interface QrCodeBoxProps {
  value: string;
  size?: number;
}

export default function QrCodeBox({ value, size = 156 }: QrCodeBoxProps) {
  const [dataUrl, setDataUrl] = useState<string>("");

  useEffect(() => {
    let active = true;
    QRCode.toDataURL(value, {
      width: size,
      margin: 2,
      color: { dark: "#0b0d11", light: "#f8fafc" },
    })
      .then((url) => {
        if (active) setDataUrl(url);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [value, size]);

  if (!dataUrl) return null;
  return (
    <img
      src={dataUrl}
      width={size}
      height={size}
      alt="QR Code"
      style={{
        borderRadius: 10,
        border: "1px solid var(--border-strong)",
        display: "block",
      }}
    />
  );
}

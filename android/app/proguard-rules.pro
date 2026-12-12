# Brivexa Android ProGuard / R8 rules
#
# Release builds enable R8 (`isMinifyEnabled = true`). The libraries used by
# Brivexa (Compose, CameraX, ML Kit barcode scanning, BouncyCastle, ZXing) ship
# their own consumer rules, so no extra keeps are required today.
#
# Add rules here only if a release build fails or a reflection-based dependency
# breaks after shrinking. Keep this file in sync with any new library.

# Releasing Brivexa

This is the complete first-time release guide. You do **not** need a Play Store
account or paid code-signing certificate to publish Brivexa. Releases are plain
GitHub Releases with downloadable files.

---

## 0. How a release works (big picture)

```
push a tag (v0.1.0)
        │
        ▼
GitHub Actions → .github/workflows/release.yml
        │
        ├── Linux job    → .deb + .AppImage
        ├── Windows job  → NSIS .exe installer
        └── Android job  → signed .apk (or debug .apk if no signing secret)
        │
        ▼
publish job → SHA256SUMS.txt + DRAFT GitHub Release
        │
        ▼
you review the draft and press "Publish release"
```

The workflow deliberately creates a **draft**. Nothing becomes public until you
click **Publish release**.

---

## 1. One-time setup

### 1.1 Android signing key (recommended)

Without a signing key, the Android job still attaches a **debug** APK named
`...-android-debug-unsigned.apk`. That is fine for testing, but users cannot
upgrade it cleanly later. Create a real key once and never lose it.

```bash
# Pick a safe place OUTSIDE the repository.
cd ~/secure   # create it if needed: mkdir -p ~/secure && cd ~/secure

keytool -genkeypair -v \
  -keystore brivexa-release.jks \
  -alias brivexa \
  -keyalg RSA -keysize 4096 -validity 10000

# Base64 for GitHub Actions (single line):
base64 -w0 brivexa-release.jks > brivexa-release.jks.b64
```

> **Back up `brivexa-release.jks` and its passwords offline.** If you lose the
> key you cannot publish updates that existing users can install over the old
> version. Never commit the keystore — `.gitignore` already blocks `*.jks`.

Add four repository secrets (GitHub → repo → **Settings → Secrets and variables
→ Actions → New repository secret**), or with the GitHub CLI:

```bash
gh secret set ANDROID_KEYSTORE_BASE64   < brivexa-release.jks.b64
gh secret set ANDROID_KEYSTORE_PASSWORD   # paste the store password
gh secret set ANDROID_KEY_ALIAS           # brivexa
gh secret set ANDROID_KEY_PASSWORD        # paste the key password
```

The workflow writes these into `android/keystore.properties` at build time.
That file is gitignored and never leaves the runner.

### 1.2 Actions permissions

The release workflow already declares `permissions: contents: write`, which is
what `GITHUB_TOKEN` needs to create a release. No extra setting is required.

---

## 2. Cut a release (every time)

### Step 1 — bump the version

Keep these in sync (the desktop and Android versions should match the tag):

| File | Field |
| --- | --- |
| `core/Cargo.toml` | `[workspace.package] version` |
| `desktop/src-tauri/tauri.conf.json` | `"version"` |
| `desktop/src-tauri/Cargo.toml` | `version` |
| `android/app/build.gradle.kts` | `versionName` + `versionCode` (defaults; CI overrides them at build time) |
| `CHANGELOG.md` | new `## [x.y.z] - YYYY-MM-DD` section |

CI sets the Android `versionName` from the tag and `versionCode` from the
workflow run number, so the APK always has a monotonically increasing code.

### Step 2 — test and commit

```bash
cd /home/zero/Brivexa

# Rust core
(cd core && cargo test --workspace && cargo fmt --all -- --check)

# Desktop UI + Linux bundle (smoke test)
(cd desktop && npm ci && npm run build)
(cd desktop && npm run tauri build -- --bundles deb)

# Android release build (unsigned is fine locally)
(cd android && ./gradlew testDebugUnitTest assembleRelease)

git add -A
git commit -m "chore(release): v0.1.0"
git push origin master
```

Wait for the normal **CI** workflow to pass:
`https://github.com/jatinrahinj2006-boop/brivexa/actions`

### Step 3 — tag and push

```bash
git tag -a v0.1.0 -m "Brivexa v0.1.0"
git push origin v0.1.0
```

Pushing the tag starts the **Release** workflow. Watch it here:
`https://github.com/jatinrahinj2006-boop/brivexa/actions/workflows/release.yml`

### Step 4 — review and publish the draft

1. Open **Releases** in the repository sidebar.
2. Open the new **draft** `Brivexa v0.1.0`.
3. Download each asset once and check it:
   - Linux: `sudo apt install ./Brivexa-0.1.0-linux-amd64.deb` or
     `chmod +x *.AppImage && ./Brivexa-0.1.0-linux-amd64.AppImage`
   - Windows: run the `...-setup.exe` (SmartScreen warning is expected).
   - Android: `adb install -r Brivexa-0.1.0-android.apk`.
4. Verify checksums:

   ```bash
   sha256sum -c SHA256SUMS.txt
   ```

5. Edit the release notes if needed, then click **Publish release**.

---

## 3. What gets attached

| Asset | Built by | Notes |
| --- | --- | --- |
| `Brivexa-<ver>-linux-amd64.deb` | Linux job | Bundles `brivexa-agent` in `/usr/lib/Brivexa/` |
| `Brivexa-<ver>-linux-amd64.AppImage` | Linux job | Portable, no install |
| `Brivexa-<ver>-windows-x64-setup.exe` | Windows job | Unsigned NSIS installer; bundles the agent |
| `Brivexa-<ver>-android.apk` | Android job | Signed with your secrets |
| `Brivexa-<ver>-android-debug-unsigned.apk` | Android job | Only when signing secrets are absent |
| `SHA256SUMS.txt` | publish job | Checksums for every asset |

---

## 4. Manual fallback (no GitHub Actions)

If Actions is unavailable, build and upload by hand:

```bash
# Linux
cd desktop
npm ci && npm run tauri build -- --bundles deb,appimage

# Windows (on a Windows machine)
cd desktop
npm ci && npm run tauri build -- --bundles nsis

# Android
cd android
./gradlew assembleRelease   # needs android/keystore.properties for signing

# Checksums
cd <artifact-folder>
sha256sum * > SHA256SUMS.txt
```

Then create a release manually:

```bash
gh release create v0.1.0 \
  --title "Brivexa v0.1.0" \
  --notes-file CHANGELOG.md \
  <artifact files...>
```

---

## 5. Troubleshooting

| Symptom | Fix |
| --- | --- |
| Android asset is `debug-unsigned` | The four Android secrets are missing or empty. Add them and re-run the workflow. |
| `Release` job cannot create a release | Check the workflow has `permissions: contents: write` (it does by default in this repo). |
| Windows job fails on `ViGEmClient.dll` | The DLL is **not** bundled by design; only the agent is. The app looks for the DLL at runtime. |
| AppImage will not start on old Ubuntu | Needs FUSE; install `libfuse2`, or use the `.deb`. |
| `.deb` app cannot find the agent | Confirm `dpkg-deb -c Brivexa-*.deb \| grep brivexa-agent` shows `usr/lib/Brivexa/brivexa-agent` as executable. |
| Desktop shows "Connection refused" | You launched the **debug** binary without Vite. Use the release build or `scripts/linux/run-desktop.sh`. |

---

## 6. After the first release

- Keep the signing keystore offline and backed up.
- For each new release, repeat section 2 with a new tag (`v0.1.1`, `v0.2.0`, …).
- Never delete or move a published tag/asset; publish a new patch release
  instead.
- Consider code signing for Windows later; it removes the SmartScreen warning
  but is not required for the first release.

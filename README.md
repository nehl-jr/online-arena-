# Online Arena

A 24/7 PPSSPP Ad-Hoc multiplayer relay stack and a 1-click cloud-built Auto-Connect Android APK (`arm64-v8a`). Jump into online PSP fighting and co-op matches with friends anytime with zero manual network configuration.

> **Important Notice:** No game files, ROMs, or ISOs are included or distributed in this repository or its releases. Players must supply their own legally obtained game backups.

---

## Architecture

```text
online-arena-/
├── server/
│   ├── docker-compose.yml   # 24/7 adhocctl_server (27312) + aemu_postoffice (27313)
│   ├── data.json            # Sample Online Arena relay metadata
│   └── deploy.sh            # One-command Ubuntu/Debian VPS setup script
├── scripts/
│   └── patch_ppsspp.py      # Resilient PPSSPP networking & Android branding patcher
├── .github/workflows/
│   └── build-apk.yml        # 1-click GitHub Actions arm64-v8a APK builder & releaser
└── dashboard/
    └── index.html           # Lightweight static player download & quickstart page
```

---

## (a) Deploying the 24/7 Relay Server on a Linux VPS

Run on any Ubuntu/Debian VPS with a public IPv4 address (or domain pointing to it):

```bash
git clone https://github.com/nehl-jr/online-arena-.git
cd online-arena-/server
chmod +x deploy.sh
./deploy.sh
```

What `server/deploy.sh` does:
1. Installs Docker Engine and the Docker Compose plugin if missing.
2. Opens ports **`27312/tcp`** (`adhocctl_server`) and **`27313/tcp`** (`aemu_postoffice` relay) — plus their UDP ENet counterparts — in UFW.
3. Starts the stack in the background with `restart: always`.

> **Cloud Firewall Reminder:** If your VPS provider uses an external security group / firewall (AWS, GCP, Oracle Cloud, DigitalOcean, etc.), also allow inbound TCP/UDP on ports `27312` and `27313`.

---

## (b) Building the Auto-Connect Android APK (1-Click GitHub Actions)

1. Go to the **Actions** tab in this GitHub repository.
2. Select **Build Online Arena Android APK** (`.github/workflows/build-apk.yml`).
3. Click **Run workflow** and fill in:
   - **`server_host`** *(required)*: Your 24/7 VPS public IP or domain name.
   - **`app_name`** *(optional, default: `Online Arena`)*: Display name on Android.
   - **`ppsspp_tag`** *(optional, default: `v2.0.2`)*: Upstream PPSSPP release tag to build.
4. Once the workflow finishes, your installable `arm64-v8a` APK is automatically published to **GitHub Releases**.

### What gets pre-configured in the APK?
`scripts/patch_ppsspp.py` patches PPSSPP's defaults before compilation:
- **WLAN / Networking:** `Enabled` (`bEnableWlan = true`)
- **Built-in Ad-Hoc Server:** `Disabled` (`bEnableAdhocServer = false`)
- **PRO Ad-Hoc Server:** Set to your `server_host`
- **Port Offset:** `10000` (`iPortOffset = 10000`)
- **Packet Relay:** `Auto` / Enabled
- **Package ID:** `org.onlinearena.ppsspp` (installs side-by-side with stock PPSSPP)

---

## (c) Legal / Content Notice

This project contains **no game ROMs, ISOs, CSOs, or copyrighted PSP BIOS/firmware files**. It only provides server orchestration scripts, configuration patches, and build automation for the open-source PPSSPP emulator and `aemu_postoffice` relay stack.

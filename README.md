<!--
  Copyright (c) 2026 KodaHosting

  This file is part of KodaHosting (KodaNetwork).
  KodaHosting is free software: you can redistribute it and/or modify it under the
  terms of the GNU General Public License as published by the Free Software
  Foundation, version 3 of the License.

  KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
  WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
  PARTICULAR PURPOSE. See the GNU General Public License for more details.

  You should have received a copy of the GNU General Public License along with
  KodaHosting. If not, see <https://www.gnu.org/licenses/>.

  SPDX-FileCopyrightText: 2026 KodaHosting
  SPDX-License-Identifier: GPL-3.0-only
-->
<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="KodaHosting logo">
</p>

<h1 align="center">KodaHosting</h1>

<p align="center">
  <b>Run a Minecraft server directly on your Android phone: your hardware, your world, your rules.</b><br>
  Java &amp; Bedrock crossplay · one-tap modpacks · live console · 100% open source
</p>

<p align="center">
  <a href="https://github.com/libredroid-project/KodaNetwork/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/libredroid-project/KodaNetwork?include_prereleases&color=F0762B"></a>
  <a href="https://github.com/libredroid-project/KodaNetwork/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/libredroid-project/KodaNetwork/total?color=F0762B"></a>
  <a href="https://github.com/libredroid-project/KodaNetwork/blob/main/LICENSE"><img alt="License" src="https://img.shields.io/github/license/libredroid-project/KodaNetwork?color=F0762B"></a>
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android%2011%2B%20(arm64)-241C18">
</p>

---

## What is KodaHosting?

KodaHosting is an Android app that hosts real Minecraft servers on your own phone or tablet. No PC, no rented VPS, no monthly costs. Your worlds and files stay on your device, friends join through a built-in tunnel so your home IP stays private, and the app handles everything that normally requires Linux knowledge: server downloads, Java runtimes, port handling, plugin and mod installation, crash diagnosis.

Think of it as a full server control panel in your pocket: create a server, press START, share the join address.

## Features

- **All major server software**: Paper, Purpur, Folia, Vanilla, Forge, Fabric, NeoForge, plus PumpkinMC (native Rust server that boots in under a second with built-in Bedrock support)
- **Bedrock crossplay (beta)** via managed Geyser and Floodgate plugins on Paper, Purpur and Folia. Pumpkin uses its own Bedrock implementation.
- **Modpacks made easy**: search Modrinth in-app and install Fabric modpacks with dependency and checksum handling
- **Per-server Java**: JRE 8/17/21/25 downloaded on demand, auto-selected per software
- **Live console**: colored log output, real command input, quick commands
- **File manager**: browse, edit, import and export every server file, with protected managed keys
- **Network budgets**: rules like "1 GB mobile data per week" with warn, stop and block actions and a live traffic dashboard
- **Player tools**: live player list, heal/feed/kick/ban, stats and inventory viewer
- **Multi-language**: English, German, Chinese
- **Server tools** for performance history, test copies, storage and player requests. Open **… → ?** for test tips or see the [German walkthrough](SERVER-TOOLS.md).

## Requirements

| | |
|---|---|
| Device | Android 11 or newer (arm64 CPU) |
| RAM | at least 4 GB |
| Internet | required for tunnel and player connections |

## Download

Grab the latest APK from [Releases](https://github.com/libredroid-project/KodaNetwork/releases/latest) and install it (allow "install unknown apps" for your browser). Documentation is available in the app and on [host.kodanetwork.eu](https://host.kodanetwork.eu).

## Design the mobile app

Open the [mobile design guide](design/README.md) for an editable, offline HTML prototype, Android block previews and the full test list. A static design contribution is welcome. The prototype needs no account or Android build.

## Building from source

See [v0.149beta sources and checksums](distribution/v0.149beta/) for the native libraries, patches and additional downloads.

```bash
# requires JDK 21 (Gradle 8.9) and Android SDK with NDK r27
python3 distribution/v0.149beta/restore_native.py
cp -n app/src/main/cpp/secrets_local.h.example app/src/main/cpp/secrets_local.h
./gradlew :app:assembleDebug
# signed release bundle (store credentials required):
./gradlew :app:bundleRelease -PKEYSTORE_PW=... -PKEY_PW=...
```

Note: `secrets_local.h` is git-ignored. The placeholder from the example file is enough to compile; only the optional AI assistant needs a real value, and the tunnel token is fetched from the server at runtime anyway.

## Project structure

```
app/                  The Android app (UI, server service, tunnel, security)
app/src/main/cpp/     Native security layer (PraetorSecurity)
KodaDash/             On-device web console (served locally, tunneled to players)
supabase/             Edge functions + security SQL (device-token model)
```

Bundled server-side plugins (Lobby, KodaDash, Transfer) ship as compiled jars inside the app assets.

## How the cloud connection works

The app is designed so your server files never leave your phone. The cloud parts do three jobs:

1. **Supabase** (control plane): account login, server list, port allocation, DNS links and support tickets. The app talks to it through RPC functions protected by a per-device token that the app receives on first start.
2. **Edge Functions**: short serverless functions for port allocation, DNS records, email codes and tunnel credentials. Secrets (DNS API, mail, tunnel token) live as environment secrets, never in the app.
3. **frps relay** (data plane): an frp server on a simple VPS. Each running server opens an authenticated tunnel so players can join without exposing your home IP.

## Self-hosting: use your own Supabase and frps

The public source contains no server addresses or keys. Everything instance specific lives in `app/src/main/cpp/secrets_local.h` (git-ignored). To run your own backend:

1. **Supabase**: create a free project. Apply `supabase/migrations/*.sql` first, then `supabase/security_fix_*.sql`, then the remaining feature SQL (releases, extensions, notifications, KodaDash beta and profile avatar). Each file reloads the API schema. Create the storage buckets `artifacts`, `release_images`, `support_attachments`, `extension_assets` and `avatars` public, and `extension_packages` and `data_exports` private. Deploy the edge functions from `supabase/functions/`; the full secret list is in `supabase/README.md` (`FRP_TOKEN`, `RESEND_API_KEY`, `KODA_MAIL_FROM`, `OTP_PEPPER`, `OPENROUTER_KEY`, `IONOS_API_PREFIX`, `IONOS_API_SECRET`, `ACME_HOOK_TOKEN`, `JDK_STORAGE_BUCKET`, `OPENJDK17_SHA256_*`).
2. **frps**: rent any small VPS, install [frp](https://github.com/fatedier/frp), open ports 7000 plus 30000-59999 and start from `vps-https/frps.toml.example`. Its `auth.token` must be the same value as the `FRP_TOKEN` function secret.
3. **secrets_local.h**: copy `secrets_local.h.example`, encode your values (each char XOR 0x4B) and fill `SUPABASE_URL_OBF`, `SUPABASE_ANON_OBF`, `BORE_HOST_OBF`, or use a generator script of your choice.
4. Build, done. The official KodaHosting app uses the same mechanism with its own (private) configuration. The long-form self-hosting guide is at [host.kodanetwork.eu/docs](https://host.kodanetwork.eu/docs). The public snapshot ships the lobby plugin with an empty `supabase_anon_key`; set your own project's anon key in `plugins/KodaLobbyPlugin/config.yml` if you use the lobby.

## Legal

- **License:** [GNU GPL v3](LICENSE)
- Privacy Policy, Terms of Service and Imprint are bundled in the app (Licenses tab) and available at [host.kodanetwork.eu](https://host.kodanetwork.eu)
- KodaHosting is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.
- The optional "Ask AI" feature sends log excerpts to OpenRouter (rotating free models) only when explicitly tapped and consented; see the in-app Privacy Policy.

## Support

Found a bug or a crash the analyzer does not recognize? Open an [issue](https://github.com/libredroid-project/KodaNetwork/issues) and include the console log (Files, logs/latest.log).

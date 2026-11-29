<div align="center">

<a href="https://glc-works.github.io/mihon-sync/">
    <img src="./.github/assets/logo.png" alt="Mihon Sync logo" title="Mihon Sync" width="80"/>
</a>

# Mihon Sync

### Seamless multi-device sync & smooth source migration — a fork of [Mihon](https://github.com/mihonapp/mihon)

Read manga, webtoons, and comics across your Android phone and tablet with zero-server delta sync and full Mihon extension compatibility.

[![Download](https://img.shields.io/badge/Download-glc--works.github.io%2Fmihon--sync-C93B2B?style=for-the-badge)](https://glc-works.github.io/mihon-sync/)
[![Releases](https://img.shields.io/github/v/release/glc-works/mihon-sync?include_prereleases&label=Release&style=for-the-badge&color=27303D)](https://github.com/glc-works/mihon-sync/releases)

[![Build & Test](https://img.shields.io/github/actions/workflow/status/glc-works/mihon-sync/build.yml?branch=main&labelColor=27303D)](https://github.com/glc-works/mihon-sync/actions/workflows/build.yml)
[![License: Apache-2.0](https://img.shields.io/github/license/glc-works/mihon-sync?labelColor=27303D&color=0877d2)](/LICENSE)

</div>

> **Fork notice:** **Mihon Sync** is an independent public fork of [mihonapp/mihon](https://github.com/mihonapp/mihon) maintained by [GLC Works](https://github.com/glc-works). Please report bugs or sync-related issues in [this repository's issue tracker](https://github.com/glc-works/mihon-sync/issues) rather than upstream Mihon.

## Download

- **Landing page (easiest on Android):** <https://glc-works.github.io/mihon-sync/>
- **GitHub Releases:** <https://github.com/glc-works/mihon-sync/releases>
- **Package ID:** `id.glcode.mihonsync` (installs cleanly side-by-side with official Mihon `app.mihon`)
- **Requires:** Android 8.0 (API 26) or higher

## What's Added Over Upstream Mihon

### 1. Zero-Server Per-Device Delta Sync (`:sync`)
- **No sync server required:** each device only writes to its own remote folder (`devices/<device_id>/head.json`, `ops/*.jsonl.gz`, and periodic `snapshot-*.jsonl.gz` compaction) — zero cross-device write races and `< 2 KB` gzipped deltas.
- **Storage backends:**
  - **1-click GLC Account → GLC Drive** (OIDC PKCE via `account.glcode.id`, with multi-mailbox selection and device token revocation on disconnect)
  - **Custom WebDAV** (Basic Auth)
  - **Custom S3-compatible** (AWS SigV4 — works with Cloudflare R2, MinIO, AWS S3, Backblaze B2, etc.)
- **Encrypted credentials at rest:** tokens, passwords, and secret keys are stored with AndroidKeyStore AES-256-GCM.
- **v1 Sync Scope:**
  - Reading history (`read_at`, `read_duration`) + delete & clear-all tombstones (anti-zombie)
  - Chapter progress (`read`, debounced mid-chapter `last_page_read`, `bookmark`) + LWW conflict protection + lightweight metadata stubs so history renders immediately on new devices
  - Library favorites (+ un-favorite tombstones) & Categories (create, rename, reorder, delete)
  - Extension Stores (`ExtensionStoreRepository`)

### 2. Smooth Source Migration (`MigrateMangaUseCase`)
- Migrates **reading history** and mid-chapter **`last_page_read`** alongside read/bookmark flags and fetch dates.
- Adds **fallback chapter matching** (`ChapterMigrationMatcher`) for unnumbered/special chapters (normalized title matching), single-chapter oneshots, and scanlator tie-breaking.
- Isolates tracker and custom cover failures as non-fatal so chapter/history migration completes reliably.
- Publishes a single atomic **`MANGA_MIGRATED`** sync event with a `MANGA_MIGRATED_FROM` tombstone so stale deltas from peer devices never resurrect the old source entry as a zombie.

### 3. Low-Conflict Architecture & 100% Extension Compatibility
- **Zero edits** to `:source-api`, `:domain`, `:data`, `NetworkHelper`/Cloudflare, `MetroInjektRegistrar` (7 `Injekt` bindings), `ExtensionLoader`, core `.sqm` migrations, or `.tachibk` backup/restore.
- Isolated into `:sync`, `:i18n-fork`, `gradle/fork.versions.toml`, and a separate local SQLite database (`sync_state.db`) using Metro `@ContributesBinding(replaces = [...])` repository decorators and minimal `// FORK -->` hooks in `:app`.
- Upstream Mihon Firebase/Crashlytics telemetry is disabled by default for the fork package.

## Quick Setup

1. Install **Mihon Sync** from <https://glc-works.github.io/mihon-sync/>.
2. Open **Settings → Cloud Sync** and tap **Sign in with GLC Account** (or configure Custom WebDAV / S3).
3. Sign in with the same account on your tablet or second Android device — library, categories, reading history, and exact page progress sync automatically.

## Upstream & Credits

Mihon Sync builds directly on top of the incredible work of the **[Mihon Open Source Project](https://github.com/mihonapp/mihon)** and its contributors.

<div align="center">

<a href="https://github.com/mihonapp/mihon/graphs/contributors">
    <img src="https://contrib.rocks/image?repo=mihonapp/mihon" alt="Mihon app contributors" title="Mihon app contributors" width="800"/>
</a>

### Disclaimer

The developers of this application have no affiliation with any content providers, and this application hosts zero content.

### License

<pre>
Copyright © 2015 Javier Tomás
Copyright © 2024 Mihon Open Source Project
Copyright © 2026 GLC Works (Mihon Sync modifications)

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
</pre>

</div>

const REPO = "glc-works/mihon-sync";
const RELEASES_URL = `https://github.com/${REPO}/releases`;
const FALLBACK_TAG = "v0.21.3-sync.45";
const FALLBACK_ARM64_URL = `${RELEASES_URL}/download/${FALLBACK_TAG}/mihon-sync-${FALLBACK_TAG}-arm64-v8a.apk`;
const FALLBACK_UNIVERSAL_URL = `${RELEASES_URL}/download/${FALLBACK_TAG}/mihon-sync-${FALLBACK_TAG}-universal.apk`;
const FALLBACK_NOGMS_ARM64_URL = `${RELEASES_URL}/download/${FALLBACK_TAG}/mihon-sync-${FALLBACK_TAG}-nogms_arm64-v8a.apk`;
const FALLBACK_CLEAN_ARM64_URL = `${RELEASES_URL}/download/${FALLBACK_TAG}/mihon-sync-${FALLBACK_TAG}-clean_arm64-v8a.apk`;

const DESKTOP_REPO = "glc-works/msync";
const DESKTOP_RELEASES_URL = `https://github.com/${DESKTOP_REPO}/releases`;
const DESKTOP_FALLBACK_TAG = "desktop-v0.1.0";

const CHANNELS = {
  stable: { tag: /^v\d/, pkg: "id.glcode.mihonsync" },
  nightly: { tag: /^r\d+$/, pkg: "id.glcode.mihonsync.debug" },
};

const COPY = {
  id: {
    nav_home: "Beranda",
    nav_download: "Unduh",
    nav_docs: "Panduan",
    nav_changelogs: "Changelog",
    home_kicker: "OPEN-SOURCE MIHON FORK + RUST MSYNC-CORE",
    home_h1: "Satu pustaka. Semua layar. Tanpa server sync.",
    home_lead:
      "Sinkronkan riwayat baca, halaman terakhir, kategori, tracker, dan multi-profile encrypted vault langsung ke GLC Drive, WebDAV, atau S3 milikmu—tetap 100% kompatibel ekstensi & backup Mihon.",
    st_zero: "ZERO SERVER!",
    st_delta: "DELTA < 2 KB",
    st_ext: "100% EKSTENSI MIHON",
    hero_bubble: "Baca di kereta pakai HP, lanjut di laptop tepat di halaman terakhir!",
    showcase_title: "LIVE PREVIEW · DESKTOP + ANDROID",
    showcase_badge: "SAMA PERSIS DI SEMUA LAYAR",
    comic_kicker: "CARA KERJA · 3 PANEL",
    comic_h2: "Dari komuter pagi sampai santai malam, ceritamu tidak pernah putus.",
    comic_sub:
      "Bukan sihir server rahasia—hanya file delta mungil yang meluncur aman lewat cloud storage milikmu sendiri.",
    c1_t: "Di Jalan · Android (Mihon Sync)",
    c1_b: "Baca bebas pakai ekstensi Mihon favoritmu. Begitu tutup bab, halaman terakhir langsung dicatat.",
    c2_t: "Meluncur < 2 KB · Cloud Milikmu",
    c2_b: "Delta Gzipped JSONL (atau vault terenkripsi .mse2) dikirim langsung ke GLC Drive, WebDAV, atau S3/R2.",
    c3_t: "Di Rumah · Desktop & Web PWA",
    c3_b: "Buka laptop atau iPad—pustaka, cover, kategori, dan halaman terakhirmu sudah rapi menunggu.",
    home_cta_dl: "Unduh untuk Android",
    home_cta_pwa: "Buka Web PWA ↗",
    home_cta_docs: "Baca Panduan",
    home_platforms_label: "Tersedia di:",
    hero_try_pwa: "Coba Langsung di Browser ↗",
    hero_flagship_cap: "MSync Desktop & Web PWA — pustaka & progres bab sinkron 2 arah.",
    hero_flagship_dl: "Linux · macOS · Windows →",
    sim_btn_read: "Simulasikan Baca +1 Bab",
    sim_btn_reset: "Reset",
    sim_metric_payload: "Ukuran Delta",
    sim_metric_seq: "Sequence Op",
    sim_sakamoto_init: "Ch. 204 · Hal. 18/20",
    sim_kagura_meta: "Ch. 71 · Hal. 12/19",
    stor_kicker: "BRING YOUR OWN STORAGE",
    stor_h2: "Pakai storage milikmu sendiri. Nol server perantara.",
    stor_sub:
      "Setiap perangkat hanya menulis ke foldernya sendiri (devices/<id>/) sehingga bebas race condition, hemat kuota, dan data bacamu tidak pernah mampir ke server pihak ketiga.",
    stor_glc: "Login 1-klik lewat OIDC PKCE dengan pemilihan mailbox dan pencabutan token otomatis saat keluar.",
    stor_webdav: "Cocok dengan Nextcloud, Koofr, Synology NAS, atau server WebDAV pribadi dengan lazy MKCOL.",
    stor_s3: "Mendukung AWS SigV4 penuh untuk Cloudflare R2, MinIO, AWS S3, dan Backblaze B2.",
    stor_servers: "Klien Desktop & Web PWA langsung terhubung ke server bacaan self-hosted melalui bridge native tanpa CORS.",
    guar_1: "Tanpa telemetri & Crashlytics",
    guar_2: "Kredensial terenkripsi AndroidKeyStore AES-256-GCM",
    guar_3: "Outbox pruning otomatis & anti-zombie tombstone",
    vault_kicker: "MULTI-PROFILE ENCRYPTED VAULTS",
    vault_h2: "Profil tak terbatas. Vault rahasia terenkripsi penuh.",
    vault_lead:
      "Pisahkan pustaka utama dari koleksi pribadi dengan routing Stealth PIN. Profil privat dienkripsi ujung-ke-ujung dengan Argon2id + XChaCha20-Poly1305 sebelum menyentuh cloud.",
    vault_b1: "Isolasi fail-closed: kategori, riwayat, dan tracker vault tidak pernah bocor ke profil utama.",
    vault_b2: "Format terenkripsi .mse2 dapat dipasangkan lintas Android, Desktop, dan Web dengan Sync Namespace ID.",
    vault_b3: "NSFW policy ketat per profil: profil non-NSFW otomatis memblokir daftar & eksekusi sumber dewasa.",
    vault_panel_label: "Inspeksi Isolasi Profil",
    vault_tab_main: "Main Profile",
    vault_tab_priv: "Stealth Vault",
    cap_kicker: "BUILT BEYOND UPSTREAM MIHON",
    cap_h2: "Alat pustaka modern untuk koleksi ratusan hingga ribuan judul.",
    cap_sub: "Semua peningkatan fork hidup terisolasi di layer fitur tanpa mengubah :source-api maupun format backup .tachibk.",
    cap1_t: "Library Duplicate Detector",
    cap1_b: "Deteksi otomatis judul duplikat lintas bahasa dan source menggunakan tracker anchor & kemiripan judul, lengkap dengan Smart Merge.",
    cap2_t: "1-Tap Batch Source Migration",
    cap2_b: "Pindahkan banyak judul dari source yang bermasalah sekaligus tanpa kehilangan riwayat baca, progress halaman, maupun bookmark.",
    cap3_t: "Import & Bulk Auto-Track",
    cap3_b: "Impor pustaka dari AniList & MyAnimeList, cocokkan judul secara massal dengan preview kandidat, dan sinkronkan tracker 2 arah.",
    cap4_t: "3-Tab Browse & Source Groups",
    cap4_b: "Pencarian global multi-source lebih cepat dengan grup sumber khusus, filter tag lintas bahasa, dan saved searches.",
    cap5_t: "Portable & Aidoku WASM Plugins",
    cap5_b: "Selain 100% kompatibel ekstensi APK Mihon, mendukung plugin portabel Ed25519 dan Aidoku .aix ter-sandbox Rust wasmi.",
    cap6_t: "Stats Infographics & For You",
    cap6_b: "Ringkasan aktivitas 14 hari, streak baca, distribusi skor, serta rekomendasi judul on-device berbasis selera bacamu.",
    arch_kicker: "OPEN ARCHITECTURE · INSPECT & FORK IT",
    arch_h2: "Satu inti Rust. Terbuka untuk diaudit dan di-fork.",
    arch_lead:
      "Seluruh protokol sinkronisasi, kriptografi vault, normalisasi bab, dan sandbox plugin dikompilasi dari satu codebase Rust (msync-core) ke Android JNI (UniFFI) dan Browser/Desktop WebAssembly (3.9 MB).",
    cmp_kicker: "SIDE-BY-SIDE COMPARISON",
    cmp_h2: "Mihon Resmi vs Mihon Sync",
    cmp_sub: "Keduanya dapat dipasang berdampingan di HP yang sama dengan database terpisah, dan migrasi dari Mihon resmi hanya butuh satu file .tachibk.",
    cmp_col_feat: "Kemampuan",
    cmp_col_mihon: "Mihon Resmi",
    cmp_col_sync: "Mihon Sync",
    cmp_r1_k: "Package ID & Instalasi",
    cmp_r1_v: "(berdampingan, aman)",
    cmp_r2_k: "Ekstensi Mihon & Backup .tachibk",
    cmp_yes: "Didukung penuh",
    cmp_r2_v: "100% kompatibel + Portable/Aidoku WASM",
    cmp_r3_k: "Sinkronisasi Lintas Perangkat",
    cmp_r3_m: "Backup manual",
    cmp_r3_v: "Delta otomatis (GLC Drive, WebDAV, S3/R2)",
    cmp_r4_k: "Companion Desktop & iOS/Web",
    cmp_r4_m: "Android saja",
    cmp_r4_v: "Linux, macOS, Windows (Tauri) + Web PWA",
    cmp_r5_k: "Multi-Profile Encrypted Vaults",
    cmp_r5_v: "Profil tak terbatas + Stealth PIN (.mse2)",
    cmp_r6_k: "Varian Huawei / Tanpa GMS",
    cmp_r6_m: "FOSS build",
    cmp_r6_v: "Standard, No-GMS (HarmonyOS), & Clean (BYOR)",
    cmp_r7_k: "Batch Migration & Duplicate Detector",
    cmp_r7_m: "Migrasi per judul",
    cmp_r7_v: "Batch migrate, Smart Merge, Bulk Auto-Track",
    cta_h2: "Siap lanjut baca di perangkat mana pun?",
    cta_p: "Pasang Mihon Sync di Android, hubungkan storage pilihanmu, dan akses pustaka yang sama di Desktop atau Web PWA.",
    cta_dl: "Buka Pusat Unduhan",
    cta_mig: "Panduan Migrasi Mihon",
    footer_desc: "Fork open-source Mihon dengan sinkronisasi lintas perangkat tanpa server. Dikelola oleh GLC Works.",
    foot_product: "Produk",
    foot_docs: "Dokumentasi",
    foot_open: "Open Source",
    footer_disclaimer: "Aplikasi ini tidak menghosting konten komik apa pun.",
    dl_kicker: "MULTI-PLATFORM DOWNLOAD CENTER",
    dl_h1: "Unduh Mihon Sync & MSync",
    dl_lead:
      "Pilih build Android sesuai perangkatmu (Standard, Huawei No-GMS, atau Clean BYOR), atau pasang MSync Desktop untuk membaca & sinkronisasi di PC.",
    ch_stable: "Stable",
    ch_nightly: "Nightly",
    ch_stable_note: "Versi yang sudah diuji. Disarankan untuk dipakai sehari-hari.",
    ch_nightly_note: "Build harian terbaru untuk mencoba fitur baru. Terpasang terpisah (id.glcode.mihonsync.debug).",
    ch_none: "Belum ada rilis di channel ini.",
    dl_primary_title: "Standard APK (ARM64-v8a) · Direkomendasikan",
    dl_primary_sub: "Mayoritas HP & tablet Android modern (64-bit)",
    dl_nogms_title: "No-GMS APK (Huawei / HarmonyOS 2–4)",
    dl_nogms_sub: "Bebas Google Play Services & Firebase, tetap mendukung OIDC & upgrade in-place",
    dl_clean_title: "Clean APK (AppGallery / Non-APK BYOR)",
    dl_clean_sub: "Tanpa izin install APK eksternal; gunakan plugin portabel (.msync-src.json) & Aidoku .aix",
    dl_universal_title: "Universal APK (Semua CPU)",
    dl_universal_sub: "Kompatibel ARM64, ARMv7, dan x86_64 dalam satu berkas",
    btn_download: "Unduh",
    fact_package: "Package ID",
    fact_android: "Minimal Android",
    fact_engine: "Core Engine",
    obtainium_label: "Update otomatis via Obtainium:",
    copy_repo: "Salin URL Repo",
    copied: "Tersalin!",
    dl_github_title: "Halaman Rilis ↗",
    upgrade_title: "Catatan Upgrade dari v0.21.3-sync.1 atau sync.2",
    upgrade_note:
      "Copot dulu versi sync.1/sync.2 sebelum memasang rilis terbaru karena kunci tanda tangan berubah. Data yang sudah tersinkron akan kembali otomatis setelah login lagi.",
    qr_heading: "Scan QR dari HP",
    qr_sub: "Sedang buka halaman ini di laptop? Pilih varian lalu scan langsung dari kamera HP.",
    qr_enlarge: "Perbesar QR",
    qr_modal_title: "Scan untuk Unduh APK",
    qr_modal_sub: "Arahkan kamera HP Android / Huawei untuk langsung mengunduh berkas APK rilis terbaru.",
    qr_close: "Tutup",
    desk_h2: "Desktop & Web PWA",
    desk_sub:
      "Baca pustaka Mihon Sync yang sama di Linux, macOS, Windows, atau Safari iOS/iPadOS. Mendukung sync 2 arah, .mse2 vault, Suwayomi, Komga, dan plugin portabel tanpa CORS.",
    desk_pwa_sub: "Langsung jalan di Safari iOS, iPadOS, Chrome, atau Firefox tanpa instalasi.",
    dl_notes_h2: "Highlight Rilis Terbaru",
    dl_notes_all: "Lihat semua riwayat changelog →",
    loading_date: "Memuat rilis terbaru…",
    prerelease_tag: "Pre-release",
    release_tag: "Rilis stabil",
    doc_g_start: "Mulai",
    doc_g_adv: "Fitur Lanjutan",
    doc_g_help: "Bantuan",
    doc_s_start: "Mulai Cepat & Varian APK",
    doc_s_mig: "Migrasi dari Mihon (.tachibk)",
    doc_s_sync: "Setup Cloud Sync",
    doc_s_vault: "Multi-Profile & Stealth Vault",
    doc_s_desk: "Desktop & Web PWA",
    doc_s_ext: "Ekstensi & Portable Plugins",
    doc_s_track: "Tracker & Library Tools",
    doc_s_faq: "FAQ & Troubleshooting",
    doc_s_sec: "Privasi & Keamanan",
    doc_kicker: "DOCUMENTATION & GUIDES",
    doc_h1: "Panduan Mihon Sync",
    doc_lead:
      "Semua yang perlu kamu ketahui untuk memasang Mihon Sync, memindahkan pustaka Mihon lama, mengatur sinkronisasi lintas perangkat, dan memecahkan kendala umum.",
    cl_kicker: "RELEASE HISTORY",
    cl_h1: "Riwayat Changelog",
    cl_lead:
      "Catatan pembaruan multi-versi yang diambil otomatis dari GitHub Releases untuk Android Stable, Android Nightly, dan MSync Desktop.",
    cl_tab_stable: "Android Stable",
    cl_tab_nightly: "Android Nightly",
    cl_tab_desktop: "MSync Desktop",
    d1_h2: "1. Mulai Cepat & Memilih Varian APK",
    d1_p1: "Mihon Sync membutuhkan Android 8.0 (API 26) atau lebih baru dan terpasang sebagai aplikasi terpisah (id.glcode.mihonsync), sehingga tidak pernah menimpa instalasi Mihon resmi (app.mihon).",
    d1_l1: "Standard ARM64-v8a (Direkomendasikan): Untuk hampir semua HP & tablet Android modern. Ukuran lebih kecil dan optimal.",
    d1_l2: "No-GMS (Huawei / HarmonyOS 2–4): Dibangun tanpa Google Play Services & Firebase dengan package ID yang sama, menjaga callback OIDC GLC tetap lancar di perangkat Huawei.",
    d1_l3: "Clean (AppGallery / BYOR): Bebas izin installer APK eksternal; gunakan plugin portabel .msync-src.json dan paket Aidoku .aix.",
    d1_l4: "Universal: Mencakup semua arsitektur CPU (ARM64, ARMv7, x86_64) jika ragu dengan arsitektur perangkat.",
    d1_tip_t: "Tips Pembaruan Otomatis",
    d1_tip_b: "Mihon Sync sudah memiliki in-app updater (mendukung changelog kumulatif multi-versi via feed statis). Kamu juga bisa menambahkan https://github.com/glc-works/mihon-sync ke Obtainium.",
    d2_h2: "2. Migrasi dari Mihon Resmi (.tachibk)",
    d2_p1: "Karena Mihon Sync menjaga kompatibilitas 100% terhadap format backup .tachibk, seluruh pustaka, kategori, riwayat baca, progress halaman, tracker, dan daftar extension repo dapat dipindahkan dalam hitungan detik:",
    d2_s1: "Di Mihon resmi, buka More → Data and storage → Create backup (atau ambil berkas terbaru di folder autobackup).",
    d2_s2: "Buka Mihon Sync → saat onboarding atau lewat Settings → Cloud Sync, ketuk Migrasi dari Mihon (.tachibk) dan pilih file backup tadi.",
    d2_s3: "Setelah restore selesai, aktifkan Cloud Sync. Mihon Sync otomatis memadatkan dan mengunggah pustakamu ke storage cloud agar langsung muncul di tablet, HP kedua, atau Desktop.",
    d3_h2: "3. Setup Cloud Sync (Zero-Server)",
    d3_p1: "Setiap perangkat hanya menulis ke folder miliknya sendiri (devices/<device_id>/) dalam format Gzipped JSONL (< 2 KB per delta) dengan resolusi konflik deterministik Last-Write-Wins (LWW) dan anti-zombie tombstones.",
    d3_glc_h3: "Opsi A: 1-Klik Akun GLC → GLC Drive",
    d3_glc_p: "Buka Settings → Cloud Sync → Sign in with GLC Account. Login via OIDC PKCE (account.glcode.id), pilih mailbox/drive jika memiliki lebih dari satu, lalu tekan Sync. Saat disconnect, refresh token dicabut otomatis.",
    d3_dav_h3: "Opsi B: Custom WebDAV (Nextcloud, Koofr, Synology NAS)",
    d3_dav_p: "Masukkan URL folder dasar HTTPS (mis. https://cloud.example.com/remote.php/dav/files/user/msync/), username, dan App Password. Gunakan App Password khusus, bukan password akun utama.",
    d3_s3_h3: "Opsi C: Custom S3-Compatible (Cloudflare R2, MinIO, AWS S3, Backblaze B2)",
    d3_s3_p: "Isi Endpoint URL, Region (mis. auto untuk Cloudflare R2), Bucket, Access Key ID, dan Secret Access Key. Klien menggunakan penandatanganan AWS SigV4 langsung dari perangkat.",
    d4_h2: "4. Multi-Profile Vaults & Stealth PIN",
    d4_p1: "Kamu bisa membuat profil pustaka tak terbatas di More → Profiles—misalnya memisahkan komik harian dari koleksi pribadi atau NSFW.",
    d4_l1: "Stealth PIN Routing: Masukkan PIN profil tertentu di layar kunci untuk langsung masuk ke profil tersebut tanpa menampilkan daftar profil rahasia.",
    d4_l2: "Enkripsi End-to-End (.mse2): Data profil privat diturunkan kuncinya dengan Argon2id dan dienkripsi dengan XChaCha20-Poly1305 sebelum diunggah ke cloud.",
    d4_l3: "Pairing Lintas Perangkat: Gunakan Sync Namespace ID kustom yang sama pada perangkat Android, Desktop, dan Web PWA agar vault yang sama tersinkron secara aman.",
    d4_l4: "Isolasi Fail-Closed: Pustaka, riwayat, kategori, dan tracker outbox antar profil benar-benar terisolasi.",
    d5_h2: "5. MSync Desktop (Tauri v2) & Web PWA",
    d5_p1: "Companion lintas platform glc-works/msync menjalankan inti Rust msync-core v0.5.1 yang sama persis dalam bentuk WebAssembly (3.9 MB).",
    d5_l1: "Desktop (Linux, macOS, Windows): Memakai bridge HTTP native (msync_native_fetch) tanpa hambatan CORS dengan proteksi SSRF DNS pinning dan blokir downgrade HTTPS.",
    d5_l2: "Web PWA (iOS / iPadOS / Browser): Buka glc-works.github.io/msync lalu pilih Add to Home Screen.",
    d5_l3: "Suwayomi & Komga: Hubungkan server bacaan self-hosted dan tetap sinkronkan progres bacanya dengan Android Mihon Sync.",
    d6_h2: "6. Ekstensi Mihon & BYOR Portable Plugins",
    d6_p1: "Mihon Sync tidak memodifikasi :source-api, NetworkHelper, maupun ExtensionLoader, sehingga repositori ekstensi APK komunitas (seperti Keiyoushi) berjalan 100% normal di build Standard & No-GMS.",
    d6_p2: "Sebagai pelengkap lintas platform (dan untuk build Clean / Desktop / Web), Mihon Sync mendukung Portable Plugins (BYOR) bertanda tangan Ed25519 (.msync-src.json) dan paket Aidoku (.aix) di dalam sandbox Rust wasmi.",
    d7_h2: "7. Tracker & Alat Pustaka Lanjutan",
    d7_l1: "Import from Tracker: Impor seluruh daftar bacaan dari AniList atau MyAnimeList ke pustaka perangkat dengan pilihan source & kategori.",
    d7_l2: "Bulk Auto-Track: Pasangkan banyak judul sekaligus ke tracker dengan preview kandidat & switcher pencocokan manual.",
    d7_l3: "Library Duplicate Detector: Temukan judul duplikat lintas source/bahasa dan gabungkan dengan Smart Merge agar progress tertinggi tetap terjaga.",
    d7_l4: "Batch Source Migration: Pindahkan seluruh judul dari source yang down ke source alternatif sambil mempertahankan progress bab & halaman.",
    d8_h2: "8. FAQ & Troubleshooting",
    faq1_title: "Apakah aman dipasang berdampingan dengan Mihon resmi?",
    faq1_body: "Ya. Mihon Sync memakai package ID id.glcode.mihonsync dengan ikon & database terpisah, tidak akan menimpa data Mihon resmi (app.mihon). Build Nightly memakai id.glcode.mihonsync.debug.",
    faq2_title: "Halaman sumber terkena Cloudflare / gagal termuat?",
    faq2_body: "Buka halaman detail manga → ketuk ikon WebView (globe) di kanan atas untuk menyelesaikan verifikasi browser secara normal, lalu kembali dan muat ulang daftar bab. Mihon Sync tidak pernah melakukan bypass CAPTCHA otomatis.",
    faq3_title: "Kenapa muncul peringatan saat bulk library update?",
    faq3_body: "Batasi kategori yang diperbarui otomatis di Settings → Library agar ekstensi sumber tidak terkena rate limit (HTTP 429) atau blokir IP sementara. Circuit breaker bawaan juga melindungi sumber yang sedang down.",
    faq4_title: "Bagaimana jika gagal install update dari v0.21.3-sync.1 / sync.2?",
    faq4_body: "Kunci tanda tangan rilis resmi berubah setelah sync.2 sehingga Android menolak update langsung. Pastikan data sudah tersinkron ke cloud (atau buat backup .tachibk), copot aplikasi lama, lalu pasang APK terbaru.",
    faq5_title: "Apakah gambar unduhan muncul di Galeri foto HP?",
    faq5_body: "Tidak, selama berkas .nomedia ada di folder unduhan Mihon Sync. Jika galeri sempat memindai folder lama, pastikan file kosong bernama .nomedia berada di root folder downloads.",
    d9_h2: "9. Privasi & Keamanan",
    d9_box_t: "Prinsip Data Mihon Sync",
    d9_box_b: "Zero server sync perantara, zero pelacakan bacaan, dan kode 100% open-source di bawah lisensi Apache-2.0.",
    priv_1: "Tanpa telemetri & pelacak: Build No-GMS & Clean menghilangkan GMS/Firebase sepenuhnya, dan aplikasi tidak pernah mengumpulkan riwayat bacaanmu.",
    priv_2: "Kredensial terenkripsi di perangkat: Token OIDC, password WebDAV, dan secret key S3 disimpan menggunakan AndroidKeyStore AES-256-GCM.",
    priv_3: "Pencabutan token & kontrol penuh: Putuskan koneksi sync kapan saja untuk mencabut refresh token dan menghapus data remote langsung dari storage milikmu sendiri.",
  },
  en: {
    nav_home: "Home",
    nav_download: "Download",
    nav_docs: "Docs",
    nav_changelogs: "Changelogs",
    home_kicker: "OPEN-SOURCE MIHON FORK + RUST MSYNC-CORE",
    home_h1: "One library. Every screen. Zero sync server.",
    home_lead:
      "Sync reading history, page position, categories, trackers, and multi-profile encrypted vaults directly to your own GLC Drive, WebDAV, or S3—keeping 100% Mihon extension & backup compatibility.",
    st_zero: "ZERO SERVER!",
    st_delta: "DELTA < 2 KB",
    st_ext: "100% MIHON EXTENSIONS",
    hero_bubble: "Read on the train on Android, pick up on your laptop at the exact page!",
    showcase_title: "LIVE PREVIEW · DESKTOP + ANDROID",
    showcase_badge: "IN SYNC ACROSS EVERY SCREEN",
    comic_kicker: "HOW IT WORKS · 3 PANELS",
    comic_h2: "From the morning train to late-night desk reading, your story never breaks.",
    comic_sub:
      "No mysterious third-party server—just tiny delta packets gliding straight through your own cloud storage.",
    c1_t: "On the Go · Android (Mihon Sync)",
    c1_b: "Read with your favorite Mihon extensions. The moment you turn a page, progress is queued locally.",
    c2_t: "Glides < 2 KB · Your Own Cloud",
    c2_b: "A tiny Gzipped JSONL delta (or E2E-encrypted .mse2 vault) lands straight in your GLC Drive, WebDAV, or S3/R2.",
    c3_t: "Back Home · Desktop & Web PWA",
    c3_b: "Open your laptop or iPad—your library, covers, categories, and exact last page are already waiting.",
    home_cta_dl: "Download for Android",
    home_cta_pwa: "Open Web PWA ↗",
    home_cta_docs: "Read the Docs",
    home_platforms_label: "Available on:",
    hero_try_pwa: "Try Live in Browser ↗",
    hero_flagship_cap: "MSync Desktop & Web PWA — library & chapter progress synced 2-way.",
    hero_flagship_dl: "Linux · macOS · Windows →",
    sim_btn_read: "Simulate Read +1 Ch",
    sim_btn_reset: "Reset",
    sim_metric_payload: "Delta Payload",
    sim_metric_seq: "Op Sequence",
    sim_sakamoto_init: "Ch. 204 · Page 18/20",
    sim_kagura_meta: "Ch. 71 · Page 12/19",
    stor_kicker: "BRING YOUR OWN STORAGE",
    stor_h2: "Bring your own storage. Zero intermediary server.",
    stor_sub:
      "Each device only writes to its own remote folder (devices/<id>/), eliminating write races, keeping bandwidth tiny, and ensuring your reading data never sits on a third-party sync server.",
    stor_glc: "1-click OIDC PKCE sign-in with mailbox selection and automatic refresh-token revocation on disconnect.",
    stor_webdav: "Works with Nextcloud, Koofr, Synology NAS, or any personal WebDAV server with lazy MKCOL.",
    stor_s3: "Full AWS SigV4 support for Cloudflare R2, MinIO, AWS S3, and Backblaze B2.",
    stor_servers: "Desktop & Web PWA clients connect directly to self-hosted manga servers via a CORS-free native bridge.",
    guar_1: "Zero telemetry & Crashlytics",
    guar_2: "Credentials encrypted in AndroidKeyStore AES-256-GCM",
    guar_3: "Automatic outbox pruning & anti-zombie tombstones",
    vault_kicker: "MULTI-PROFILE ENCRYPTED VAULTS",
    vault_h2: "Unlimited profiles. Full E2E-encrypted stealth vaults.",
    vault_lead:
      "Separate your main library from private collections using Stealth PIN routing. Private vaults are end-to-end encrypted with Argon2id + XChaCha20-Poly1305 before leaving your device.",
    vault_b1: "Fail-closed isolation: vault categories, reading history, and trackers never leak into your main profile.",
    vault_b2: "Encrypted .mse2 bundles pair seamlessly across Android, Desktop, and Web via Sync Namespace ID.",
    vault_b3: "Strict per-profile NSFW policy: safe profiles block listing and execution of adult sources.",
    vault_panel_label: "Profile Isolation Inspector",
    vault_tab_main: "Main Profile",
    vault_tab_priv: "Stealth Vault",
    cap_kicker: "BUILT BEYOND UPSTREAM MIHON",
    cap_h2: "Modern library power tools built for hundreds to thousands of series.",
    cap_sub: "All fork features live cleanly in isolated feature layers without altering :source-api or .tachibk backup compatibility.",
    cap1_t: "Library Duplicate Detector",
    cap1_b: "Automatically find cross-language and cross-source duplicates using tracker anchors & title matching, with 1-tap Smart Merge.",
    cap2_t: "1-Tap Batch Source Migration",
    cap2_b: "Move multiple series off broken sources at once while keeping reading history, page progress, and bookmarks intact.",
    cap3_t: "Import & Bulk Auto-Track",
    cap3_b: "Import libraries from AniList & MyAnimeList, match titles in bulk with candidate previews, and sync trackers 2-way.",
    cap4_t: "3-Tab Browse & Source Groups",
    cap4_b: "Faster multi-source global search with custom source groups, cross-language tag filtering, and saved searches.",
    cap5_t: "Portable & Aidoku WASM Plugins",
    cap5_b: "Alongside 100% Mihon APK extensions, run Ed25519-signed portable plugins and Aidoku .aix packages inside a Rust wasmi sandbox.",
    cap6_t: "Stats Infographics & For You",
    cap6_b: "14-day activity breakdowns, reading streaks, score distributions, and on-device discovery tailored to your taste.",
    arch_kicker: "OPEN ARCHITECTURE · INSPECT & FORK IT",
    arch_h2: "One Rust core. Open to audit, self-host, or fork.",
    arch_lead:
      "Sync protocol v1, vault cryptography, chapter normalization, and the plugin sandbox compile from a single Rust workspace (msync-core) to Android JNI (UniFFI) and Browser/Desktop WebAssembly (3.9 MB).",
    cmp_kicker: "SIDE-BY-SIDE COMPARISON",
    cmp_h2: "Official Mihon vs Mihon Sync",
    cmp_sub: "Both install cleanly side-by-side on the same phone with isolated databases, and migrating from official Mihon takes a single .tachibk file.",
    cmp_col_feat: "Capability",
    cmp_col_mihon: "Official Mihon",
    cmp_col_sync: "Mihon Sync",
    cmp_r1_k: "Package ID & Install",
    cmp_r1_v: "(side-by-side, safe)",
    cmp_r2_k: "Mihon Extensions & .tachibk Backups",
    cmp_yes: "Fully supported",
    cmp_r2_v: "100% compatible + Portable/Aidoku WASM",
    cmp_r3_k: "Cross-Device Sync",
    cmp_r3_m: "Manual backups",
    cmp_r3_v: "Automatic delta sync (GLC Drive, WebDAV, S3/R2)",
    cmp_r4_k: "Desktop & iOS/Web Companion",
    cmp_r4_m: "Android only",
    cmp_r4_v: "Linux, macOS, Windows (Tauri) + Web PWA",
    cmp_r5_k: "Multi-Profile Encrypted Vaults",
    cmp_r5_v: "Unlimited profiles + Stealth PIN (.mse2)",
    cmp_r6_k: "Huawei / No-GMS Variants",
    cmp_r6_m: "FOSS build",
    cmp_r6_v: "Standard, No-GMS (HarmonyOS), & Clean (BYOR)",
    cmp_r7_k: "Batch Migration & Duplicate Detector",
    cmp_r7_m: "Single-title migrate",
    cmp_r7_v: "Batch migrate, Smart Merge, Bulk Auto-Track",
    cta_h2: "Ready to pick up right where you left off?",
    cta_p: "Install Mihon Sync on Android, connect your storage backend, and keep reading on Desktop or Web PWA.",
    cta_dl: "Open Download Center",
    cta_mig: "Mihon Migration Guide",
    footer_desc: "Open-source Mihon fork with zero-server multi-device sync. Maintained by GLC Works.",
    foot_product: "Product",
    foot_docs: "Documentation",
    foot_open: "Open Source",
    footer_disclaimer: "This application hosts zero manga content.",
    dl_kicker: "MULTI-PLATFORM DOWNLOAD CENTER",
    dl_h1: "Download Mihon Sync & MSync",
    dl_lead:
      "Pick the Android build for your device (Standard, Huawei No-GMS, or Clean BYOR), or grab MSync Desktop to read & sync on Linux, macOS, and Windows.",
    ch_stable: "Stable",
    ch_nightly: "Nightly",
    ch_stable_note: "Tested release. Recommended for everyday use.",
    ch_nightly_note: "Latest daily build for trying new features. Installs separately (id.glcode.mihonsync.debug).",
    ch_none: "No release published in this channel yet.",
    dl_primary_title: "Standard APK (ARM64-v8a) · Recommended",
    dl_primary_sub: "Most modern 64-bit Android phones & tablets",
    dl_nogms_title: "No-GMS APK (Huawei / HarmonyOS 2–4)",
    dl_nogms_sub: "Zero Google Play Services & Firebase; keeps OIDC & in-place upgrades working",
    dl_clean_title: "Clean APK (AppGallery / Non-APK BYOR)",
    dl_clean_sub: "Zero APK-installer permissions; runs portable .msync-src.json & Aidoku .aix plugins",
    dl_universal_title: "Universal APK (All CPUs)",
    dl_universal_sub: "Covers ARM64, ARMv7, and x86_64 in one package",
    btn_download: "Download",
    fact_package: "Package ID",
    fact_android: "Minimum Android",
    fact_engine: "Core Engine",
    obtainium_label: "Auto-update via Obtainium:",
    copy_repo: "Copy Repo URL",
    copied: "Copied!",
    dl_github_title: "GitHub Releases ↗",
    upgrade_title: "Upgrading from v0.21.3-sync.1 or sync.2",
    upgrade_note:
      "Uninstall sync.1/sync.2 first because the signing key changed after sync.2. Your cloud-synced library restores automatically after signing in again.",
    qr_heading: "Scan QR from Phone",
    qr_sub: "Reading this on a computer? Pick a variant and scan straight from your phone camera.",
    qr_enlarge: "Enlarge QR",
    qr_modal_title: "Scan to Download APK",
    qr_modal_sub: "Point your Android / Huawei phone camera to download the latest APK directly.",
    qr_close: "Close",
    desk_h2: "Desktop & Web PWA",
    desk_sub:
      "Access the same Mihon Sync library on Linux, macOS, Windows, or iOS/iPadOS Safari. Supports 2-way sync, .mse2 vaults, Suwayomi, Komga, and CORS-free portable plugins.",
    desk_pwa_sub: "Runs directly in iOS Safari, iPadOS, Chrome, or Firefox with zero install.",
    dl_notes_h2: "Latest Release Highlights",
    dl_notes_all: "View full changelog history →",
    loading_date: "Loading latest release…",
    prerelease_tag: "Pre-release",
    release_tag: "Stable release",
    doc_g_start: "Getting Started",
    doc_g_adv: "Advanced",
    doc_g_help: "Help",
    doc_s_start: "Quick Start & APK Variants",
    doc_s_mig: "Migrating from Mihon (.tachibk)",
    doc_s_sync: "Cloud Sync Setup",
    doc_s_vault: "Multi-Profile & Stealth Vaults",
    doc_s_desk: "Desktop & Web PWA",
    doc_s_ext: "Extensions & Portable Plugins",
    doc_s_track: "Trackers & Library Tools",
    doc_s_faq: "FAQ & Troubleshooting",
    doc_s_sec: "Privacy & Security",
    doc_kicker: "DOCUMENTATION & GUIDES",
    doc_h1: "Mihon Sync Guides",
    doc_lead:
      "Everything you need to install Mihon Sync, migrate your existing Mihon library, set up cross-device sync, and troubleshoot common issues.",
    cl_kicker: "RELEASE HISTORY",
    cl_h1: "Changelogs",
    cl_lead:
      "Multi-version release notes fetched live from GitHub Releases for Android Stable, Android Nightly, and MSync Desktop.",
    cl_tab_stable: "Android Stable",
    cl_tab_nightly: "Android Nightly",
    cl_tab_desktop: "MSync Desktop",
    d1_h2: "1. Quick Start & Choosing an APK Variant",
    d1_p1: "Mihon Sync requires Android 8.0 (API 26) or higher and installs as a separate app (id.glcode.mihonsync), so it never overwrites official Mihon (app.mihon).",
    d1_l1: "Standard ARM64-v8a (Recommended): Best fit for almost all modern 64-bit Android phones & tablets. Smaller download and faster install.",
    d1_l2: "No-GMS (Huawei / HarmonyOS 2–4): Built without Google Play Services or Firebase using the same package ID so GLC OIDC callbacks and in-place upgrades keep working.",
    d1_l3: "Clean (AppGallery / BYOR): Zero external APK-installer permissions; uses portable .msync-src.json and Aidoku .aix sandboxed plugins.",
    d1_l4: "Universal: Bundles all CPU ABIs (ARM64, ARMv7, x86_64) if you are unsure about your device architecture.",
    d1_tip_t: "Automatic Updates",
    d1_tip_b: "Mihon Sync includes an in-app updater (supporting multi-version cumulative changelogs via static feeds). You can also track https://github.com/glc-works/mihon-sync in Obtainium.",
    d2_h2: "2. Migrating from Official Mihon (.tachibk)",
    d2_p1: "Because Mihon Sync preserves 100% compatibility with the .tachibk backup format, your entire library, categories, reading history, page progress, trackers, and extension repos move over in seconds:",
    d2_s1: "In official Mihon, open More → Data and storage → Create backup (or use the latest file in your autobackup folder).",
    d2_s2: "Open Mihon Sync → during onboarding or under Settings → Cloud Sync, tap Migrate from Mihon (.tachibk) and pick that backup file.",
    d2_s3: "Once restored, enable Cloud Sync. Mihon Sync compacts and uploads your library to your cloud storage so tablets, second phones, and Desktop catch up automatically.",
    d3_h2: "3. Cloud Sync Setup (Zero-Server)",
    d3_p1: "Each device writes only to its own folder (devices/<device_id>/) in Gzipped JSONL (< 2 KB per delta) with deterministic Last-Write-Wins (LWW) merging and anti-zombie tombstones.",
    d3_glc_h3: "Option A: 1-Click GLC Account → GLC Drive",
    d3_glc_p: "Open Settings → Cloud Sync → Sign in with GLC Account. Authenticate via OIDC PKCE (account.glcode.id), pick your mailbox/drive if you have multiple, and tap Sync. Disconnecting revokes the refresh token automatically.",
    d3_dav_h3: "Option B: Custom WebDAV (Nextcloud, Koofr, Synology NAS)",
    d3_dav_p: "Enter your HTTPS base folder URL (e.g. https://cloud.example.com/remote.php/dav/files/user/msync/), username, and dedicated App Password instead of your main account password.",
    d3_s3_h3: "Option C: Custom S3-Compatible (Cloudflare R2, MinIO, AWS S3, Backblaze B2)",
    d3_s3_p: "Fill in Endpoint URL, Region (e.g. auto for Cloudflare R2), Bucket, Access Key ID, and Secret Access Key. Requests are signed directly on-device with AWS SigV4.",
    d4_h2: "4. Multi-Profile Vaults & Stealth PIN",
    d4_p1: "Create unlimited library profiles under More → Profiles to separate everyday reading from private or NSFW collections.",
    d4_l1: "Stealth PIN Routing: Enter a private profile's PIN on the lock screen to jump straight into it without ever exposing hidden profile names.",
    d4_l2: "End-to-End Encryption (.mse2): Private profile keys are derived with Argon2id and encrypted with XChaCha20-Poly1305 before uploading to cloud storage.",
    d4_l3: "Cross-Device Pairing: Assign the same custom Sync Namespace ID on Android, Desktop, and Web PWA to keep the same vault synced safely.",
    d4_l4: "Fail-Closed Isolation: Library entries, history, categories, and tracker outboxes never bleed across profiles.",
    d5_h2: "5. MSync Desktop (Tauri v2) & Web PWA",
    d5_p1: "The cross-platform companion glc-works/msync runs the exact same Rust msync-core v0.5.1 engine compiled to WebAssembly (3.9 MB).",
    d5_l1: "Desktop (Linux, macOS, Windows): Uses a CORS-free native HTTP bridge (msync_native_fetch) hardened with SSRF DNS pinning and HTTPS downgrade blocking.",
    d5_l2: "Web PWA (iOS / iPadOS / Browser): Open glc-works.github.io/msync and choose Add to Home Screen.",
    d5_l3: "Suwayomi & Komga: Connect self-hosted manga servers while keeping reading progress synced with Android Mihon Sync.",
    d6_h2: "6. Mihon Extensions & BYOR Portable Plugins",
    d6_p1: "Mihon Sync never alters :source-api, NetworkHelper, or ExtensionLoader, so community APK extension repos (such as Keiyoushi) work 100% natively on Standard & No-GMS builds.",
    d6_p2: "For cross-platform parity (and Clean / Desktop / Web builds), Mihon Sync also runs Ed25519-signed Portable Plugins (.msync-src.json) and Aidoku (.aix) packages inside a Rust wasmi sandbox.",
    d7_h2: "7. Trackers & Smart Library Tools",
    d7_l1: "Import from Tracker: Pull your AniList or MyAnimeList manga list into your device library with source & category pickers.",
    d7_l2: "Bulk Auto-Track: Match multiple series at once with candidate previews and manual override switching.",
    d7_l3: "Library Duplicate Detector: Detect cross-source and cross-language duplicates and merge them with Smart Merge while keeping highest progress.",
    d7_l4: "Batch Source Migration: Migrate multiple series off broken sources at once without losing chapters read or page bookmarks.",
    d8_h2: "8. FAQ & Troubleshooting",
    faq1_title: "Is it safe to install alongside official Mihon?",
    faq1_body: "Yes. Mihon Sync uses package ID id.glcode.mihonsync with its own icon and database, so it never overwrites official Mihon (app.mihon). Nightly uses id.glcode.mihonsync.debug.",
    faq2_title: "Source pages stuck on Cloudflare or failing to load?",
    faq2_body: "Open the manga details screen → tap the WebView (globe) icon in the top-right to complete the normal browser check, then return and refresh chapters. Mihon Sync never attempts automated CAPTCHA bypasses.",
    faq3_title: "Why does bulk library update show a warning?",
    faq3_body: "Limit auto-updated categories under Settings → Library to avoid hitting source rate limits (HTTP 429) or temporary IP blocks. The built-in circuit breaker also isolates failing sources.",
    faq4_title: "Update fails when upgrading from v0.21.3-sync.1 or sync.2?",
    faq4_body: "The official release signing key changed after sync.2 so Android rejects in-place upgrades. Make sure your data is synced to cloud (or create a .tachibk backup), uninstall the old build, and install the latest APK.",
    faq5_title: "Will downloaded chapters appear in my phone's Photo Gallery?",
    faq5_body: "No, as long as a .nomedia file exists in your Mihon Sync downloads folder. If the gallery scanned an older folder, ensure an empty .nomedia file sits at the root of your downloads directory.",
    d9_h2: "9. Privacy & Security",
    d9_box_t: "Mihon Sync Data Principles",
    d9_box_b: "Zero intermediary sync servers, zero reading telemetry, and 100% open-source Apache-2.0 code.",
    priv_1: "Zero telemetry & trackers: No-GMS & Clean builds omit GMS/Firebase completely, and the app never collects your reading history.",
    priv_2: "On-device credential encryption: OIDC tokens, WebDAV passwords, and S3 secret keys are protected with AndroidKeyStore AES-256-GCM.",
    priv_3: "Token revocation & full ownership: Disconnect sync anytime to revoke refresh tokens and delete remote files directly from your own storage.",
  },
};

const FALLBACK_NOTES = {
  stable: `## What's Changed
* Upgrade Rust \`msync-core\` to \`v0.5.1\` (UniFFI bindings, \`RustCoreBridge.coreInfo()\`, Aidoku hardening & WASM module caching) (#70)
* Prune superseded pushed sync outbox rows to keep the local sync queue lean (#68)
* Add legacy JSON-array fallback compatibility in \`DeltaCodec\` alongside canonical Sync v1 Gzipped JSONL (#68, #70)
* Harden OIDC refresh-token revocation, structured \`RustCoreBridge\` error codes, \`MsyncCloudClient\` DI & URL encoding (#68)`,
  desktop: `## MSync Desktop v0.1.0 (Tauri v2)
* First official cross-platform desktop release for Linux (x86_64), macOS (arm64), and Windows (x86_64)
* Bundled Rust \`msync-core v0.5.1\` WASM engine (3.9 MB) inside self-contained Tauri v2 frontend
* Hardened CORS-free \`msync_native_fetch\` with redirect SSRF blocking, HTTPS downgrade prevention, and DNS IP pinning
* Full Sync v1 compatibility with Mihon Sync \`v0.21.3-sync.42\``,
};

let currentLang = localStorage.getItem("mihon_sync_lang") || (navigator.language?.startsWith("id") ? "id" : "en");
let currentChannel = "stable";
let currentChangelogStream = "stable";
let currentQrTarget = "arm64";
let androidReleases = [];
let desktopReleases = [];
let currentQrUrls = {
  arm64: FALLBACK_ARM64_URL,
  nogms: FALLBACK_NOGMS_ARM64_URL,
  clean: FALLBACK_CLEAN_ARM64_URL,
  universal: FALLBACK_UNIVERSAL_URL,
};

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes <= 0) return "";
  const mb = bytes / (1024 * 1024);
  if (mb >= 1) return `${mb.toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function formatDate(iso, lang) {
  if (!iso) return "";
  try {
    return new Intl.DateTimeFormat(lang === "id" ? "id-ID" : "en-US", {
      year: "numeric",
      month: "short",
      day: "numeric",
    }).format(new Date(iso));
  } catch {
    return iso.slice(0, 10);
  }
}

function applyCopy(lang) {
  const dict = COPY[lang] || COPY.id;
  document.documentElement.lang = lang;
  document.querySelectorAll("[data-i18n]").forEach((el) => {
    const key = el.getAttribute("data-i18n");
    if (key && dict[key]) el.textContent = dict[key];
  });
  const langBtn = document.getElementById("lang-toggle");
  if (langBtn) langBtn.textContent = lang === "id" ? "EN" : "ID";

  const searchInput = document.getElementById("docs-search");
  if (searchInput) {
    searchInput.placeholder = lang === "id" ? "Cari panduan / FAQ… (/)" : "Filter guides / FAQ… (/)";
  }

  renderAndroidDownload(pickAndroidRelease(currentChannel));
  renderDesktopDownload(pickDesktopRelease());
  renderChangelogs(currentChangelogStream);
}

/** Safe Markdown subset renderer using DOM nodes (no untrusted innerHTML). */
function renderInlineMarkdown(container, text) {
  const tokenRe = /(\*\*[^*]+\*\*|`[^`]+`|https?:\/\/[^\s)]+|#\d+)/g;
  let last = 0;
  let match;
  while ((match = tokenRe.exec(text)) !== null) {
    if (match.index > last) {
      container.appendChild(document.createTextNode(text.slice(last, match.index)));
    }
    const tok = match[0];
    if (tok.startsWith("**") && tok.endsWith("**")) {
      const strong = document.createElement("strong");
      strong.textContent = tok.slice(2, -2);
      container.appendChild(strong);
    } else if (tok.startsWith("`") && tok.endsWith("`")) {
      const code = document.createElement("code");
      code.className = "inline-code";
      code.textContent = tok.slice(1, -1);
      container.appendChild(code);
    } else if (/^https?:\/\//.test(tok)) {
      const a = document.createElement("a");
      a.href = tok;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = tok.replace(/^https?:\/\/github\.com\//, "");
      container.appendChild(a);
    } else if (/^#\d+$/.test(tok)) {
      const a = document.createElement("a");
      a.href = `https://github.com/${REPO}/pull/${tok.slice(1)}`;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = tok;
      container.appendChild(a);
    }
    last = match.index + tok.length;
  }
  if (last < text.length) {
    container.appendChild(document.createTextNode(text.slice(last)));
  }
}

function renderMarkdownSafe(targetEl, mdText) {
  if (!targetEl) return;
  targetEl.textContent = "";
  const lines = String(mdText || "").split(/\r?\n/);
  let currentList = null;

  const flushList = () => {
    if (currentList) {
      targetEl.appendChild(currentList);
      currentList = null;
    }
  };

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) {
      flushList();
      continue;
    }
    if (line.startsWith("### ")) {
      flushList();
      const h4 = document.createElement("h4");
      renderInlineMarkdown(h4, line.slice(4));
      targetEl.appendChild(h4);
    } else if (line.startsWith("## ")) {
      flushList();
      const h3 = document.createElement("h3");
      renderInlineMarkdown(h3, line.slice(3));
      targetEl.appendChild(h3);
    } else if (/^[-*]\s+/.test(line)) {
      if (!currentList) currentList = document.createElement("ul");
      const li = document.createElement("li");
      renderInlineMarkdown(li, line.replace(/^[-*]\s+/, ""));
      currentList.appendChild(li);
    } else {
      flushList();
      const p = document.createElement("p");
      renderInlineMarkdown(p, line);
      targetEl.appendChild(p);
    }
  }
  flushList();
}

function renderQr() {
  const url = currentQrUrls[currentQrTarget] || currentQrUrls.arm64;
  document.querySelectorAll(".qr-tab").forEach((btn) => {
    btn.setAttribute("aria-pressed", String(btn.dataset.qr === currentQrTarget));
  });
  const fileName = url.split("/").pop() || url;
  const captionEl = document.getElementById("qr-caption");
  const modalFileEl = document.getElementById("qr-modal-file");
  if (captionEl) captionEl.textContent = fileName;
  if (modalFileEl) modalFileEl.textContent = fileName;

  if (window.MihonQR && typeof window.MihonQR.toSvg === "function") {
    try {
      const svg = window.MihonQR.toSvg(url, 2);
      const previewEl = document.getElementById("qr-preview");
      const modalSvgEl = document.getElementById("qr-modal-svg");
      if (previewEl) previewEl.innerHTML = svg;
      if (modalSvgEl) modalSvgEl.innerHTML = svg;
    } catch {
      // Ignore QR encoding failures cleanly.
    }
  }
}

function pickAndroidRelease(channel) {
  const { tag } = CHANNELS[channel];
  return (
    androidReleases
      .filter((r) => !r.draft && tag.test(r.tag_name) && (channel === "nightly" || !r.prerelease))
      .sort((a, b) => new Date(b.published_at) - new Date(a.published_at))[0] || null
  );
}

function pickDesktopRelease() {
  return (
    desktopReleases
      .filter((r) => !r.draft && /^desktop-v/.test(r.tag_name))
      .sort((a, b) => new Date(b.published_at) - new Date(a.published_at))[0] || null
  );
}

function updateLiveVersionChips(tag) {
  if (!tag) return;
  document.querySelectorAll("[data-live-version]").forEach((el) => {
    el.textContent = tag;
  });
}

function renderAndroidDownload(release) {
  const dict = COPY[currentLang] || COPY.id;
  const stable = currentChannel === "stable";
  const tag = release?.tag_name || (stable ? FALLBACK_TAG : "");
  const assets = Array.isArray(release?.assets) ? release.assets : [];

  if (stable && tag) updateLiveVersionChips(tag);

  const arm64 = assets.find((a) => /-arm64-v8a\.apk$/i.test(a.name) && !/(nogms|clean)/i.test(a.name));
  const universal = assets.find((a) => /-universal\.apk$/i.test(a.name) && !/(nogms|clean)/i.test(a.name));
  const nogmsArm64 =
    assets.find((a) => /nogms_arm64-v8a\.apk$/i.test(a.name)) ||
    assets.find((a) => /nogms_universal\.apk$/i.test(a.name));
  const cleanArm64 =
    assets.find((a) => /clean_arm64-v8a\.apk$/i.test(a.name)) ||
    assets.find((a) => /clean_universal\.apk$/i.test(a.name));
  const primaryAsset = arm64 || universal || assets.find((a) => /\.apk$/i.test(a.name));

  const versionEl = document.getElementById("release-version");
  const dateEl = document.getElementById("release-date");
  const pkgEl = document.getElementById("package-id");
  const noteEl = document.getElementById("channel-note");
  const upgradeEl = document.getElementById("upgrade-note");

  if (pkgEl) pkgEl.textContent = CHANNELS[currentChannel].pkg;
  if (noteEl) noteEl.textContent = stable ? dict.ch_stable_note : dict.ch_nightly_note;
  if (upgradeEl) upgradeEl.hidden = !stable;

  document.querySelectorAll(".channel-btn").forEach((btn) => {
    btn.setAttribute("aria-pressed", String(btn.dataset.channel === currentChannel));
  });

  if (versionEl) {
    const kind = stable ? dict.release_tag : dict.prerelease_tag;
    versionEl.textContent = tag ? `${tag} · ${kind}` : dict.ch_none;
    versionEl.className = `badge-tag ${stable ? "" : "warn"}`.trim();
  }
  if (dateEl) {
    dateEl.textContent = release?.published_at ? formatDate(release.published_at, currentLang) : "";
  }

  const primaryUrl = primaryAsset?.browser_download_url || (stable ? FALLBACK_ARM64_URL : RELEASES_URL);
  const nogmsUrl = nogmsArm64?.browser_download_url || FALLBACK_NOGMS_ARM64_URL;
  const cleanUrl = cleanArm64?.browser_download_url || FALLBACK_CLEAN_ARM64_URL;
  const universalUrl = universal?.browser_download_url || (stable ? FALLBACK_UNIVERSAL_URL : RELEASES_URL);

  const setBtn = (id, url, subId, baseText, asset) => {
    const btn = document.getElementById(id);
    if (btn) btn.href = url;
    const sub = document.getElementById(subId);
    if (sub) {
      sub.textContent = asset?.size ? `${baseText} · ${formatBytes(asset.size)}` : baseText;
    }
  };

  setBtn("btn-download-primary", primaryUrl, "btn-download-primary-sub", dict.dl_primary_sub, primaryAsset);
  setBtn("btn-download-nogms", nogmsUrl, "btn-download-nogms-sub", dict.dl_nogms_sub, nogmsArm64);
  setBtn("btn-download-clean", cleanUrl, "btn-download-clean-sub", dict.dl_clean_sub, cleanArm64);
  setBtn("btn-download-universal", universalUrl, "btn-download-universal-sub", dict.dl_universal_sub, universal);

  const rowNogms = document.getElementById("row-nogms");
  const rowClean = document.getElementById("row-clean");
  if (rowNogms) rowNogms.hidden = !stable;
  if (rowClean) rowClean.hidden = !stable;

  const githubBtn = document.getElementById("btn-release-github");
  if (githubBtn) githubBtn.href = release?.html_url || RELEASES_URL;

  currentQrUrls = {
    arm64: primaryUrl,
    nogms: nogmsUrl,
    clean: cleanUrl,
    universal: universalUrl,
  };
  renderQr();

  const assetsContainer = document.getElementById("all-assets");
  if (assetsContainer) {
    assetsContainer.textContent = "";
    assets
      .filter((a) => /\.apk$/i.test(a.name))
      .forEach((asset) => {
        const link = document.createElement("a");
        link.className = "asset-chip";
        link.href = asset.browser_download_url;
        link.appendChild(document.createTextNode(`${asset.name} `));
        const sm = document.createElement("small");
        sm.textContent = formatBytes(asset.size);
        link.appendChild(sm);
        assetsContainer.appendChild(link);
      });
  }

  const clTitle = document.getElementById("dl-cl-title");
  const clDate = document.getElementById("dl-cl-date");
  const clBody = document.getElementById("dl-cl-body");
  if (clTitle && clBody) {
    clTitle.textContent = release?.name || `Mihon Sync ${tag || FALLBACK_TAG}`;
    if (clDate) clDate.textContent = release?.published_at ? formatDate(release.published_at, currentLang) : "";
    renderMarkdownSafe(clBody, release?.body || FALLBACK_NOTES.stable);
  }
}

function renderDesktopDownload(release) {
  const tag = release?.tag_name || DESKTOP_FALLBACK_TAG;
  const assets = Array.isArray(release?.assets) ? release.assets : [];

  const verEl = document.getElementById("desktop-version");
  const dateEl = document.getElementById("desktop-date");
  const shaEl = document.getElementById("desktop-sha256");

  if (verEl) verEl.textContent = tag;
  if (dateEl && release?.published_at) dateEl.textContent = formatDate(release.published_at, currentLang);

  const linux = assets.find((a) => /linux-x86_64\.tar\.gz$/i.test(a.name));
  const macos = assets.find((a) => /macos-arm64\.tar\.gz$/i.test(a.name));
  const win = assets.find((a) => /windows-x86_64\.zip$/i.test(a.name));
  const sha = assets.find((a) => /^SHA256SUMS\.txt$/i.test(a.name));

  if (shaEl && sha) shaEl.href = sha.browser_download_url;

  const updateDesk = (btnId, subId, asset, label) => {
    const btn = document.getElementById(btnId);
    const sub = document.getElementById(subId);
    if (btn && asset) btn.href = asset.browser_download_url;
    if (sub && asset?.size) sub.textContent = `${label} · ${formatBytes(asset.size)}`;
  };

  updateDesk("desk-linux-btn", "desk-linux-sub", linux, "Tauri v2 native binary (.tar.gz)");
  updateDesk("desk-macos-btn", "desk-macos-sub", macos, "Tauri v2 arm64 binary (.tar.gz)");
  updateDesk("desk-win-btn", "desk-win-sub", win, "Tauri v2 executable (.zip)");
}

function renderChangelogs(stream) {
  const listEl = document.getElementById("changelog-list");
  if (!listEl) return;

  document.querySelectorAll(".cl-tab").forEach((btn) => {
    btn.setAttribute("aria-pressed", String(btn.dataset.stream === stream));
  });

  const ghLink = document.getElementById("cl-github-link");
  if (ghLink) {
    ghLink.href = stream === "desktop" ? DESKTOP_RELEASES_URL : RELEASES_URL;
  }

  let items = [];
  if (stream === "stable") {
    items = androidReleases
      .filter((r) => !r.draft && !r.prerelease && CHANNELS.stable.tag.test(r.tag_name))
      .slice(0, 15);
  } else if (stream === "nightly") {
    items = androidReleases
      .filter((r) => !r.draft && CHANNELS.nightly.tag.test(r.tag_name))
      .slice(0, 15);
  } else {
    items = desktopReleases.filter((r) => !r.draft && /^desktop-v/.test(r.tag_name)).slice(0, 15);
  }

  if (items.length === 0) {
    items =
      stream === "desktop"
        ? [
            {
              tag_name: DESKTOP_FALLBACK_TAG,
              name: `MSync Desktop ${DESKTOP_FALLBACK_TAG}`,
              html_url: `${DESKTOP_RELEASES_URL}/tag/${DESKTOP_FALLBACK_TAG}`,
              published_at: "",
              body: FALLBACK_NOTES.desktop,
              assets: [],
            },
          ]
        : [
            {
              tag_name: FALLBACK_TAG,
              name: `Mihon Sync ${FALLBACK_TAG}`,
              html_url: `${RELEASES_URL}/tag/${FALLBACK_TAG}`,
              published_at: "",
              body: FALLBACK_NOTES.stable,
              assets: [],
            },
          ];
  }

  listEl.textContent = "";
  for (const rel of items) {
    const card = document.createElement("article");
    card.className = "release-entry";

    const head = document.createElement("div");
    head.className = "release-entry-head";

    const h2 = document.createElement("h2");
    const link = document.createElement("a");
    link.href = rel.html_url || RELEASES_URL;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.textContent = rel.name || rel.tag_name;
    h2.appendChild(link);

    const meta = document.createElement("div");
    meta.className = "release-entry-meta";
    const tagChip = document.createElement("span");
    tagChip.className = `badge-tag ${stream === "nightly" ? "warn" : stream === "desktop" ? "ok" : ""}`.trim();
    tagChip.textContent = rel.tag_name;
    meta.appendChild(tagChip);
    if (rel.published_at) {
      const dateSpan = document.createElement("span");
      dateSpan.textContent = formatDate(rel.published_at, currentLang);
      meta.appendChild(dateSpan);
    }

    head.appendChild(h2);
    head.appendChild(meta);
    card.appendChild(head);

    const body = document.createElement("div");
    body.className = "release-notes";
    renderMarkdownSafe(body, rel.body || "");
    card.appendChild(body);

    const dlAssets = (rel.assets || []).filter((a) => /\.(apk|tar\.gz|zip|txt)$/i.test(a.name));
    if (dlAssets.length > 0) {
      const chips = document.createElement("div");
      chips.className = "asset-chips";
      for (const asset of dlAssets) {
        const a = document.createElement("a");
        a.className = "asset-chip";
        a.href = asset.browser_download_url;
        a.appendChild(document.createTextNode(`${asset.name} `));
        const sm = document.createElement("small");
        sm.textContent = formatBytes(asset.size);
        a.appendChild(sm);
        chips.appendChild(a);
      }
      card.appendChild(chips);
    }

    listEl.appendChild(card);
  }
}

async function fetchAllReleases() {
  const headers = { Accept: "application/vnd.github+json" };
  await Promise.allSettled([
    fetch(`https://api.github.com/repos/${REPO}/releases?per_page=40`, { headers })
      .then((r) => (r.ok ? r.json() : []))
      .then((list) => {
        if (Array.isArray(list)) androidReleases = list;
      }),
    fetch(`https://api.github.com/repos/${DESKTOP_REPO}/releases?per_page=15`, { headers })
      .then((r) => (r.ok ? r.json() : []))
      .then((list) => {
        if (Array.isArray(list)) desktopReleases = list;
      }),
  ]);

  const latestStable = pickAndroidRelease("stable");
  if (latestStable?.tag_name) updateLiveVersionChips(latestStable.tag_name);
  renderAndroidDownload(pickAndroidRelease(currentChannel));
  renderDesktopDownload(pickDesktopRelease());
  renderChangelogs(currentChangelogStream);
}

/** Home page interactive Zero-Server Delta Sync simulator. */
function initSyncSimulator() {
  const readBtn = document.getElementById("sim-read-btn");
  const resetBtn = document.getElementById("sim-reset-btn");
  if (!readBtn) return;

  let ch = 204;
  let seq = 42;
  let syncTimer = null;

  const phoneCh = document.getElementById("sim-phone-ch");
  const phoneState = document.getElementById("sim-phone-state");
  const deskCh = document.getElementById("sim-desk-ch");
  const deskState = document.getElementById("sim-desk-state");
  const wireLog = document.getElementById("sim-wire-log");
  const payloadEl = document.getElementById("sim-payload-size");
  const seqEl = document.getElementById("sim-op-seq");

  const renderState = (pending) => {
    const pageStr = currentLang === "id" ? `Ch. ${ch} · Hal. 18/20` : `Ch. ${ch} · Page 18/20`;
    const seqStr = String(seq).padStart(4, "0");
    const kb = (1.08 + ((seq % 7) * 0.06)).toFixed(2);
    if (phoneCh) phoneCh.textContent = pageStr;
    if (phoneState) phoneState.textContent = pending ? "Pushing…" : "Reading";
    if (payloadEl) payloadEl.textContent = `${kb} KB`;
    if (seqEl) seqEl.textContent = `#${seqStr}`;
    if (wireLog) {
      wireLog.textContent = "";
      const addLine = (k, v, cls) => {
        const ks = document.createElement("span");
        ks.className = "wire-key";
        ks.textContent = k;
        const vs = document.createElement("span");
        vs.className = cls || "wire-val";
        vs.textContent = v;
        wireLog.appendChild(ks);
        wireLog.appendChild(vs);
        wireLog.appendChild(document.createTextNode("\n"));
      };
      addLine("PUT ", `devices/pixel-9/ops/op_${seqStr}.jsonl.gz`);
      addLine("op: ", "CHAPTER_PROGRESS", "wire-accent");
      addLine("work: ", "sakamoto-days");
      addLine("chapter: ", `${ch} · page: 18`);
      const st = document.createElement("span");
      st.className = pending ? "wire-accent" : "wire-ok";
      st.textContent = pending
        ? `… uploading ${kb} KB gzipped`
        : `✓ ${kb} KB gzipped · LWW merge ok`;
      wireLog.appendChild(st);
    }
    if (!pending) {
      if (deskCh) deskCh.textContent = pageStr;
      if (deskState) deskState.textContent = "Synced · 180ms";
    } else if (deskState) {
      deskState.textContent = "Pulling…";
    }
  };

  readBtn.addEventListener("click", () => {
    clearTimeout(syncTimer);
    ch += 1;
    seq += 1;
    renderState(true);
    syncTimer = setTimeout(() => renderState(false), 320);
  });

  resetBtn?.addEventListener("click", () => {
    clearTimeout(syncTimer);
    ch = 204;
    seq = 42;
    renderState(false);
  });
}

/** Home page interactive Multi-Profile Vault switcher. */
function initVaultSwitcher() {
  const tabs = document.querySelectorAll(".vault-tab");
  if (!tabs.length) return;

  const profiles = {
    main: {
      path: "devices/<id>/ops/*.jsonl.gz",
      crypto: "Transport TLS + Gzip JSONL",
      auth: "Default (No PIN)",
      scope: "Standard · Shared Trackers",
    },
    private: {
      path: "vaults/<namespace_id>/state.mse2",
      crypto: "Argon2id + XChaCha20-Poly1305 (E2E)",
      auth: "Stealth PIN Routing (Hidden)",
      scope: "Strict Fail-Closed · Isolated Outbox",
    },
  };

  tabs.forEach((btn) => {
    btn.addEventListener("click", () => {
      const mode = btn.dataset.vault === "private" ? "private" : "main";
      tabs.forEach((b) => b.setAttribute("aria-pressed", String(b === btn)));
      const p = profiles[mode];
      const set = (id, val) => {
        const el = document.getElementById(id);
        if (el) el.textContent = val;
      };
      set("vault-path", p.path);
      set("vault-crypto", p.crypto);
      set("vault-auth", p.auth);
      set("vault-scope", p.scope);
    });
  });
}

/** Docs page instant filter + scroll-spy sidebar. */
function initDocsTools() {
  const search = document.getElementById("docs-search");
  const sections = Array.from(document.querySelectorAll(".doc-section"));
  const navLinks = Array.from(document.querySelectorAll(".docs-nav a"));
  if (!sections.length) return;

  if (search) {
    search.addEventListener("input", () => {
      const q = search.value.trim().toLowerCase();
      sections.forEach((sec) => {
        const hit = !q || sec.textContent.toLowerCase().includes(q);
        sec.hidden = !hit;
      });
    });

    document.addEventListener("keydown", (e) => {
      if (e.key === "/" && document.activeElement?.tagName !== "INPUT") {
        e.preventDefault();
        search.focus();
      }
    });
  }

  if ("IntersectionObserver" in window && navLinks.length) {
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            const id = entry.target.id;
            navLinks.forEach((a) => {
              a.classList.toggle("active", a.getAttribute("href") === `#${id}`);
            });
          }
        }
      },
      { rootMargin: "-20% 0px -65% 0px" },
    );
    sections.forEach((s) => observer.observe(s));
  }
}

function initThemeAndNav() {
  const saved = localStorage.getItem("mihon_sync_theme") || "light";
  document.documentElement.setAttribute("data-theme", saved === "dark" ? "dark" : "light");

  const themeBtn = document.getElementById("theme-toggle");
  const syncThemeLabel = () => {
    const isDark = document.documentElement.getAttribute("data-theme") === "dark";
    if (themeBtn) themeBtn.textContent = isDark ? "Paper" : "Dark";
  };
  syncThemeLabel();

  themeBtn?.addEventListener("click", () => {
    const isDark = document.documentElement.getAttribute("data-theme") === "dark";
    const next = isDark ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", next);
    localStorage.setItem("mihon_sync_theme", next);
    syncThemeLabel();
  });

  const menuBtn = document.getElementById("menu-toggle");
  const drawer = document.getElementById("mobile-drawer");
  menuBtn?.addEventListener("click", () => {
    const open = drawer?.classList.toggle("open");
    menuBtn.setAttribute("aria-expanded", String(Boolean(open)));
  });
}

document.addEventListener("DOMContentLoaded", () => {
  initThemeAndNav();
  initSyncSimulator();
  initVaultSwitcher();
  initDocsTools();
  applyCopy(currentLang);
  fetchAllReleases();

  document.getElementById("lang-toggle")?.addEventListener("click", () => {
    currentLang = currentLang === "id" ? "en" : "id";
    localStorage.setItem("mihon_sync_lang", currentLang);
    applyCopy(currentLang);
  });

  document.querySelectorAll(".channel-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      currentChannel = btn.dataset.channel;
      renderAndroidDownload(pickAndroidRelease(currentChannel));
    });
  });

  document.querySelectorAll(".cl-tab").forEach((btn) => {
    btn.addEventListener("click", () => {
      currentChangelogStream = btn.dataset.stream;
      renderChangelogs(currentChangelogStream);
    });
  });

  document.querySelectorAll(".qr-tab").forEach((btn) => {
    btn.addEventListener("click", () => {
      currentQrTarget = btn.dataset.qr;
      renderQr();
    });
  });

  const qrModal = document.getElementById("qr-modal");
  const openQr = () => {
    if (qrModal && typeof qrModal.showModal === "function") {
      renderQr();
      qrModal.showModal();
    }
  };
  document.getElementById("btn-qr-open")?.addEventListener("click", openQr);
  document.getElementById("btn-qr-open")?.addEventListener("keydown", (e) => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      openQr();
    }
  });
  document.getElementById("btn-qr-enlarge")?.addEventListener("click", openQr);
  document.getElementById("btn-qr-close")?.addEventListener("click", () => qrModal?.close());
  qrModal?.addEventListener("click", (e) => {
    if (e.target === qrModal) qrModal.close();
  });

  document.getElementById("copy-repo-btn")?.addEventListener("click", async (e) => {
    const btn = e.currentTarget;
    const dict = COPY[currentLang] || COPY.id;
    try {
      await navigator.clipboard.writeText(`https://github.com/${REPO}`);
      btn.textContent = dict.copied;
      setTimeout(() => {
        btn.textContent = dict.copy_repo;
      }, 1800);
    } catch {
      window.open(`https://github.com/${REPO}`, "_blank", "noopener");
    }
  });
});

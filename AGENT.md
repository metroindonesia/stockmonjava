# AGENT.md — Panduan Pengembangan `StockMonJava`

Dokumen ini adalah referensi utama dan instruksi kerja bagi AI Coding Agent maupun pengembang yang melanjutkan pengembangan **Metro Stock Monitor (`StockMonJava`)**. Bacalah seluruh bagian dokumen ini sebelum mengubah kode, menambah fitur, atau memodifikasi query database.

---

## 1. Gambaran Umum & Status Proyek Saat Ini (`v1.0.0`)

**`StockMonJava`** adalah aplikasi web dashboard analitik mandiri berbasis **Java 21** dan **Spring Boot 3.4.2** untuk memantau posisi stok, penjualan harian, mutasi barang, *aging*, stok tanpa penjualan (*dead/slow-moving stock*), kebutuhan *replenishment* (*cover vs lead time*), *lead time* PO, serta rekonsiliasi kesehatan data untuk kategori **Kosmetik Beli Putus** (`COSMETIC`, `class_no < '9000'`).

### Tahap yang Sudah Selesai (`v1.0.0`)
- **Koneksi Sumber Data Ganda**:
  - Penarikan langsung (*read-only*) dari server **IBM Informix** menggunakan native driver `com.ibm.informix:jdbc:4.50.11` (`com.informix.jdbc.IfxDriver`) secara asinkron menggunakan **Java 21 Virtual Threads** disertai *auto-retry* ketika tabel terkunci proses *batch*.
  - Mode *offline/snapshot* melalui fitur **Import Excel** (`.xlsx` / `.xlsm` dengan sheet `Movement` dan `Doc Trx`).
- **Autentikasi Lokal & RBAC**:
  - Manajemen user lokal berbasis SQLite (`./data/auth.db`) dengan hashing password **BCrypt**, *lockout* otomatis (5x gagal = kunci 60 detik), dan *idle session timeout* (default 120 menit).
  - Tiga role pengguna: `Admin` (akses penuh + menu *User Management*), `Commercial` (akses penuh termasuk valuasi `@Cost`), dan `Operation` (fokus kuantitas operasional, tanpa tampilan/ekspor nilai `@Cost`).
- **Isolasi Cache Per-User**:
  - Setiap user memiliki state memori (`UserStockState`) dan database SQLite terpisah di `./data/stock_cache_<username>.db` sehingga proses *Refresh* atau *Import Excel* antar-pengguna tidak saling menimpa.
- **8 Modul Tab Analitik + Asisten "💬 Tanya Data"**:
  - Mencakup KPI utama, grafik SVG sales harian (POS vs manual), perhitungan tanggal posisi mundur (*As-Of Date Rollback*), tab *Per Brand*, *Per Toko*, *Stok Negatif* (dengan *audit trail* dokumen), *Aging*, *Stok Tanpa Sales* (mode bulanan & jendela lintas bulan sejak BOM beserta *drill-down* bertingkat), *Cover vs Lead Time*, *Lead Time PO*, *Kesehatan Data*, *Export Excel* (`.xlsx`) di tiap tab, tema Terang/Gelap, dan tata letak cetak A4 Landscape.
- **Dukungan Multiplatform & Deployment**:
  - Skrip siap pakai untuk Windows (`build.bat`, `start.bat`) dan Linux (`build.sh`, `start.sh`), containerisasi `Dockerfile` + `docker-compose.yml`, serta unit service `deploy/stockmonjava.service` untuk Linux `systemd`.

---

## 2. Aturan Kritis & Batasan Keamanan (WAJIB DIPATUHI)

1. **STRICT READ-ONLY KE INFORMIX**
   - **Dilarang keras** mengeksekusi perintah `INSERT`, `UPDATE`, `DELETE`, `MERGE`, `CREATE`, `ALTER`, `DROP`, `TRUNCATE`, atau *stored procedure* yang memodifikasi data pada server Informix (`ptmrm.*`).
   - Seluruh koneksi Informix wajib dibuka melalui `InformixConnectionManager.getConnection()` yang menetapkan `conn.setReadOnly(true)`, `SET ISOLATION TO DIRTY READ`, dan `SET LOCK MODE TO WAIT <detik>`.
2. **JANGAN COMMIT KREDENSIAL ATAU DATABASE LOKAL**
   - Jangan pernah menulis kredensial asli Informix atau password ke dalam kode sumber, `application.properties`, `.env.example`, atau dokumentasi.
   - File `.env` dan direktori `./data/` (`auth.db`, `stock_cache_*.db`, `tmp/`) harus tetap diabaikan oleh Git (`.gitignore`). Jika menambah konfigurasi baru, tambahkan *placeholder* aman di `.env.example` dan petakan di `application.properties`.
3. **OFFLINE-FIRST / TANPA CDN EKSTERNAL**
   - Aplikasi dijalankan di lingkungan jaringan internal/intranet yang mungkin tidak memiliki akses internet.
   - **Jangan** menambahkan `<script>`, `<link>`, font, atau library dari CDN eksternal (seperti Chart.js CDN, Tailwind CDN, Google Fonts, unpkg, jsDelivr) ke dalam `src/main/resources/static/index.html`. Gunakan Vanilla HTML/CSS/JS, SVG inline, atau aset statis lokal di dalam `src/main/resources/static/`.
4. **ISOLASI DATA MULTI-USER**
   - Jangan menyimpan data stok, hasil perhitungan, atau cache *drill-down* di field `static` atau *singleton* Spring Service yang dipakai bersama lintas user. Simpan state per user hanya di dalam `UserStockState` yang dikelola oleh `CacheService.getState(username)`.
5. **KONSISTENSI PROTEKSI ROLE `Operation` (PENYEMBUNYIAN `@Cost`)**
   - Pengguna dengan role `Operation` tidak boleh melihat nilai harga pokok (`@Cost`).
   - Setiap penambahan kolom tabel, kartu KPI, atau *export* baru yang mengandung unsur harga pokok (`cost`, `c_*`, `ns*`) wajib difilter untuk role `Operation` baik di frontend (`index.html`) maupun di backend. Aturan kolom ada di `CostFilter.isCostKey()`; setiap endpoint data baru wajib dibungkus `DashboardController.forRole()`.
6. **KOMPATIBILITAS LINUX HEADLESS & `/tmp` NOEXEC**
   - Pertahankan pengaturan `java.awt.headless=true` (dibutuhkan Apache POI) dan `org.sqlite.tmpdir` ke `<APP_DATA_DIR>/tmp` di `StockMonApplication.java` agar ekstraksi native library `sqlite-jdbc` tidak gagal pada server Linux yang me-mount `/tmp` dengan opsi `noexec`.

---

## 3. Arsitektur & Struktur Direktori

```text
stockmonjava/
├── build.gradle                     # Konfigurasi Gradle, Java 21, Spring Boot 3.4.2, Informix JDBC, SQLite, Apache POI
├── settings.gradle                  # rootProject.name = 'StockMonJava'
├── .env.example                     # Template variabel environment
├── build.bat / build.sh             # Skrip kompilasi JAR (Windows / Linux)
├── start.bat / start.sh             # Skrip menjalankan aplikasi (Windows / Linux)
├── Dockerfile / docker-compose.yml  # Deployment container multi-stage (JRE 21 Jammy, non-root user)
├── deploy/stockmonjava.service      # Template systemd unit untuk server Linux
├── data/                            # Direktori runtime lokal (di-ignore Git)
│   ├── auth.db                      # Database SQLite akun user & password hash BCrypt
│   ├── stock_cache_<username>.db    # Cache SQLite terisolasi per user (tabel: movement, doctrx, lastrecv, polt, meta)
│   └── tmp/                         # Direktori ekstraksi native library sqlite-jdbc (.dll / .so)
└── src/
    ├── main/
    │   ├── java/com/metro/stockmon/
    │   │   ├── StockMonApplication.java              # Entry point; exclude DataSourceAutoConfiguration; setup headless & sqlite tmpdir
    │   │   ├── config/
    │   │   │   └── InformixConnectionManager.java    # Builder URL jdbc:informix-sqli:// & koneksi read-only DIRTY READ
    │   │   ├── model/
    │   │   │   ├── UserAccount.java                  # Record representasi akun user (tanpa password hash)
    │   │   │   ├── UserRole.java                     # Enum role: Admin, Commercial, Operation
    │   │   │   └── UserStockState.java               # State data in-memory per user (mv, dt, lr, pol, meta, busy, msg, winFull*)
    │   │   ├── service/
    │   │   │   ├── AuthService.java                  # Autentikasi BCrypt, session token in-memory, lockout, CRUD user di auth.db
    │   │   │   ├── CostFilter.java                   # Buang field cost dari payload untuk role Operation
    │   │   │   ├── CacheService.java                 # Load & save UserStockState ke ./data/stock_cache_<username>.db
    │   │   │   ├── StockDataService.java             # Penarikan async Informix (Virtual Thread + retry lock) & parser Import Excel
    │   │   │   └── AnalyticsService.java             # Mesin kalkulasi utama seluruh KPI, rollback as-of, & 8 modul analitik
    │   │   └── controller/
    │   │       ├── AuthController.java               # Endpoint login, logout, whoami, change-password & cookie resolver (msm_sess)
    │   │       ├── UserManagementController.java     # Endpoint CRUD user khusus Admin (/api/users)
    │   │       └── DashboardController.java          # Endpoint status, data, windrill, refresh, import, test-db, & export Excel
    │   └── resources/
    │       ├── application.properties                # Pemetaan variabel .env ke properti Spring
    │       └── static/
    │           └── index.html                        # Single-Page Application (CSS tema terang/gelap/print, SVG chart, UI, Tanya Data)
    └── test/
        └── java/com/metro/stockmon/service/
            └── AnalyticsServiceTest.java             # Pengujian kontrak output buildDashboard() dengan data sintetis & cache lokal
```

> **Catatan Konfigurasi Spring JDBC**: `DataSourceAutoConfiguration` sengaja di-*exclude* pada `@SpringBootApplication` karena aplikasi tidak menggunakan satu `DataSource` tunggal, melainkan membuka koneksi JDBC Informix saat *refresh* saja dan mengelola beberapa file SQLite (`auth.db` serta `stock_cache_<user>.db`) secara dinamis.

---

## 4. Domain Bisnis & Skema Data Sumber

### 4.1 Filter Kategori, Kelas, dan Toko
- **Kategori**: Default `f.ctg_name = 'COSMETIC'` (mengikuti `app.category` / `APP_CATEGORY`).
- **Beli Putus**: Hanya mengambil `c.class_no < '9000'` (kode kelas `>= 9000` adalah barang konsinyasi dan dikecualikan).
- **Pengecualian Gudang/Toko Non-Aktif (`EXCL_STORES`)**: `('C2','69','FD','30','31','32','33')`.
- **Pemetaan 15 Toko Cabang Aktif (`AnalyticsService.STORE_MAP`)**:

| `store_no` | Kode | Nama Toko | `store_no` | Kode | Nama Toko |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `10` | **MPI** | METRO PONDOK INDAH | `20` | **MBS** | METRO BANDUNG SUPERMALL |
| `11` | **MSS** | METRO SENAYAN SQUARE | `21` | **MPS** | METRO PARK SOLO |
| `14` | **MTB** | METRO TRANS BINTARO | `25` | **MCS** | METRO CIPUTRA WORLD SURABAYA |
| `15` | **MGC** | METRO GANDARIA CITY | `27` | **MTI** | METRO TRANS ICON |
| `16` | **MPM** | METRO PURI MALL | `50` | **MTM** | METRO TRANS MAKASAR |
| `17` | **MTC** | METRO TRANS PARK CIBUBUR | `52` | **MMT** | METRO MANADO TOWNSQUARE |
| `18` | **MMC** | METRO MARGO CITY | `53` | **MCP** | METRO CENTRE POINT |
| `19` | **MRP** | METRO RESINDA PARK | | | |

### 4.2 Empat Dataset di `UserStockState` & Cache SQLite
Semua kolom di tabel cache SQLite disimpan sebagai `TEXT` oleh `CacheService` dan dikonversi secara aman menggunakan helper `str()`, `num()`, dan `parseDate()` di `AnalyticsService`.

1. **`movement` (`st.mv`)** — Sumber: `ptmrm.dm_skuol` (join `sku`, `class`, `dept`, `hrd_dept`, `mcd_ctg`, `sku_st`)
   - Granularitas: `store_no` × `sku_no` × `period` (`YYYYMM`).
   - Rumus stok akhir: `eom_calc = bom + po - do + ist_in - ist_out - wrt_off + stk_adj - sales`.
   - Valuasi menggunakan `b.unit_cost` (cost master SKU terkini) dan `a.unit_rtl` (harga barcode/retail, bukan *net sales* setelah diskon promosi).
2. **`doctrx` (`st.dt`)** — Sumber: `ptmrm.sku_mv`
   - Rincian pergerakan dokumen harian yang ditarik berdasarkan rentang tanggal posting (`update_dte`).
   - Dipakai untuk: Grafik Sales Harian, deteksi POS vs Manual Sales, *As-Of Date Rollback*, *Audit Trail* Stok Negatif, Rekonsiliasi *Kesehatan Data*, dan *PO Posting Lag* bulan aktif.
3. **`lastrecv` (`st.lr`)** — Sumber: `ptmrm.sku_mv` (`type IN ('02','05','06')`, `qty > 0`, `doc_date` 24 bulan terakhir / `APP_LASTRECV_MONTHS`)
   - Menyimpan `MAX(update_dte)` (`last_dt`) dan `MIN(update_dte)` (`first_dt`) per `store_no` × `sku_no` × `type` untuk menghitung umur stok (*Aging*) dan *hari di toko* (`dis`).
   - Jika data berasal dari **Import Excel**, `st.lr` bernilai `null` dan sistem melakukan *fallback* ke `lst_recd_date` dari `dm_skuol` (atau menampilkan pesan bahwa *Aging* memerlukan *Refresh dari Informix*).
4. **`polt` (`st.pol`)** — Sumber: `ptmrm.sku_mv` (`type = '02'`, `doc_date` 6 bulan terakhir / `APP_LEADTIME_MONTHS`)
   - Menyimpan `MIN(doc_date)` (tanggal PO dibuat) dan `MAX(update_dte)` (tanggal PO di-approve WH) per `doc_no` × `store_no` × `class_no` untuk menghitung median & P75 *lead time* historis. Hanya dokumen dengan `0 <= lag <= 120` hari yang diikutkan.

### 4.3 Kode Tipe Dokumen (`sku_mv.type`) & Konvensi Penting
| Kode | Label | Keterangan Bisnis |
| :--- | :--- | :--- |
| `01` | `ADJ QTY` | Penyesuaian kuantitas stok (`stk_adj`) |
| `02` | `PO` | Penerimaan barang dari Purchase Order vendor (`po`) |
| `05` | `IST IN` | Transfer masuk antar-toko (`ist_in` sesuai konfirmasi IT) |
| `06` | `IST OUT` | Transfer keluar antar-toko (`ist_out` sesuai konfirmasi IT) |
| `07` | `RETUR/DO` | Retur barang ke vendor / Delivery Order (`do`) |
| `08` | `RECLASS` | Reklasifikasi SKU |
| `09` | `SALES` | Penjualan (`login_id = 'informix'` → POS otomatis; selain itu → Input Manual) |
| `12` | `PRICE CHANGE` | Perubahan harga |
| `15` | `WRITE-OFF` | Penghapusan stok rusak/hilang (`wrt_off`) |

- **Deteksi Otomatis Kode IST (`AnalyticsService.recon`)**: Walaupun konfirmasi IT menyatakan `05 = IST IN` dan `06 = IST OUT`, fungsi `recon()` selalu membandingkan selisih baris antara `ist_in` dengan `05` vs `06` untuk menentukan kode `tin` yang paling akurat saat rekonsiliasi dan *rollback*.
- **Error Lock Informix (`StockDataService.LOCK_CODES`)**: Kode SQL error `-245`, `-107`, `-144`, `-154`, `-243`, `-244` dikenali sebagai penguncian tabel oleh proses *batch* server dan memicu *auto-retry* otomatis setelah jeda 20 detik.

---

## 5. Kontrak REST API

Seluruh endpoint berada di bawah prefix `/api` dan menggunakan cookie `msm_sess` (`HttpOnly`) untuk sesi autentikasi. Jika belum login atau sesi kedaluwarsa, endpoint data mengembalikan HTTP `401` dengan JSON `{"error": "Unauthorized", "auth": true}` yang otomatis memunculkan overlay login di SPA.

### Autentikasi & Manajemen User
- `GET /api/whoami` — Mengecek status sesi aktif (`authenticated`, `username`, `role`).
- `POST /api/login` — Body `{"username", "password"}`. Mengatur cookie `msm_sess`. Mengembalikan `401` jika salah atau `429` jika terkunci.
- `POST /api/logout` — Menghapus sesi dan mengosongkan cookie.
- `POST /api/change-password` — Body `{"oldPassword", "newPassword"}` (minimal 4 karakter).
- `GET /api/users` — *(Khusus `Admin`)* Daftar seluruh akun pengguna.
- `POST /api/users` — *(Khusus `Admin`)* Body `{"username", "password", "role"}`.
- `PUT /api/users/{id}` — *(Khusus `Admin`)* Mengubah `role`, status `active`, atau mereset `password`.
- `DELETE /api/users/{id}` — *(Khusus `Admin`)* Menghapus user (menolak penghapusan akun `admin` default maupun akun yang sedang dipakai login).

### Penarikan Data, Status, & Diagnostik
- `GET /api/status` — Status progres penarikan data user (`busy`, `msg`, `meta`, `has_data`, `category`, `username`, `role`). Di-*polling* setiap 1,5 detik oleh frontend selama `busy == true`.
- `POST /api/refresh` — Body `{"period": "YYYYMM", "months": 1..12, "from": "YYYY-MM-DD", "to": "YYYY-MM-DD"}`. Menjalankan penarikan Informix di Virtual Thread. Mengembalikan `409` jika refresh user tersebut sedang berjalan.
- `POST /api/import` — Multipart form (`file`) untuk mengunggah Excel `.xlsx`/`.xlsm` yang memiliki sheet `Movement` dan `Doc Trx`.
- `GET /api/test-db` — Menguji koneksi read-only Informix (`SELECT FIRST 1 tabid FROM systables`).

### Analitik & Ekspor
- `GET /api/data` — Menghasilkan seluruh payload JSON dashboard berdasarkan query params filter:
  - Filter dimensi: `dept_name3` (atau `dept`), `class_name` (atau `brand`), `store_no` (atau `store`), `period`.
  - Tanggal posisi mundur: `asof` (`YYYY-MM-DD` di dalam bulan aktif).
  - Parameter kalkulasi: `cycle` (default `2` mgg), `safety` (default `1` mgg), `over` (default `12` mgg), `new1` (default `14` hr), `new2` (default `30` hr), `win` (`month` atau `YYYYMM` awal jendela BOM), `wage` (`30` atau `all`).
- `GET /api/windrill` — Mengambil rincian *drill-down* SKU×toko dan agregasi sub-brand pada tab *Stok Tanpa Sales* (jendela lintas bulan) dengan parameter tambahan `d_store`, `d_brand`, `d_dept`. Memanfaatkan cache in-memory `st.winFullNos` dan `st.winFullAll` berdasarkan `st.winKey`.
- `GET /api/mvdrill` — *Drill-down* tab *Per Toko* (`d_store`: toko → brand → SKU) dan *Per Brand* (`d_dept` + `d_brand`: brand → toko → SKU) untuk periode aktif. Mengembalikan `lvl` dan `rows`; memakai `UserStockState.drill` dari perhitungan terakhir.
- `GET /api/export/{name}` — Mengunduh tabel aktif dalam format `.xlsx` (menggunakan Apache POI), meneruskan seluruh query params filter aktif. Nilai `{name}` yang didukung:
  `brand`, `store`, `neg`, `dead`, `win`, `repl`, `replbrand`, `agingbrand`, `agingstore`, `lag`, `ltbrand`, `ltstore`, `health`.

---

## 6. Ringkasan Logika Kalkulasi Penting (`AnalyticsService`)

Saat memodifikasi logika bisnis di `AnalyticsService.java`, perhatikan aturan berikut:

1. **Perhitungan Mundur (*As-Of Rollback* — `parseCut` & `rollback`)**:
   - Default posisi tanggal (`asof_default`) adalah **kemarin (`H-1`)** untuk bulan berjalan, atau tanggal akhir bulan untuk bulan lampau.
   - Jika user memilih tanggal `asof < asof_default` di bulan aktif, `rollback()` memfilter `doctrx` dengan `doc_date > cut` pada periode aktif lalu mengurangkan kuantitas per tipe dokumen dari angka `po`, `do`, `ist_in`, `ist_out`, `sales`, `stk_adj`, `wrt_off`, dan `eom_calc` pada `movement` bulan aktif. Validasi memastikan rentang `doctrx` yang tersimpan mencakup `cut + 1` s/d hari refresh.
2. **Dua Tahap *Aging* (`buildAging`)**:
   - Pass ke-1 menghitung tanggal terima (`_recv_date`), umur hari (`age`), dan jumlah bulan berturut-turut tanpa sales (`mns`).
   - Setelah digabungkan dengan penerimaan terbaru dari `doctrx` untuk memperoleh `dis` (*days in store* / hari di toko), Pass ke-2 (`capByDis = true`) membatasi nilai `mns` agar tidak melebihi perkiraan bulan barang berada di toko (`ceil(dis / 30.5)`).
3. **Dua Mode *Stok Tanpa Sales***:
   - **Mode Jendela Lintas Bulan (`buildWindow`, default)**: Melacak SKU×toko sejak `BOM` periode awal (`winStart`) hingga `asof` yang memiliki `sales_win <= 0` dan `eom_calc > 0`. Memisahkan stok yang sudah mengendap `> new2` hari (`old_q` / `old_cost`) dari stok yang baru datang `<= new2` hari (`new_q` / `new_cost`), serta menandai jika ada PO baru (`in_po`) masuk ke SKU yang belum laku sama sekali.
   - **Mode Bulan Aktif (`win=month`)**: Mengelompokkan stok akhir tanpa sales bulan aktif ke dalam tiga grup berdasarkan `new1` (default 14 hari) dan `new2` (default 30 hari): `dead` (`> new2` hari, termasuk porsi `BOM` awal bulan), `mid` (`new1+1` s/d `new2` hari), dan `new` (`<= new1` hari).
4. **Klasifikasi *Cover vs Lead Time* (`buildRepl`)**:
   - Menggunakan rata-rata penjualan mingguan (`wk`) dari seluruh bulan histori yang dimuat (`hist`), serta median *lead time* PO per brand (`lt_days`, minimal 3 dokumen PO; jika kurang, fallback ke median seluruh PO atau 7 hari).
   - Urutan evaluasi status (baris berikutnya menimpa baris sebelumnya sesuai prioritas):
     - Default: `Aman`
     - `woc > over` → `Overstock`
     - `woc < (ltW + cycle + safety)` → `Perlu order`
     - `woc < ltW` atau (`eom <= 0` dan `wk > 0`) → `Kritis`
     - `wk <= 0` dan `eom > 0` → `Tidak laku`
     - `wk <= 0`, `eom > 0`, dan `q_dead <= 0` → `Baru masuk`
5. **Panel "💬 Tanya Data" (`index.html`)**:
   - Berjalan sepenuhnya di sisi browser tanpa LLM/API eksternal.
   - Memetakan pertanyaan bahasa Indonesia sehari-hari menggunakan pencocokan *intent* regex (`qaIntent`), kamus sinonim brand (`BRAND_ALIAS`), kamus lokasi/singkatan toko (`STORE_ALIAS`), departemen (`qaFindDept`), dan jendela waktu (`qaFindWin`), lalu memanggil `/api/data` dengan parameter filter yang sesuai.

---

## 7. Perintah Build, Test, & Menjalankan Aplikasi

### Windows (PowerShell)
```powershell
# Menjalankan seluruh pengujian (JUnit 5)
.\gradlew.bat test

# Kompilasi & membuat executable JAR (build\libs\StockMonJava-1.0.0.jar)
.\gradlew.bat clean build

# Menjalankan aplikasi pada mode development (http://127.0.0.1:5810)
.\gradlew.bat bootRun
```

### Linux / macOS (Bash)
```bash
# Menjalankan pengujian
./gradlew test

# Build executable JAR via skrip atau Gradle
./build.sh
# atau: ./gradlew clean build

# Menjalankan aplikasi
./start.sh
```

### Docker
```bash
docker compose up -d --build
```

> **Wajib Sebelum Menyelesaikan Perubahan Kode**: Selalu jalankan `.\gradlew.bat test` (di Windows) atau `./gradlew test` (di Linux) untuk memastikan kompilasi bersih dan kontrak `AnalyticsServiceTest` tetap lulus.

---

## 8. Checklist & Pedoman Menambah Fitur Baru

Ketika mengembangkan fitur atau modul analitik baru, ikuti urutan kerja berikut:

1. **Perubahan Data Sumber (jika diperlukan)**:
   - Tambahkan atau sesuaikan query `SELECT` di `StockDataService.java` (pastikan tetap memfilter `c.class_no < '9000'`, `a.store_no NOT IN EXCL_STORES`, dan `f.ctg_name = category`).
   - Pastikan skema kolom baru kompatibel dengan serialisasi `TEXT` di `CacheService.java` dan berikan nilai fallback yang aman apabila user memuat cache lama atau memakai fitur **Import Excel**.
2. **Perubahan Mesin Analitik**:
   - Implementasikan agregasi/perhitungan di `AnalyticsService.java` dan sertakan hasilnya pada `Map<String, Object>` yang dikembalikan `buildDashboard()`.
   - Pastikan filter *cascading* (`filt()`) dan perhitungan tanggal posisi mundur (`rollback()`) ikut diterapkan secara konsisten.
3. **Dukungan Export Excel & RBAC**:
   - Tambahkan `case "<nama_export>"` baru pada `DashboardController.exportExcel()`.
   - Periksa penamaan key kolom: kolom internal yang tidak boleh diekspor harus diawali `_` (underscore), dan kolom bernilai harga pokok harus terdeteksi oleh `CostFilter.isCostKey()` agar otomatis tersembunyi bagi role `Operation`.
4. **Pembaruan Frontend SPA (`index.html`)**:
   - Pertahankan variabel CSS (`--bg`, `--surface-1`, `--text-primary`, dll.) agar tampilan otomatis mendukung **Dark Mode** dan `@media print` (**A4 Landscape**).
   - Gunakan helper `esc()` saat menyisipkan teks dinamis ke HTML untuk mencegah XSS, serta helper `n0()`, `rp()`, dan `pct()` untuk format angka Indonesia (`id-ID`).
   - Pastikan pengguna ber-role `Operation` (`CURRENT_ROLE === 'Operation'`) tidak melihat nilai `@Cost` di UI maupun di panel *Tanya Data*.
5. **Pengujian (`src/test/java/...`)**:
   - Perbarui `AnalyticsServiceTest.java` atau tambahkan test class baru untuk memverifikasi struktur key JSON, perhitungan angka batas (*edge cases*), dan kompatibilitas dengan cache SQLite yang sudah ada.

---

## 9. Peluang Pengembangan Berikutnya (Backlog & Catatan Teknis)

Berikut adalah beberapa area teknis yang patut diperhatikan apabila diminta mengembangkan tahap selanjutnya:

1. **Sanitasi `@Cost` di Tingkat Payload API & Panel *Tanya Data*** — *selesai (v1.1.0)*:
   - `/api/data`, `/api/windrill`, dan `/api/mvdrill` melewati `CostFilter.strip()` untuk role `Operation`; kartu dan *Tanya Data* memakai qty. Persentase tanpa sales untuk role ini berbasis qty, bukan cost.
   - Belum ditangani: sesi yang sedang aktif tetap memakai role lama sampai user logout, walau role-nya diubah atau akunnya dinonaktifkan di *User Management*.
2. **Persistensi Session Autentikasi**:
   - Token sesi (`sessions`) dan pencatat gagal login (`attempts`) di `AuthService` saat ini disimpan di memori (`ConcurrentHashMap`), sehingga restart aplikasi akan me-logout seluruh user. Jika dibutuhkan sesi yang tahan *restart*, simpan sesi ke tabel `sessions` di `auth.db`.
3. **Tombol Uji Koneksi Informix di UI**:
   - Endpoint `GET /api/test-db` sudah tersedia di `DashboardController` (dan tercatat di `README.md`), namun belum memiliki tombol pemicu di header atau modal Admin pada `index.html`. Dapat ditambahkan sebagai fitur diagnostik cepat bagi `Admin`.
4. **Integrasi Data *Open PO* pada Modul *Replenishment***:
   - Kalkulasi `order_qty` pada tab *Cover vs Lead Time* (`buildRepl`) saat ini baru menghitung kekurangan terhadap target stok (`(ltW + cycle + safety) * wk - eomPos`) dan belum dikurangi *Open PO* (PO yang sudah diterbitkan tetapi belum diterima/di-approve gudang). Jika tabel *Open PO* di Informix sudah teridentifikasi, integrasikan secara *read-only* ke dalam `StockDataService` dan `buildRepl()`.
5. **Optimasi Memori untuk Dataset Besar**:
   - `UserStockState` menyimpan baris data sebagai `List<Map<String, Object>>` di heap JVM per user yang aktif. Jika jumlah user konkuren atau rentang bulan historis ditingkatkan secara signifikan, pertimbangkan konversi baris `movement` dan `doctrx` menjadi *typed Java `record`* dengan tipe primitif (`double`, `int`) untuk memangkas pemakaian memori hingga >60%.
6. **Modularisasi Kode Frontend**:
   - Seluruh tampilan dan skrip SPA saat ini berada di satu file `src/main/resources/static/index.html`. Jika fitur UI terus bertambah, pecah menjadi modul aset statis lokal (`css/app.css`, `js/app.js`, `js/qa.js`) dengan tetap menjaga prinsip *zero external CDN*.

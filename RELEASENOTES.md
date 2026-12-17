# Release Notes — Metro Stock Monitor (`StockMonJava`)

## v1.1.0 (draft, belum dirilis)

- **Proteksi `@Cost` role Operation**: nilai cost tidak lagi dikirim ke browser. Sebelumnya masih ada di respons `/api/data` dan `/api/windrill`, jawaban *Tanya Data*, serta kartu di tab *Stok Tanpa Sales* dan *Cover vs Lead Time*. Penggantinya adalah qty.
- **Ganti user di browser yang sama**: data, *drill-down*, dan percakapan *Tanya Data* user sebelumnya dibersihkan saat logout/login.
- **Drill-down Per Toko dan Per Brand** (dari v1.5 Python): toko → brand → SKU, dan brand → toko → SKU. Di tab *Stok Tanpa Sales*, klik brand sekarang brand → toko → SKU.
- Export `replbrand` bertambah kolom `excess_qty`.

---

## v1.0.0 (Rilis Perdana) — 17 Desember 2026

Selamat datang di rilis perdana **Metro Stock Monitor (`StockMonJava`) v1.0.0**.  
Versi ini menghadirkan aplikasi dashboard web mandiri berbasis **Java 21** dan **Spring Boot 3.4** untuk memantau posisi stok, pergerakan barang, *aging*, kebutuhan *replenishment*, hingga audit kualitas data kategori **Kosmetik Beli Putus** (`COSMETIC`, `class_no < 9000`) secara langsung dari database **IBM Informix** maupun file **Excel**.

---

### Sorotan Utama

- **Koneksi Native Informix JDBC yang Aman (Read-Only)**
  - Terhubung langsung menggunakan driver resmi `com.informix.jdbc.IfxDriver` dalam mode **`read-only`** (`SELECT` saja) tanpa mengubah data sumber.
  - Dilengkapi pengaturan `SET ISOLATION TO DIRTY READ` dan `SET LOCK MODE TO WAIT`, serta mekanisme *auto-retry* otomatis apabila tabel sedang dikunci oleh proses *batch* di server.
  - Penarikan data berjalan secara asinkron di latar belakang menggunakan **Java 21 Virtual Threads** disertai indikator progres *real-time* dan fitur uji koneksi (`/api/test-db`).

- **Multi-User dengan Cache Lokal Terisolasi**
  - Setiap pengguna memiliki database cache SQLite masing-masing (`./data/stock_cache_<username>.db`), sehingga proses *Refresh dari Informix* atau *Import Excel* oleh satu pengguna tidak mengganggu data pengguna lain.
  - Mendukung mode kerja *offline/snapshot* melalui fitur **Import Excel** (`.xlsx` / `.xlsm` dengan sheet `Movement` dan `Doc Trx`).

- **Autentikasi Lokal & Kontrol Akses Berbasis Role (RBAC)**
  - Manajemen akun lokal berbasis SQLite (`./data/auth.db`) dengan hashing password **BCrypt**, penguncian sementara otomatis (60 detik setelah 5x gagal login), dan *idle session timeout* (120 menit).
  - Dukungan tiga peran pengguna:
    - **`Admin`**: Akses penuh ke seluruh modul analitik (termasuk nilai `@Cost`) serta menu **User Management** untuk menambah user, mengubah role, menonaktifkan akun, mereset password, dan menghapus user.
    - **`Commercial`**: Akses penuh ke seluruh data stok, penjualan, dan valuasi `@Cost`.
    - **`Operation`**: Fokus pada pemantauan kuantitas operasional dengan penyembunyian otomatis seluruh metrik dan kolom berbasis `@Cost` baik di layar dashboard maupun pada file hasil *Download Excel*.
  - Fitur **Ganti Password** mandiri bagi seluruh pengguna.

---

### Fitur Analitik & Modul Dashboard

1. **Ringkasan KPI & Grafik Sales Harian**
   - Kartu ringkasan instan untuk **Stok Akhir** (`qty`, `@Cost`, `@Retail`), **Sales** (`qty` & `@Harga barcode`), **Penerimaan PO**, **Sell-through**, **Weeks of Cover (WOC)**, **Stok Negatif**, dan **Stok Tanpa Sales**.
   - Grafik batang interaktif **Sales Harian** dari `Doc Trx` yang memisahkan transaksi POS otomatis (`informix`) dan transaksi input manual.

2. **Filter Bertingkat & Perhitungan Tanggal Posisi Mundur (*As-Of Rollback*)**
   - Filter dinamis (*cascading*) berdasarkan **Departemen**, **Brand / Class**, dan **15 Toko Cabang Metro** (`MBS`, `MCP`, `MCS`, `MGC`, `MMC`, `MMT`, `MPI`, `MPM`, `MPS`, `MRP`, `MSS`, `MTB`, `MTC`, `MTI`, `MTM`).
   - Kemampuan memilih **tanggal posisi mundur (*as-of date*)** di bulan aktif, di mana sistem secara otomatis menghitung mundur stok akhir dan mutasi dari detail transaksi harian.

3. **Analisis Per Brand & Per Toko**
   - Tabel agregasi komprehensif mencakup `BOM`, `PO`, `IST net`, `Sales`, `EOM qty`, `EOM @Cost`, `EOM @Retail`, `Sell-through`, `WOC`, jumlah SKU berstok, porsi stok tanpa sales, serta indikator stok negatif.

4. **Deteksi Stok Negatif & Jejak Dokumen (*Audit Trail*)**
   - Daftar lengkap SKU×toko dengan saldo stok akhir negatif beserta penanda khusus untuk saldo negatif bawaan bulan sebelumnya (`BOM negatif`).
   - Klik pada nomor SKU untuk membuka rincian kronologis dokumen transaksi (`PO`, `IST IN/OUT`, `RETUR/DO`, `SALES`, `ADJ QTY`, `WRITE-OFF`), lengkap dengan tanggal dokumen, tanggal posting, nomor dokumen, dan ID pengguna.

5. **Analisis Aging Stok**
   - Distribusi umur stok berdasarkan tanggal penerimaan terakhir (`PO` / `IST masuk` dari histori `sku_mv` 24 bulan terakhir atau `lst_recd_date`) ke dalam kelompok umur hari, dapat dilihat berdasarkan **Per Brand** atau **Per Toko** dalam satuan **`@Cost`** maupun **`Qty`**.
   - Dilengkapi matriks nilai stok tanpa penjualan selama `1` s/d `N` bulan berturut-turut.

6. **Stok Tanpa Sales (*Dead / Slow-Moving Stock*)**
   - Pemantauan fleksibel dengan dua mode *capture sales*: **Per bulan aktif** (pengelompokan stok baru masuk vs stok mengendap berdasarkan batas hari di toko yang dapat disesuaikan) atau **Jendela lintas bulan sejak BOM tertentu**.
   - Fitur *drill-down* bertingkat (**Per Toko → Brand → Detail SKU** dan **Per Brand → Detail SKU**) beserta penanda peringatan jika terdapat penerimaan PO baru pada SKU yang sama sekali belum terjual.

7. **Cover vs Lead Time (*Replenishment*)**
   - Klasifikasi otomatis kesehatan stok tiap SKU×toko ke dalam status **`Kritis`**, **`Perlu order`**, **`Aman`**, **`Overstock`**, **`Baru masuk`**, dan **`Tidak laku`** dengan memperhitungkan laju penjualan aktual, *lead time* historis, *order cycle*, dan *safety stock*.

8. **Lead Time PO & Keterlambatan Posting (*Posting Lag*)**
   - Evaluasi *lead time* dokumen PO historis (6 bulan terakhir) per Brand dan per Toko, disertai pemantauan rata-rata keterlambatan posting PO bulan berjalan dan daftar dokumen dengan *lag* tertinggi (`> 7 hari`).

9. **Kesehatan Data & Rekonsiliasi**
   - Rekonsiliasi otomatis nilai mutasi antara tabel ringkasan bulanan (`dm_skuol`) dan tabel transaksi dokumen (`sku_mv`) untuk komponen `PO`, `DO`, `Sales`, `Stock Adj`, `IST In`, dan `IST Out`.
   - Pemeriksaan anomali integritas data (`EOM mismatch`, baris duplikat, `BOM` negatif, harga retail `<= 0`, `unit_cost > unit_rtl`, serta rekapitulasi proporsi *manual sales* per user).

10. **Fitur Pendukung Produktivitas**
    - **💬 Tanya Data**: Panel asisten interaktif untuk menanyakan ringkasan dan peringkat data menggunakan bahasa sehari-hari.
    - **Export Excel (`.xlsx`)**: Unduh tabel hasil analisis dari seluruh tab secara langsung menggunakan Apache POI.
    - **Tema Terang / Gelap & Mode Cetak**: Tampilan responsif tanpa ketergantungan internet/CDN eksternal (cocok untuk jaringan intranet tertutup) serta format cetak **A4 Landscape** siap ekspor ke PDF.

---

### Dukungan Multiplatform & Deployment

- **Windows & Linux Native**: Tersedia skrip siap pakai untuk kompilasi dan eksekusi di Windows (`build.bat`, `start.bat`) maupun Linux (`build.sh`, `start.sh`).
- **Docker & Docker Compose**: Dilengkapi `Dockerfile` *multi-stage* berbasis `eclipse-temurin:21-jre-jammy` (*headless* & *non-root user*) serta `docker-compose.yml` dengan *persistent volume* `./data:/app/data`.
- **Linux `systemd` Service**: Tersedia template unit service di `deploy/stockmonjava.service` untuk menjalankan aplikasi secara otomatis di server produksi Linux.

---

### Spesifikasi Teknis

| Komponen | Teknologi / Versi |
| :--- | :--- |
| **Runtime & Framework** | Java 21+, Spring Boot 3.4.2 |
| **Keamanan Autentikasi** | Spring Security Crypto (`BCrypt`), Local Session Management |
| **Database Sumber** | IBM Informix JDBC Driver `4.50.11` (Read-Only) |
| **Database Lokal & Cache** | SQLite JDBC (`org.xerial:sqlite-jdbc:3.47.1.0`) |
| **Pemrosesan Excel** | Apache POI OOXML `5.3.0` |
| **Antarmuka Web** | Single-Page Application (Vanilla HTML5, CSS3, SVG Chart, ES6+) |
| **Port Default** | `5810` (dapat dikonfigurasi melalui `.env`) |

---

### Catatan Instalasi & Keamanan Awal

1. Salin file `.env.example` menjadi `.env` dan sesuaikan parameter koneksi Informix (`INFORMIX_HOST`, `INFORMIX_PORT`, `INFORMIX_DB`, `INFORMIX_USER`, `INFORMIX_PASSWORD`) serta `SERVER_ADDRESS` (`127.0.0.1` untuk akses lokal atau `0.0.0.0` untuk akses jaringan/LAN).
2. Saat dijalankan pertama kali, aplikasi otomatis membuat akun administrator awal (`admin`). **Segera ubah password default** melalui tombol **Ganti Password** di pojok kanan atas setelah login pertama.

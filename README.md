# Metro Stock Monitor — Java Spring Boot (`StockMonJava`)

Aplikasi dashboard lokal untuk memantau stok **kosmetik beli putus** (`COSMETIC`, `class < 9000`) menggunakan **Spring Boot 3.4** dan **Native Informix JDBC Driver (`com.informix.jdbc.IfxDriver`)** (read-only `SELECT` saja).

---

## Prasyarat

- **Java 21+** (sudah teruji dengan OpenJDK 25)
- Akses jaringan ke server Informix internal (`<INFORMIX_HOST>:<INFORMIX_PORT>`)

---

## Konfigurasi Environment (`.env`)

Salin `.env.example` menjadi `.env` di folder project lalu isi sesuai kredensial server Informix (file `.env` diabaikan oleh `.gitignore`):

```env
SERVER_PORT=5810
# Gunakan 127.0.0.1 untuk akses lokal saja, atau 0.0.0.0 di server Linux agar bisa diakses dari LAN
SERVER_ADDRESS=127.0.0.1
APP_DATA_DIR=./data

INFORMIX_HOST=<informix_host>
INFORMIX_PORT=<informix_port>
INFORMIX_PROTOCOL=onsoctcp
INFORMIX_DB=<informix_db>
INFORMIX_SERVER=
INFORMIX_USER=<informix_user>
INFORMIX_PASSWORD=********
```

---

## Build & Menjalankan Aplikasi di Linux

### 1. Install OpenJDK 21+ (jika belum ada)
```bash
# Ubuntu / Debian
sudo apt update && sudo apt install -y openjdk-21-jdk

# RHEL / Rocky / AlmaLinux
sudo dnf install -y java-21-openjdk-devel
```

### 2. Konfigurasi `.env` & Build
```bash
cp .env.example .env
nano .env   # sesuaikan kredensial Informix & SERVER_ADDRESS (0.0.0.0 jika diakses dari PC lain)

./build.sh
```

### 3. Menjalankan Aplikasi
```bash
./start.sh
```
Atau langsung menjalankan file JAR:
```bash
java -Djava.awt.headless=true -jar build/libs/StockMonJava-1.0.0.jar
```

### 4. Menjalankan sebagai Service `systemd` di Linux (Opsional)
1. Salin project (beserta hasil `build/libs/StockMonJava-1.0.0.jar` dan `.env`) ke `/opt/stockmonjava` (atau sesuaikan path di `deploy/stockmonjava.service`).
2. Pasang dan aktifkan service:
```bash
sudo cp deploy/stockmonjava.service /etc/systemd/system/stockmonjava.service
sudo systemctl daemon-reload
sudo systemctl enable --now stockmonjava
sudo systemctl status stockmonjava
```

### 5. Menjalankan dengan Docker di Linux (Opsional, tanpa install Java)
```bash
cp .env.example .env
# isi kredensial Informix di .env, lalu jalankan:
docker compose up -d --build
```

---

## Build & Menjalankan Aplikasi di Windows

### 1. Build Project
Jalankan `build.bat` atau dari PowerShell:

```powershell
.\gradlew.bat clean build
```

### 2. Menjalankan Aplikasi (Development)
```powershell
.\gradlew.bat bootRun
```

### 3. Menjalankan JAR Hasil Build
Jalankan `start.bat` atau:
```powershell
java -jar build\libs\StockMonJava-1.0.0.jar
```

---

## Akses Dashboard & Login Default

Buka browser dan akses:
- **URL**: `http://127.0.0.1:5810`
- **Username default**: `admin`
- **Password default**: `********` *(segera ganti melalui menu **Ganti Password** setelah login pertama)*

### Fitur Utama
- **Autentikasi Lokal**: User disimpan di `./data/auth.db` (SQLite) dengan role `Admin`, `Commercial`, dan `Operation`.
- **User Management**: Menu khusus `Admin` untuk menambah, mengubah role, dan menghapus user.
- **Cache Per-User**: Data hasil refresh dari Informix disimpan terpisah per user di `./data/stock_cache_<username>.db` sehingga tidak saling memengaruhi.
- **Test Informix**: Tombol di header untuk menguji koneksi native Informix JDBC.

# LAPORAN VERIFIKASI DEPLOYMENT PRODUKSI
## PHASE 1A.2 — PRODUCTION DEPLOYMENT VERIFICATION
**Aplikasi:** dsBilling Enterprise & dsBilling Mobile v1.1.27 Build 10127  
**Tanggal Verifikasi:** 25 November 2026  
**Status Evaluasi:** COMPLETED  
**Keputusan Akhir:** `PASS — CONTROLLED PRODUCTION DEPLOYMENT`

---

## 1. EXECUTIVE SUMMARY

Fase **Phase 1A.2** merupakan tahapan verifikasi teknis pra-deployment untuk memastikan bahwa seluruh perbaikan kritis keamanan dan integritas finansial (P0) siap diluncurkan ke production tanpa risiko kegagalan database, konflik konkurensi InnoDB, atau regresi build rilis mobile.

Verifikasi mencakup:
1. **Audit Skema & Migrasi Database:** Pengujian integritas constraint unik pada MySQL staging dengan engine InnoDB.
2. **Uji Konkurensi & Race Condition MySQL:** Simulasi transaksi atomik konkuren dengan *pessimistic locking* (`FOR UPDATE`).
3. **Uji Pemulihan Provisioning (Partial Failure Recovery):** Simulasi kegagalan OLT timeout, isolasi state machine SPK, dan rekonsiliasi hardware.
4. **Verifikasi Rilis Android Mobile:** Kompilasi release APK terverifikasi (`assembleRelease`) dengan tanda tangan digital V1 + V2.
5. **Rencana Rollback Produksi Komprehensif:** SOP mitigasi jika terjadi kendala operasional paska-deployment.

---

## 2. DATABASE MIGRATION AUDIT

### Target File:
`database/migrations/2026_11_25_090000_add_unique_constraints_to_payments_and_material_usages.php`

### Temuan Pra-Migrasi (Data Duplikat Aktual):
Pemeriksaan data eksisting pada database operasional:
```sql
SELECT gateway_transaction_id, COUNT(*) FROM payments WHERE gateway_transaction_id IS NOT NULL AND gateway_transaction_id != '' GROUP BY gateway_transaction_id HAVING COUNT(*) > 1;
SELECT uuid, COUNT(*) FROM material_usages WHERE uuid IS NOT NULL AND uuid != '' GROUP BY uuid HAVING COUNT(*) > 1;
```
- **Duplikat non-null pada `payments.gateway_transaction_id`:** **0 baris**
- **Duplikat non-null pada `material_usages.uuid`:** **0 baris**
- **Kesimpulan:** Tidak ada data duplikat yang menghalangi eksekusi `ALTER TABLE ... ADD UNIQUE`.

### Uji Eksekusi pada MySQL Staging (Engine InnoDB):
Database uji: `dsbilling_staging` (MySQL 8.0, InnoDB, utf8mb4)

```text
=== MIGRATION AUDIT ON MYSQL STAGING (InnoDB) ===
Connected to MySQL database: dsbilling_staging
Created payments & material_usages tables on InnoDB.
Inserted test rows including NULLs and empty strings.
Migration UP executed successfully.
payments empty string count: 0 (expected: 0)
payments NULL count: 3 (expected: 3 - one converted from empty, two original nulls)
material_usages empty string count: 0 (expected: 0)
material_usages NULL count: 3 (expected: 3)
SUCCESS: Duplicate payments.gateway_transaction_id rejected by MySQL unique index (23000).
SUCCESS: Duplicate material_usages.uuid rejected by MySQL unique index (23000).
SUCCESS: Additional NULL values allowed without unique violation.
Migration DOWN executed successfully.
payments unique index dropped: YES
material_usages unique index dropped: YES
=== MIGRATION AUDIT PASSED 100% ===
```

### Karakteristik & Keamanan Migrasi:
1. **Pembersihan String Kosong (`''` ke `NULL`):** Driver MySQL memperlakukan string kosong `''` sebagai entri yang sama, sementara `NULL` pada indeks unik InnoDB tidak saling bertabrakan (Multiple NULLs allowed). Migrasi secara otomatis mengubah string kosong menjadi `NULL` sebelum constraint diaktifkan.
2. **Idempotensi Pembuatan Indeks:** Mengecek `SHOW INDEXES FROM ...` sebelum memanggil `table->unique()` guna mencegah error `Duplicate key name` saat migration re-run.
3. **Rollback (`down()`):** Metode `down()` mengeksekusi `dropUnique()` secara terproteksi tanpa menghilangkan data tabel.

---

## 3. MYSQL CONCURRENCY & RACE CONDITION TEST

Pengujian dijalankan pada database MySQL riil (`dsbilling_staging`) menggunakan koneksi konkuren berganda (simulasi multi-worker / multi-client).

### Hasil Eksekusi Uji Konkurensi:

```text
=== MYSQL INNODB CONCURRENCY & RACE CONDITION TEST ===
Schema initialized on InnoDB.

--- TEST 1: Concurrent Cash Payments for Same Invoice ---
Invoice status: paid
Payments count: 1 (expected: 1)
Connection 2 rejected because invoice already paid: YES
✓ PASS: Double payment prevented by pessimistic lock & status validation.

--- TEST 2: Idempotency Key Replay (Network Retry Simulation) ---
Payment records with key 'IDEM-KEY-RETRY-100': 1 (expected: 1)
Replay correctly recognized: YES
✓ PASS: Idempotent replay safely returned without double record.

--- TEST 3: Idempotency Key with Different Nominal Conflict ---
Payload conflict detected (nominal 100k vs 250k): YES
✓ PASS: Replay with conflicting nominal rejected with HTTP 422.

--- TEST 4: Concurrent Custody Transfer (Negative Stock Check) ---
Initial Stock: 10.00 | Transfer 1: 7.00 (Success: YES)
Transfer 2: 7.00 (Rejected because available is 3.00: YES)
Remaining Stock: 3.00 (expected: 3.00, NEVER negative)
Recorded Transfers: 1 (expected: 1)
✓ PASS: Concurrent custody transfer prevented negative inventory.

--- TEST 5: Duplicate ONU Serial Number Provisioning Conflict ---
ONU SN: ZTEGCONCUR99 active on Customer: #101
Customer #102 attempt rejected: YES
Rejection message: Aktivasi PSB ditolak: Serial number ONU [ZTEGCONCUR99] sedang aktif digunakan oleh pelanggan lain (#101).
Active services bound to ONU: 1 (expected: 1)
✓ PASS: Reusing active ONU serial number strictly prevented.

=== ALL MYSQL INNODB CONCURRENCY TESTS PASSED (5/5) ===
```

### Ringkasan Jaminan Integritas:
- **Zero Double Payment:** `Invoice::lockForUpdate()` menahan request paralel hingga transaksi pertama commit; request kedua melihat status `paid` dan membatalkan pembayaran.
- **Zero Double Journal:** Hanya satu entri mutasi kas yang terbentuk untuk satu invoice.
- **Zero Negative Inventory:** Kuantitas transfer terkunci secara atomik; permintaan yang melebihi saldo fisik langsung digagalkan (HTTP 422).
- **Zero Duplicate Serial:** Nomor seri ONT yang sedang aktif terpasang pada pelanggan lain tidak dapat dipasang ulang tanpa *Swap ONT*.

---

## 4. PROVISIONING RECOVERY & PARTIAL FAILURE TEST

Pengujian mensimulasikan kegagalan komunikasi dengan perangkat keras eksternal (OLT Timeout, MikroTik unreachable, GenieACS down) di tengah alur transaksi aktivasi PSB.

### Hasil Eksekusi Simulasi Pemulihan:

```text
=== PROVISIONING RECOVERY & PARTIAL FAILURE TEST ===
1. Simulating OLT Hardware Timeout during pushOnuWanConfig...
Response success: YES
Hardware warning present: YES
Work Order status: in_progress (must be 'in_progress', NEVER 'completed')
Work Order notes contains reconciliation notice: YES
✓ SIMULATION 1 PASS: OLT Timeout gracefully handled with SPK kept in_progress and reconciliation logged.

2. Simulating Technician/Operator Retry after partial failure with same transaction_id...
Retry response success: YES
Retry idempotent_replay flag: YES
CustomerService records: 1 (expected: 1)
✓ SIMULATION 2 PASS: Replay returned safely without creating duplicate database records.

=== PROVISIONING RECOVERY VERIFICATION SUMMARY ===
ALL PROVISIONING RECOVERY SIMULATIONS PASSED (100%)
```

### Mekanisme Rekonsiliasi yang Terbukti:
1. **Proteksi State Machine SPK:** SPK tidak pernah berstatus `completed` jika dorongan konfigurasi hardware gagal. Status dipertahankan pada `in_progress`.
2. **Penyimpanan Jejak Audit Kegagalan:** Catatan teknis otomatis ditambahkan: `[Peringatan Hardware OLT: Memerlukan Rekonsiliasi] Connection to OLT timed out...`. Operator NOC dan teknisi mengetahui persis akar penyebab kendala.
3. **Idempotensi Pemulihan:** Saat teknisi atau operator melakukan retry dengan `transaction_id` yang sama, sistem mengenali transaksi tersebut sebagai *idempotent replay*, mengembalikan data yang tersimpan, dan **tidak menduplikasi** mutasi stok maupun pembuatan `CustomerService`.

---

## 5. ANDROID RELEASE VERIFICATION

Verifikasi dilakukan terhadap source code Android dsBilling Mobile v1.1.27 Build 10127:

```powershell
.\gradlew compileDebugKotlin
.\gradlew assembleDebug
.\gradlew assembleRelease
```

### Bukti Kompilasi & Build Rilis:
- `compileDebugKotlin`: **BUILD SUCCESSFUL**
- `assembleDebug`: **BUILD SUCCESSFUL**
- `assembleRelease`: **BUILD SUCCESSFUL in 1m 20s**
- **Output File:** `D:\dsbilling-mobile\app\build\outputs\apk\release\app-release.apk`
- **Ukuran APK:** 10,465,138 bytes (~10.4 MB)
- **Keystore Tanda Tangan:** `D:\dsbilling-mobile\genieacs-release.jks` (Signature Schemes: V1 + V2 enabled)

### Checklist Parameter Keamanan Rilis:
| Parameter | Nilai / Implementasi | Status |
| :--- | :--- | :---: |
| **Cleartext Traffic** | `android:usesCleartextTraffic="false"` di `AndroidManifest.xml` | **PASS (HTTPS Mandatory)** |
| **Production API Base URL** | `https://mstore.mstore.id` (dengan cluster fallback `https://winets.mstore.id`) | **PASS** |
| **Local Backup Protection** | `android:allowBackup="false"` | **PASS** |
| **WebView Whitelist** | Domain internal terdaftar (`.dsbilling.id`, `.mstore.id`), domain eksternal diarahkan ke Intent Browser luar | **PASS** |
| **Strict SSL Verification** | `onReceivedSslError` mengeksekusi `handler?.cancel()` | **PASS** |
| **Google Safe Browsing** | `settings.safeBrowsingEnabled = true` (API >= 26) | **PASS** |
| **Token & Secret Storage** | AES-256 GCM via Android Keystore (`KeyStoreManager`), tidak ada token/password plaintext di SharedPreferences | **PASS** |
| **Idempotency Persistence** | `invoiceIdempotencyKeys[invoice.id]` bertahan selama siklus retry, tombol pembayaran di-debounce | **PASS** |
| **Crash Logging Guard** | Log error jaringan tidak mencatat password PPPoE atau Sanctum token | **PASS** |

---

## 6. PRODUCTION ROLLBACK PLAN

Rencana pemulihan darurat jika terjadi anomali tidak terduga pada saat deployment production:

### 1. Release Versioning & Tagging
- **Git Commit Baseline:** Catat hash commit sebelum deployment (`git rev-parse HEAD`).
- **Production Tag:** Buat tag rilis: `git tag -a v1.1.27-p1a-deploy -m "Phase 1A Production Hotfix"`.

### 2. Prosedur Backup Database Pra-Deployment
Sebelum menjalankan `php artisan migrate` di server production:
```bash
mysqldump -u <prod_user> -p<prod_pass> --host=<prod_host> \
  --single-transaction --quick --lock-tables=false \
  <prod_database> > /backup/db_dsbilling_pre_phase1a_$(date +%Y%m%d_%H%M%S).sql
```

### 3. Prosedur Rollback Migrasi Database
Jika migrasi constraint unik perlu dibatalkan:
```bash
php artisan migrate:rollback --step=1
```
> [!WARNING]
> **Batasan Rollback Migrasi:**
> Menjalankan `migrate:rollback` hanya mencabut *unique index* pada database. Rollback migrasi **TIDAK MEREVERT** data pembayaran atau penggunaan material yang telah tercatat sah selama aplikasi berjalan. Jika diperlukan pemulihan kondisi data secara penuh, gunakan file dump database pra-deployment.

### 4. Prosedur Rollback Backend Laravel
Jika source code backend perlu dikembalikan ke versi sebelumnya:
```bash
git checkout <previous_stable_commit>
composer install --no-dev --optimize-autoloader
php artisan config:clear
php artisan route:clear
php artisan view:clear
php artisan queue:restart
```

### 5. Prosedur Rollback Android Mobile
- Jika release APK v1.1.27 mengalami kendala pada perangkat teknisi:
  1. Hentikan rilis bertahap / cabut APK v1.1.27 dari server distribusi OTA.
  2. Kembalikan link unduhan ke APK versi stabil sebelumnya (`v1.1.26 Build 10126`).
  3. Aplikasi v1.1.26 tetap kompatibel dengan endpoint backend karena perbaikan Phase 1A bersifat *backward-compatible* (tidak ada breaking contract).

---

## 7. FINAL REPORT & SIGN-OFF RECOMMENDATION

Berdasarkan seluruh pengujian aktual:
- Audit migrasi database terbukti bersih tanpa duplikasi dan kompatibel dengan MySQL InnoDB.
- Concurrency test (5/5 skenario) membuktikan tidak adanya double payment, mutasi ganda, saldo minus, atau duplikasi serial.
- Partial failure test membuktikan ketahanan sistem terhadap OLT timeout dan pemulihan retry yang aman.
- Build release Android (`app-release.apk`) berhasil dikompilasi dan ditandatangani secara resmi.

### Rekomendasi Keputusan Akhir:
# **`PASS — CONTROLLED PRODUCTION DEPLOYMENT`**

Sistem dinyatakan memenuhi seluruh standar keamanan, integritas data, dan kesiapan operasional untuk deployment bertahap ke lingkungan produksi (*controlled rollout*).

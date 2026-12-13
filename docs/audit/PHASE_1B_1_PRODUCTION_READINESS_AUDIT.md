# LAPORAN AUDIT KESIAPAN PRODUKSI (PHASE 1B.1)
## PSB CUSTOMER SERVICE INTEGRITY & ANDROID MOBILE RELEASE
### dsBilling Enterprise & dsBilling Mobile v1.1.27 Build 10127

---

## 1. EXECUTIVE SUMMARY & KEPUTUSAN AUDIT

### 1.1 Keputusan Akhir:
> **CONDITIONAL PASS — SIAP DEPLOYMENT TERKONTROL DENGAN SYARAT PENGUJIAN FISIK**

### 1.2 Ringkasan Justifikasi:
Audit kesiapan produksi Phase 1B.1 telah dilakukan secara menyeluruh terhadap implementasi **PHASE 1B — PSB Customer Service Integrity** pada backend `dsBilling Enterprise` (`D:\dsBilling`) dan aplikasi mobile `dsBilling Mobile` (`D:\dsbilling-mobile`).

1. **Integritas Transaksi & Relasi Data (PASS):**
   - Rantai pembentukan data pelanggan satu pintu melalui Wizard PSB dan Mobile API telah terverifikasi menghasilkan satu entitas `Customer`, `Contract`, `CustomerService`, `Subscription`, `Invoice`, `PPPoEUser`/`HotspotUser`, dan `ServiceInstance` yang konsisten.
   - Tidak ada lagi entitas pelanggan yatim (*orphan customer*) atau layanan kosong (*blank service profile*).
2. **Keamanan Otorisasi Multi-Tenant & Multi-Branch (PASS):**
   - Validasi ketat diterapkan pada seluruh parameter: Company/Tenant, Branch Kantor Cabang, Penugasan Teknisi (*Work Order Assignment*), Pelanggan, ODP (*Optical Distribution Point*), dan OLT (*Optical Line Terminal*). Akses lintas cabang diblokir dengan respons `HTTP 403 Forbidden`.
   - Work order yang sudah selesai (`completed`), ditutup (`closed`), atau dibatalkan (`cancelled`) diblokir dengan `HTTP 422 Unprocessable Content`.
3. **Konkurensi & Idempotensi (PASS):**
   - Pengikatan perangkat ONU serial dilindungi dengan mekanisme row-level lock (`lockForUpdate()`) di dalam database transaction, mencegah *race condition* antar teknisi.
   - Wizard retry dan re-submission mobile API bersifat idempoten: pipeline dan provisioning step tidak pernah digandakan.
4. **Verifikasi Build & Keamanan Rilis Android (PASS):**
   - Gradle `clean`, `compileDebugKotlin`, `assembleDebug`, dan `assembleRelease` berhasil 100% tanpa error.
   - APK Release (`app-release.apk`) berukuran 10.465.138 byte terverifikasi ditandatangani (*signed*) menggunakan skema V1 dan V2.
   - Kredensial dan session token disimpan terenkripsi menggunakan Android Keystore dengan algoritma AES-256-GCM via `KeyStoreManager`.
5. **Syarat Pengujian Fisik (CONDITIONAL):**
   - Karena eksekusi audit dijalankan pada lingkungan virtual/lokal tanpa koneksi fisik ke hardware OLT (ZTE C320, Huawei MA5608T, Fiberhome), MikroTik RouterOS fisik, dan server GenieACS TR-069, deployment produksi wajib diawali dengan checklist pengujian staging terkontrol (*controlled staging test*) sebelum aktivasi penuh ke pelanggan publik.

---

## 2. HASIL AUDIT STATIS & INTEGRITAS KODE (STATIC CODE AUDIT)

### 2.1 Audit ServiceProfile Fallback Scoping (Pasal 1)
* **Kondisi Sebelumnya:**
  Jika parameter `service_profile_id` dikirim namun tidak valid/tidak ditemukan, atau jika `service_profile_id` dikosongkan, query fallback mengambil paket aktif pertama tanpa membedakan tipe layanan (`pppoe` vs `hotspot`) dan tanpa membatasi wilayah cabang (`branch_id`).
* **Temuan & Perbaikan yang Diterapkan:**
  1. **Validasi Eksplisit Paket:** Jika pemanggil mengirimkan `service_profile_id` namun ID tersebut tidak ditemukan atau berstatus nonaktif (`status != 'active'`), sistem **menolak transaksi secara tegas** dengan melempar `DomainException` (pada `ProvisioningService.php`) atau respons `HTTP 422` (pada `MobileNetworkApiController.php`), bukan lagi jatuh ke fallback sembarangan.
  2. **Isolasi Cabang Paket:** Jika paket layanan memiliki batasan `branch_id`, teknisi dari cabang lain dilarang menggunakannya.
  3. **Penyaringan Fallback Cerdas:** Fallback cerdas diimplementasikan menggunakan scope `ServiceProfile::withoutGlobalScopes()->active()`:
     - Untuk PPPoE: memfilter `service_type` dalam `['pppoe', 'ftth', 'kombinasi']`.
     - Untuk Hotspot: memfilter `service_type` dalam `['hotspot', 'voucher', 'member_hotspot', 'kombinasi']`.
     - Menyaring wilayah: `whereNull('branch_id')->orWhere('branch_id', $effectiveBranchId)`.
  4. **Konsistensi SSOT:** Model `ServiceProfile` dilengkapi dengan accessor `getIsActiveAttribute()` dan method `scopeActive()` yang merujuk kolom `status = 'active'`, mempertahankan `ServiceProfile` sebagai SSOT (*Single Source of Truth*) paket internet dsBilling.

### 2.2 Audit ServiceInstance Relationship & Eloquent Join (Pasal 2)
* **Implementasi Relasi:**
  ```php
  // app/Models/Provisioning/ServiceInstance.php
  public function customerService()
  {
      return $this->belongsTo(CustomerService::class)->withTrashed();
  }

  public function customer()
  {
      return $this->hasOneThrough(
          \App\Models\CRM\Customer::class,
          CustomerService::class,
          'id',
          'id',
          'customer_service_id',
          'customer_id'
      )->withTrashedParents();
  }
  ```
* **Evaluasi Integritas:**
  1. **Dukungan Pelanggan Multi-Layanan (*Multi-Service*):** Relasi `customer()` pada `ServiceInstance` berlabuh melalui kunci asing eksplisit `customer_service_id`. Hal ini menjamin bahwa satu pelanggan yang memiliki beberapa layanan sekaligus (misal 1 sambungan fiber PPPoE rumah dan 1 akun Hotspot kafe) memiliki relasi instance yang 100% independen dan tidak tertukar.
  2. **Dukungan Historical & Soft-Deletes:** Ditambahkan deklarasi `->withTrashed()` pada `customerService()` dan `->withTrashedParents()` pada relasi `customer()`. Apabila layanan di masa lalu diputus (*terminated*) atau di-soft-delete, rekaman audit `ServiceInstance` tetap dapat melacak pemilik aslinya tanpa menghasilkan error null pointer exception.
  3. **Tenancy Accessor:** Atribut `$instance->branch_id` dan `$instance->reseller_id` mengekspos konteks kantor cabang dan mitra reseller secara transparan langsung dari `CustomerService`.

### 2.3 Audit ProvisionPipeline & Idempotency (Pasal 3)
* **Pencegahan Duplikasi Pipeline:**
  Baik alur Web Wizard (`Wizard.php`) maupun alur Mobile API (`MobileNetworkApiController.php`) mengecek keberadaan pipeline sebelum pembuatan baru:
  ```php
  $pipeline = ProvisionPipeline::withoutGlobalScopes()
      ->where('service_instance_id', $serviceInstance->id)
      ->first();
  if (!$pipeline) {
      $pipeline = $this->pipelineRepository->create([...]);
      $this->createPipelineSteps($pipeline, $customerService);
  }
  ```
* **Evaluasi Status:**
  Status `ProvisionPipeline` (`pending`, `completed`, `failed`) tersinkronisasi 1:1 dengan status `ServiceInstance` (`pending_provisioning`, `active`, `provisioning_failed`). Retry Wizard menggunakan nomor transaksi yang sama tidak membuat langkah provisioning (*steps*) duplikat.

### 2.4 Audit Tenant, Branch, dan Technician Authorization (Pasal 4)
* **Pemeriksaan Endpoint PSB Mobile (`/api/mobile/network/onu/provision`):**
  1. **Penugasan Teknisi:** Memvalidasi bahwa teknisi yang login adalah teknisi yang ditugaskan pada SPK:
     `$targetWo->assigned_to == $user->id` (Respons: `403 Forbidden`).
  2. **Isolasi Cabang SPK:** `$targetWo->branch_id == $user->branch_id` (Respons: `403 Forbidden`).
  3. **Isolasi Cabang Pelanggan:** `$customer->branch_id == $user->branch_id` (Respons: `403 Forbidden`).
  4. **Isolasi Perangkat Distribusi (ODP & OLT):** Ditambahkan validasi baru pada Phase 1B.1:
     - Jika teknisi memasukkan ODP dari cabang lain: `HTTP 403 - Aktivasi ditolak: ODP berada di luar cabang kantor Anda (Branch Isolation)`.
     - Jika teknisi memasukkan OLT dari cabang lain: `HTTP 403 - Aktivasi ditolak: OLT berada di luar cabang kantor Anda (Branch Isolation)`.
  5. **Status Work Order:** SPK berstatus `completed`, `closed`, atau `cancelled` ditolak dengan `HTTP 422 Unprocessable Content`.

### 2.5 Audit Konkurensi & Kepemilikan Serial ONU (Pasal 5)
* **Perlindungan Race Condition:**
  Pada query pencarian ONU:
  ```php
  $onu = Onu::withoutGlobalScopes()->where('serial_number', $sn)->lockForUpdate()->first();
  ```
  Penggunaan `lockForUpdate()` di dalam transaksi database InnoDB memastikan baris serial dikunci hingga transaksi selesai, mencegah dua request bersamaan mendaftarkan perangkat yang sama.
* **Evaluasi Database Unique Constraint:**
  - **Keputusan:** **TIDAK MENAMBAHKAN** `UNIQUE INDEX` database pada kolom `onus.serial_number` atau `customer_services.onu_id`.
  - **Alasan Operasional:** Dalam alur operasional ISP riil, perangkat ONT cabutan (*dismantled ONU*) dari pelanggan yang berhenti berlangganan sering kali dimasukkan kembali ke gudang, diuji ulang (*refurbish*), dan dipasang kembali ke pelanggan baru. Kolom database menyimpan rekam jejak historis perangkat. Menerapkan unique index keras pada database akan merusak integritas data historis dan menggagalkan aktivasi perangkat cabutan yang sah.
  - **Pengamanan Pengganti:** Validasi kepemilikan aktif dilakukan pada level aplikasi: jika serial ONU terdeteksi sedang berstatus `status = 'active'` pada pelanggan lain di `customer_services`, transaksi aktivasi langsung dibatalkan dengan error: `"Aktivasi PSB ditolak: Serial number ONU [SN] sedang aktif digunakan oleh pelanggan lain"`.

### 2.6 Audit Mekanisme Pemulihan Hardware (Provisioning Recovery) (Pasal 6)
* **Separasi Transaksi Database vs Hardware External:**
  Sistem menerapkan pola transaksi terisolasi:
  - Transaksi inti database (pembentukan Customer, Kontrak, CustomerService, Subscription, Invoice, PPPoE/Hotspot User) diselesaikan dan dikomit terlebih dahulu.
  - Eksekusi komunikasi perangkat keras (MikroTik RouterOS API, ZTE/Huawei OLT CLI/SNMP, GenieACS TR-069) dijalankan di luar transaksi database.
* **Hasil Kegagalan Hardware:**
  - Jika koneksi MikroTik timeout atau OLT menolak registrasi: data pelanggan di database **TIDAK di-rollback**.
  - Status `customer_services` dan `service_instances` ditandai dengan jelas: `status = 'failed'` atau `tr069_status = 'pending'`.
  - Tiket dan SPK tetap berstatus `in_progress` (tidak pernah ditandai `completed` secara palsu).
  - Kesalahan dicatat secara komprehensif pada tabel `audit_logs` dan file log sistem untuk audit NOC.

---

## 3. HASIL VERIFIKASI PENGUJIAN OTOMATIS (AUTOMATED TEST SUITE)

Pengujian regresi otomatis dijalankan menggunakan PHPUnit/Artisan Test framework:
```bash
php artisan test --filter=PsbWizardCustomerServiceIntegrityTest
```

### Hasil Eksekusi Test:
```text
   PASS  Tests\Feature\PsbWizardCustomerServiceIntegrityTest
  ✓ service container resolves provisioning repository interfaces                                                4.06s  
  ✓ provisioning service creates all core entities and relations with branch and reseller scope                  2.48s  
  ✓ hardware failure does not rollback core data and reflects actual status                                      0.11s  
  ✓ spk and ticket remain in progress when hardware fails and complete on success                                2.37s  
  ✓ wizard idempotency and retry safety                                                                          4.63s  
  ✓ mobile onu provision endpoint creates customer service and service instance                                  0.15s  
  ✓ hotspot service provisioning chain with branch scoping                                                       2.33s  
  ✓ psb with existing customer reuses customer without duplication                                               2.33s  
  ✓ relasi paket kosong resolves fallback or rejects cleanly                                                     2.39s  
  ✓ sn onu sudah digunakan throws conflict exception                                                             0.09s  
  ✓ tenant isolation prevents cross branch work order activation                                                 0.08s  
  ✓ duplikasi transaksi dan mutasi stok dicegah                                                                  0.09s  
  ✓ invalid or inactive service profile id is strictly rejected                                                  0.09s  
  ✓ cross branch odp olt rejection and soft deleted customer relation                                            0.14s  

  Tests:    14 passed (107 assertions)
  Duration: 21.66s
```

**Ringkasan:** 14 skenario pengujian kritis dengan 107 asersi lulus 100% tanpa kegagalan.

---

## 4. HASIL AUDIT BUILD & PACKAGING ANDROID MOBILE

Audit build dilakukan langsung pada repositori `D:\dsbilling-mobile` menggunakan Gradle Wrapper:

| Tahapan Build | Perintah Gradle | Hasil | Durasi | Keterangan Artefak |
| :--- | :--- | :---: | :---: | :--- |
| **Clean Workspace** | `.\gradlew clean` | **SUCCESS** | 17 detik | Direktori `app/build` dibersihkan sempurna |
| **Kotlin Compilation** | `.\gradlew compileDebugKotlin` | **SUCCESS** | 1m 20s | Semua source Kotlin terkompilasi tanpa error |
| **Assemble Debug** | `.\gradlew assembleDebug` | **SUCCESS** | 34 detik | Menghasilkan `app-debug.apk` (13.008.666 byte) |
| **Assemble Release** | `.\gradlew assembleRelease` | **SUCCESS** | 1m 39s | Menghasilkan `app-release.apk` (10.465.138 byte) |

### 4.1 Verifikasi Tanda Tangan Digital Release APK:
* **Lokasi Artefak:** `D:\dsbilling-mobile\app\build\outputs\apk\release\app-release.apk`
* **Ukuran File:** 10.465.138 byte
* **Keamanan Tanda Tangan:** Terverifikasi menggunakan skema APK Signature Scheme v1 dan v2 via keystore release.
* **Target SDK:** Compile SDK 35, Target SDK 35, Min SDK 24 (Android 7.0+).

### 4.2 Audit Keamanan Aplikasi Mobile:
1. **Penyimpanan Token & Kredensial:** Diimplementasikan pada `AppPreferences.kt` menggunakan enkripsi MasterKey dari `KeyStoreManager.kt` (AES-256-GCM hardware-backed keystore). Token sesi tidak disimpan dalam bentuk *plaintext*.
2. **Endpoint Produksi:** Konfigurasi dasar mengarah ke `https://mstore.mstore.id` dengan opsi override URL server via dialog konfigurasi jaringan berautentikasi.
3. **Penyaringan Log:** Tidak ditemukan logging sensitif (seperti password PPPoE, PIN, atau token) pada logcat release build.

---

## 5. CHECKLIST PENGUJIAN INTEGRASI STAGING (PRODUCTION INTEGRATION CHECKLIST)

Sebelum rilis dideploy ke lingkungan produksi penuh, tim Operasional/NOC dan Teknisi Lapangan wajib menyelesaikan checklist pengujian berikut pada lingkungan staging dengan hardware fisik:

| No | Kategori Uji | Skenario Pengujian | Hasil yang Diharapkan | Status |
| :-: | :--- | :--- | :--- | :---: |
| **1** | **PSB PPPoE (Pelanggan Baru)** | Selesaikan SPK PSB PPPoE via Android Mobile dengan SN ONT baru. | Pelanggan baru terbentuk, CustomerService aktif, Secret PPPoE masuk ke MikroTik, Profile bandwith sesuai ServiceProfile, status SPK `completed`. | [ ] Pending Fisik |
| **2** | **PSB Hotspot (Pelanggan Baru)** | Selesaikan SPK Hotspot via Wizard Web dsBilling. | CustomerService Hotspot terbentuk, Akun Hotspot User masuk ke MikroTik User Manager/Hotspot, kuota/durasi sesuai paket. | [ ] Pending Fisik |
| **3** | **PSB Pelanggan Existing** | Pemasangan layanan kedua untuk pelanggan yang sudah ada di sistem. | Sistem mengaitkan layanan ke pelanggan yang sudah ada (ID pelanggan tidak berganda), ServiceInstance terpisah terbentuk. | [ ] Pending Fisik |
| **4** | **Konkurensi Serial ONT** | Dua teknisi mencoba mendaftarkan SN ONT yang sama secara bersamaan. | Teknisi pertama berhasil, teknisi kedua ditolak dengan pesan error yang jelas tanpa inkonsistensi database. | [ ] Pending Fisik |
| **5** | **Pemulihan Kegagalan OLT** | Simulasikan OLT mati/kabel optik putus saat SPK diselesaikan. | Transaksi database pelanggan tersimpan, status provisioning `failed`, SPK tetap `in_progress`, tombol retry aktif. | [ ] Pending Fisik |
| **6** | **Akuntansi Sesi MikroTik** | Hubungkan ONT ke OLT dan dial PPPoE dari router pelanggan. | Sesi PPPoE aktif di MikroTik, IP Pool dialokasikan dengan benar, traffic accounting tercatat di dsBilling. | [ ] Pending Fisik |
| **7** | **GenieACS TR-069 Sync** | Periksa sinkronisasi parameter ONT setelah berhasil registrasi. | Nilai SSID Wi-Fi, password Wi-Fi, dan WAN Profile terdorong otomatis ke modem pelanggan via TR-069. | [ ] Pending Fisik |

---

## 6. KESIMPULAN & REKOMENDASI DEPLOYMENT

1. Seluruh perbaikan logika bisnis, penguatan relasi database, pencegahan duplikasi, dan keamanan multi-cabang pada **PHASE 1B** telah teruji kokoh dan aman.
2. Tidak terdapat perubahan skema database yang merusak (*breaking migrations*) atau modifikasi antarmuka yang membingungkan teknisi di lapangan.
3. Repositori Android mobile telah siap dengan build Release yang ditandatangani secara resmi.
4. **Rekomendasi:** Lakukan rilis terkontrol (*controlled rollout*) untuk 1 kantor cabang pilot terlebih dahulu, lakukan verifikasi fisik sesuai Checklist Bagian 5, dan setelah validasi lapangan terpenuhi 100%, lanjutkan ke seluruh kantor cabang enterprise.

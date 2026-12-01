# Panduan: Rilis ke Google Play & Langganan Premium

Panduan ini untuk pemilik aplikasi. Kerjakan berurutan; setiap bagian menyebut di mana tombolnya.

## Ringkasan cara kerja

- **Gratis**: 3 identifikasi foto per hari, katalog, panduan, Kebun Saya.
- **Premium** (produk `premium`, paket `bulanan` Rp19.900 dan `tahunan` Rp149.900, coba gratis 7 hari):
  identifikasi tanpa batas, Dokter Tanaman, Chat AI, Bandingkan Foto.
- **Paket kredit** (sekali beli, tidak kedaluwarsa): 1 kredit = 1 identifikasi foto atau 1 diagnosis
  Dokter Tanaman. `kredit_15` Rp7.900, `kredit_40` Rp14.900, `kredit_100` Rp29.900.
  Urutan pemakaian: Premium → 3 identifikasi gratis harian → kredit.
- Pembayaran lewat Google Play. Setelah membayar, aplikasi mengirim bukti pembelian ke Cloud
  Function `verifyPlaySubscription`, yang memeriksanya langsung ke Google Play lalu menyimpan status
  premium di Firestore `entitlements/{uid}`. Status ini tidak bisa diubah dari HP.
  Pembelian kredit diperiksa oleh `verifyCreditPurchase` (saldo di `credits/{uid}`), dan setiap
  analisis yang memakai kredit dipotong oleh `useCredit`.

## 1. Simpan kunci upload di GitHub (sekali saja)

Kunci upload dipakai untuk menandatangani file AAB yang diunggah ke Play Console. **Simpan cadangan
file `kenali-tanaman-upload.jks` dan kata sandinya di tempat aman** (mis. Google Drive pribadi).

Di GitHub: repo ini → **Settings → Secrets and variables → Actions → New repository secret**.
Buat tiga secret:

| Nama secret | Isi |
|---|---|
| `UPLOAD_KEYSTORE_BASE64` | seluruh isi file `keystore-base64.txt` |
| `UPLOAD_STORE_PASSWORD` | kata sandi kunci |
| `UPLOAD_KEY_PASSWORD` | kata sandi kunci (sama) |

Setelah itu setiap push ke `main` juga menghasilkan file **AAB** di halaman Actions
(bagian *Artifacts*, nama `kenali-tanaman-play-aab`).

## 2. Firebase: paket Blaze dan Cloud Function

1. Firebase Console → kiri bawah **Upgrade** → pilih **Blaze**, hubungkan kartu pembayaran.
   Pasang batas anggaran di Google Cloud Console → **Billing → Budgets & alerts**.
2. Buka **Google Cloud Shell**: https://shell.cloud.google.com (pilih project `kenali-tanaman`).
3. Jalankan perintah berikut satu per satu:

   ```bash
   git clone https://github.com/tkrismantoro-lab/kenali-tanaman-2.0.git
   ```

   ```bash
   cd kenali-tanaman-2.0/functions && npm install && cd ..
   ```

   ```bash
   npx firebase-tools deploy --project kenali-tanaman --only functions,firestore:rules
   ```

   Perintah ini memasang tiga fungsi: `verifyPlaySubscription`, `verifyCreditPurchase`, `useCredit`.
   Bila diminta login, ikuti tautan yang muncul. Bila ditanya mengaktifkan API, jawab `y`.
4. Aktifkan **Google Play Android Developer API**:
   https://console.cloud.google.com/apis/library/androidpublisher.googleapis.com?project=kenali-tanaman
5. Catat email akun layanan Cloud Function: Google Cloud Console → **IAM & Admin → Service accounts**,
   biasanya `102221937433-compute@developer.gserviceaccount.com`. Email ini dipakai di langkah 3.7.

## 3. Google Play Console

1. Daftar di https://play.google.com/console (biaya sekali bayar US$25, verifikasi identitas).
2. **Create app**: nama *Teman Kebun: Dokter Tanaman* (judul Play Store maks. 30 huruf), aplikasi, gratis (langganan dijual di dalam aplikasi).
3. **Test and release → Testing → Internal testing → Create new release**, unggah file AAB dari
   langkah 1. Setujui **Play App Signing**. Tambahkan email Anda sebagai penguji.
4. **Monetize with Play → Products → Subscriptions → Create subscription**:
   - Product ID: `premium`
   - Base plan 1: ID `bulanan`, perpanjangan otomatis, periode 1 bulan, harga Rp19.900.
   - Base plan 2: ID `tahunan`, perpanjangan otomatis, periode 1 tahun, harga Rp149.900.
   - Di masing-masing base plan: **Add offer** → ID `coba-gratis-7-hari`, kelayakan *New customer
     acquisition*, fase *Free trial* 7 hari. Aktifkan (Activate) base plan dan offer.
5. **Monetize with Play → Products → In-app products → Create product** (tiga kali):

   | Product ID | Nama | Harga |
   |---|---|---|
   | `kredit_15` | 15 Kredit Analisis AI | Rp7.900 |
   | `kredit_40` | 40 Kredit Analisis AI | Rp14.900 |
   | `kredit_100` | 100 Kredit Analisis AI | Rp29.900 |

   Aktifkan (Activate) setiap produk. Aplikasi otomatis "mengonsumsi" pembelian kredit, jadi
   pengguna bisa membeli paket yang sama berkali-kali.
6. **Setup → App integrity**: tautkan project Google Cloud `kenali-tanaman` (untuk Play Integrity).
   Lalu salin **SHA-1** dan **SHA-256** dari *App signing key certificate* dan tambahkan keduanya
   di Firebase → Project settings → aplikasi Android → **Add fingerprint**.
   Tanpa ini, login Google dan AI tidak jalan di versi dari Play Store.
7. **Users and permissions → Invite new users**: masukkan email akun layanan dari langkah 2.5,
   beri izin **View financial data** dan **Manage orders and subscriptions**.
8. **Setup → License testing**: tambahkan email penguji agar bisa mencoba berlangganan tanpa ditagih.

## 4. Firebase App Check untuk versi Play Store

Firebase Console → **App Check → Apps** → aplikasi Android → pastikan **Play Integrity** terdaftar
(SHA-256 dari langkah 3.6 sudah ditambahkan). APK debug dari GitHub Releases tetap memakai
*debug token* seperti sebelumnya.

## 5. Uji coba

1. Pasang aplikasi dari tautan **Internal testing** (bukan APK dari GitHub; pembayaran hanya bisa
   diuji dari versi Play).
2. Masuk dengan Google → Profil → **Upgrade** → pilih paket → bayar dengan *test card*.
3. Status di Profil berubah menjadi **Premium aktif**; Dokter Tanaman dan Chat AI terbuka.

## Premium untuk pemilik & penguji (tanpa membayar)

Status Premium dibaca dari Firestore `entitlements/{ID akun}`. Aplikasi tidak bisa menulis dokumen ini,
tetapi pemilik project bisa dari Firebase Console. Cara ini berjalan walau Blaze & fungsi server belum dipasang.

1. Di aplikasi (masuk dengan Google): **Profil → ID akun → Salin**.
2. Firebase Console → **Firestore** → koleksi `entitlements` (buat bila belum ada: **Start collection**).
3. **Add document**, Document ID = ID akun tadi, isi field:

| Field | Tipe | Isi |
|---|---|---|
| `active` | boolean | `true` |
| `expiryTime` | timestamp | mis. 31 Des 2027 (opsional; tanpa field ini Premium berlaku sampai dimatikan) |
| `basePlanId` | string | `tahunan` (opsional, hanya untuk tampilan) |
| `note` | string | `akses pemilik` (opsional, pengingat) |

4. Buka ulang aplikasi → Profil menampilkan **Premium aktif**.
5. Untuk mencoba kredit: koleksi `credits` → Document ID = ID akun → field `balance` (number) `100`.

Mematikan: ubah `active` menjadi `false` atau hapus dokumennya. Jangan berikan akses ini ke akun lain selain penguji.

## Kode promo (bonus kredit)

Untuk penjual tanaman, komunitas, atau kreator. Buat di Firebase Console → **Firestore Database** →
**Start collection** `promoCodes` → Document ID = kodenya dalam huruf besar (mis. `SAHABATKEBUN`), dengan field:

| Field | Tipe | Contoh | Arti |
|---|---|---|---|
| `active` | boolean | `true` | Matikan (`false`) untuk menghentikan kode |
| `credits` | number | `10` | Kredit yang didapat per akun |
| `maxUses` | number | `200` | Batas jumlah akun yang boleh memakai (`0` = tanpa batas) |
| `uses` | number | `0` | Diisi otomatis, mulai dari 0 |
| `expiresAt` | timestamp | 31 Des 2027 | Opsional, tanggal kedaluwarsa |

Pengguna menukar kode di layar **Premium → Punya kode promo?**. Satu akun hanya bisa memakai kode yang sama satu kali.
Perlu deploy ulang fungsi (langkah 2.3) agar fungsi `redeemPromoCode` terpasang.

## Batasan saat ini

- Jatah 3 identifikasi gratis dihitung di HP (bisa direset dengan menghapus data aplikasi).
- Kredit dipotong setelah analisis berhasil; bila HP sedang tanpa internet saat itu, pemotongan bisa terlewat.
- Perubahan langganan (perpanjangan, pembatalan) diperbarui saat aplikasi dibuka.
  Real-time developer notifications (RTDN) belum dipasang.

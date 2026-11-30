# Panduan: Rilis ke Google Play & Langganan Premium

Panduan ini untuk pemilik aplikasi. Kerjakan berurutan; setiap bagian menyebut di mana tombolnya.

## Ringkasan cara kerja

- **Gratis**: 3 identifikasi foto per hari, katalog, panduan, Kebun Saya.
- **Premium** (produk `premium`, paket `bulanan` dan `tahunan`, coba gratis 7 hari):
  identifikasi tanpa batas, Dokter Tanaman, Chat AI, Bandingkan Foto.
- Pembayaran lewat Google Play. Setelah membayar, aplikasi mengirim bukti pembelian ke Cloud
  Function `verifyPlaySubscription`, yang memeriksanya langsung ke Google Play lalu menyimpan status
  premium di Firestore `entitlements/{uid}`. Status ini tidak bisa diubah dari HP.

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

   Bila diminta login, ikuti tautan yang muncul. Bila ditanya mengaktifkan API, jawab `y`.
4. Aktifkan **Google Play Android Developer API**:
   https://console.cloud.google.com/apis/library/androidpublisher.googleapis.com?project=kenali-tanaman
5. Catat email akun layanan Cloud Function: Google Cloud Console → **IAM & Admin → Service accounts**,
   biasanya `102221937433-compute@developer.gserviceaccount.com`. Email ini dipakai di langkah 3.6.

## 3. Google Play Console

1. Daftar di https://play.google.com/console (biaya sekali bayar US$25, verifikasi identitas).
2. **Create app**: nama *Kenali Tanaman*, aplikasi, gratis (langganan dijual di dalam aplikasi).
3. **Test and release → Testing → Internal testing → Create new release**, unggah file AAB dari
   langkah 1. Setujui **Play App Signing**. Tambahkan email Anda sebagai penguji.
4. **Monetize with Play → Products → Subscriptions → Create subscription**:
   - Product ID: `premium`
   - Base plan 1: ID `bulanan`, perpanjangan otomatis, periode 1 bulan, isi harga.
   - Base plan 2: ID `tahunan`, perpanjangan otomatis, periode 1 tahun, isi harga.
   - Di masing-masing base plan: **Add offer** → ID `coba-gratis-7-hari`, kelayakan *New customer
     acquisition*, fase *Free trial* 7 hari. Aktifkan (Activate) base plan dan offer.
5. **Setup → App integrity**: tautkan project Google Cloud `kenali-tanaman` (untuk Play Integrity).
   Lalu salin **SHA-1** dan **SHA-256** dari *App signing key certificate* dan tambahkan keduanya
   di Firebase → Project settings → aplikasi Android → **Add fingerprint**.
   Tanpa ini, login Google dan AI tidak jalan di versi dari Play Store.
6. **Users and permissions → Invite new users**: masukkan email akun layanan dari langkah 2.5,
   beri izin **View financial data** dan **Manage orders and subscriptions**.
7. **Setup → License testing**: tambahkan email penguji agar bisa mencoba berlangganan tanpa ditagih.

## 4. Firebase App Check untuk versi Play Store

Firebase Console → **App Check → Apps** → aplikasi Android → pastikan **Play Integrity** terdaftar
(SHA-256 dari langkah 3.5 sudah ditambahkan). APK debug dari GitHub Releases tetap memakai
*debug token* seperti sebelumnya.

## 5. Uji coba

1. Pasang aplikasi dari tautan **Internal testing** (bukan APK dari GitHub; pembayaran hanya bisa
   diuji dari versi Play).
2. Masuk dengan Google → Profil → **Upgrade** → pilih paket → bayar dengan *test card*.
3. Status di Profil berubah menjadi **Premium aktif**; Dokter Tanaman dan Chat AI terbuka.

## Batasan saat ini

- Jatah 3 identifikasi gratis dihitung di HP (bisa direset dengan menghapus data aplikasi).
- Perubahan langganan (perpanjangan, pembatalan) diperbarui saat aplikasi dibuka.
  Real-time developer notifications (RTDN) belum dipasang.

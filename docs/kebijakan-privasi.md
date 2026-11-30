# Kebijakan Privasi Kenali Tanaman

Berlaku sejak: [TANGGAL RILIS]

Kebijakan ini menjelaskan data apa yang dikumpulkan aplikasi **Kenali Tanaman** (paket `id.kenalitanaman.app`),
untuk apa data itu dipakai, dan bagaimana Anda dapat menghapusnya. Aplikasi ini dikelola oleh
**[NAMA PENGEMBANG]** ("kami"). Kebijakan ini disusun dengan memperhatikan Undang-Undang Nomor 27 Tahun 2022
tentang Pelindungan Data Pribadi.

## 1. Data yang kami kumpulkan

| Data | Kapan | Untuk apa |
|---|---|---|
| Nama, alamat email, dan ID akun Google | Saat Anda masuk dengan Google | Menyimpan Kebun Saya, status Premium, dan saldo kredit pada akun Anda |
| Foto tanaman yang Anda ambil atau pilih | Saat Anda menekan Analisis/Diagnosis | Dikirim ke layanan AI Google Gemini (melalui Firebase AI Logic) untuk dianalisis |
| Data kebun: tanaman, catatan, foto yang Anda simpan, diagnosis, jadwal perawatan | Saat Anda menyimpannya | Menampilkan kembali data Anda di aplikasi |
| Informasi pembelian (token pembelian, produk, masa berlaku) | Saat Anda berlangganan atau membeli kredit | Memastikan pembelian sah dan mengaktifkan Premium/kredit |
| Data pemakaian aplikasi (layar yang dibuka, perkiraan negara, jenis perangkat, ID instans aplikasi) | Saat aplikasi dipakai | Statistik untuk memperbaiki aplikasi (Firebase Analytics) |
| Token verifikasi aplikasi | Saat aplikasi memanggil layanan AI | Mencegah penyalahgunaan (Firebase App Check / Play Integrity) |

Kami **tidak** menerima atau menyimpan data kartu, rekening, atau dompet digital Anda. Pembayaran diproses sepenuhnya oleh Google Play.
Mode Demo tidak mengirim data akun; datanya hanya tersimpan di perangkat.

## 2. Pihak yang memproses data

Data diproses oleh penyedia layanan berikut atas nama kami:
- **Google Firebase** (Authentication, Cloud Firestore, Cloud Functions, Analytics, App Check) — penyimpanan dan pemrosesan data.
- **Google Gemini melalui Firebase AI Logic** — analisis foto dan pertanyaan Anda.
- **Google Play** — pembayaran langganan dan kredit.

Kami tidak menjual data pribadi Anda dan tidak membagikannya untuk iklan pihak ketiga.

## 3. Penyimpanan dan keamanan

Data disimpan di infrastruktur Google Cloud. Akses ke data dibatasi dengan aturan keamanan sehingga setiap akun hanya
dapat membaca datanya sendiri. Status Premium dan saldo kredit hanya dapat diubah oleh server setelah diperiksa ke Google Play.

Data akun disimpan selama akun Anda aktif. Foto yang dikirim untuk dianalisis tidak kami simpan kecuali Anda menyimpannya ke Kebun Saya.

## 4. Hak Anda dan penghapusan akun

Anda dapat:
- **Menghapus akun dan seluruh data** di aplikasi: **Profil → Hapus akun & semua data**. Penghapusan bersifat permanen.
- **Meminta penghapusan tanpa aplikasi**: kirim email ke **[EMAIL DUKUNGAN]** dengan subjek "Hapus Akun Kenali Tanaman"
  dari alamat email akun Google Anda. Kami memprosesnya paling lambat 14 hari kerja.
- Meminta salinan atau perbaikan data Anda melalui email yang sama.

Menghapus akun **tidak** membatalkan langganan Google Play. Batalkan langganan di Google Play → Pembayaran & langganan.

## 5. Anak-anak

Aplikasi ini tidak ditujukan untuk anak di bawah 13 tahun, dan kami tidak dengan sengaja mengumpulkan data mereka.

## 6. Hasil AI

Hasil identifikasi dan diagnosis dibuat oleh AI dan dapat keliru. Jangan mengonsumsi tanaman, memakainya sebagai obat,
atau menggunakan pestisida hanya berdasarkan hasil aplikasi ini; ikuti label resmi produk dan saran ahli.

## 7. Perubahan kebijakan

Perubahan akan diumumkan di halaman ini dengan tanggal berlaku yang baru.

## 8. Kontak

**[NAMA PENGEMBANG]** · **[EMAIL DUKUNGAN]**

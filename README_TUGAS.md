# Dinduy Splice - tugas lu

## 1. Icon (satu-satunya yang wajib lu urus)
Taruh SATU file di repo:

    icon/foreground.png

- PNG transparan, persegi (1:1), ukuran bebas, ideal 1024x1024.
- Logo taruh di tengah, sekitar 60% dari kanvas (sisanya kosong) supaya tidak terpotong bentuk icon HP.
- Nama file harus persis `foreground.png` (huruf kecil).
- Workflow otomatis resize ke 432x432 dan masukin ke res/. Lu tidak perlu buat mipmap apa pun.
- Warna latar icon: ubah di `app/src/main/res/values/colors.xml` (`ic_launcher_background`), default #1C1B20.
- Belum ada file = pakai placeholder bentuk huruf D.

## 2. Opsional: animasi Lottie halaman kosong
Taruh file `.json` Lottie di `app/src/main/assets/lottie/empty.json`. Muncul di Home saat belum ada proyek. Tidak ada = tidak tampil apa-apa.

## 3. Alur
1. Upload zip, unzip.yml unzip ke root repo.
2. `.github/workflows/build.yml` harus ada di repo. Kalau unzip.yml lu pakai GITHUB_TOKEN biasa, GitHub menolak push file workflow dari token itu. Upload `build.yml` manual sekali lewat web GitHub (folder .github/workflows).
3. Push -> Actions jalan -> APK muncul di tab Releases (tag `latest-apk`) dan di Artifacts.
4. Kalau build merah: buka run-nya, download artifact `build-log`, kirim isinya ke gua.

Keystore (`app/dinduy.jks`) ikut di repo supaya APK baru bisa menimpa yang lama tanpa uninstall. Aman karena app opensource.

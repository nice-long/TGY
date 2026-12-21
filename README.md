# TGY Player (v1.0.0)

App Android xem/nghe video YouTube hỗ trợ:
- Dán link YouTube (hoặc chia sẻ trực tiếp từ app YouTube sang TGY)
- Phát nền khi tắt màn hình / chuyển app (`PlaybackService`)
- Cửa sổ nổi / Pop-up (`Picture-in-Picture`)
- Thanh kéo tốc độ `0.50x – 2.00x` + nút bật/tắt **tăng cao độ theo tốc độ** (`sped-up`)

## Cách build file APK bằng GitHub Actions (trên điện thoại)
1. Giải nén file `TGY-v1.zip`.
2. Tạo 1 repository mới trên GitHub (ví dụ: `TGY`).
3. Upload toàn bộ file/thư mục bên trong (nhớ giữ cả thư mục ẩn `.github/workflows/build-apk.yml`!).
4. Vào tab **Actions** trên repo GitHub → đợi workflow **Build TGY APK** chạy xong (khoảng 2–4 phút).
5. Bấm vào lần chạy xanh ✓ → mục **Artifacts** → tải **TGY-debug-apk** → giải nén ra `app-debug.apk` và cài lên máy!

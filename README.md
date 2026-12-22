# TGY Energy Player (v2.4.0 — Nâng cấp trải nghiệm & Đề xuất vô hạn)

Cập nhật nền móng điều hướng, chống trùng lặp và sửa lỗi build từ `v2.1.0`:

- **Sửa lỗi build & nền:**
  - Sửa lỗi dấu ngoặc kép chưa escape quanh `$input` trong `MainActivity.kt` (gây fail compile).
  - Hủy `Job` cũ (`homeLoadJob`, `extractJob`, `suggestionJob`) để tránh ghi đè UI hoặc bật dropdown gợi ý trễ.
  - Lưu kèm `durationSec` trong Lịch sử / Đã thích / Đã lưu / Đã tải.
  - Bóc đúng URL YouTube từ văn bản chia sẻ (`Intent.ACTION_SEND`) và bổ sung `setIntent(intent)` trong `onNewIntent`.
  - Hỗ trợ `enableEdgeToEdge()` (`androidx.activity:activity:1.9.3`) + `WindowInsetsCompat` (`systemBars`, `displayCutout`, `ime`) chuẩn `targetSdk 35`.
  - Giữ hàng đợi `pendingMediaItem` nếu luồng video trích xuất xong trước khi `MediaController` kịp gắn.
- **Chống trùng lặp Tầng 1 + Tầng 3 (`YouTubeUrlUtils.kt` & `LocalLibrary.kt`):**
  - Chuẩn hóa mã 11 ký tự Video ID cho `watch?v=`, `youtu.be/`, `/shorts/`, `/live/`, `/embed/`, `/v/`, `/e/`.
  - Tự gộp bản trùng cũ trong `SharedPreferences` khi đọc danh sách.
  - **Ẩn video đã xem / skip sớm (< 15 giây) trong vòng 24 giờ** trên Đề xuất Trang chủ và Video liên quan; giữ nguyên kết quả Tìm kiếm & Thư viện (chỉ lọc trùng ID).
  - Khi bấm Làm mới Đề xuất, xoay vòng đẩy video chưa hiện trong phiên lên đầu.
- **Điều hướng hoàn chỉnh:**
  - Ngăn xếp `backStack` (tối đa 25 bước) dùng chung cho nút `<` trên header/top-bar và nút/cử chỉ Back Android, lưu kèm cache danh sách & vị trí cuộn.
  - Quay lại từ Video B về Video A sẽ **tự phát lại Video A ngay**.
  - **Nút Home:** Đang ở tab khác thì quay về Trang chủ giữ nguyên cuộn; đang ở Trang chủ thì **lần 1 cuộn về đầu, lần 2 mới Refresh**; nhấn giữ Home hoặc bấm **nút Làm mới góc phải** sẽ Refresh ngay.
  - **Chữ X thanh tìm kiếm:** Xóa chữ, hủy gợi ý đang chạy, giữ bàn phím mở để gõ từ mới ngay.

- **Icon & logo mới (`v2.2.1`):**
  - Chuyển đổi ảnh gốc sang bộ PNG chuẩn đầy đủ 5 mức mật độ (`mdpi` → `xxxhdpi`) cho `ic_launcher`, `ic_launcher_round`, và `ic_launcher_foreground` (căn khung safe-zone `adaptive-icon` 65% để không cắt mất sừng/mặt nhân vật và chữ `TGY ENERGY`).
  - Logo tròn header trong app dùng `drawable-nodpi/logo_tgy_header.png` sắc nét, lấp đầy viền hồng neon.
  - Gỡ bỏ `drawable/ic_launcher_fg.xml` mặc định cũ.

- **Đợt 2 — Công cụ phát nâng cao (`v2.3.0`):**
  - **Lặp (Repeat):** chuyển nhanh `Tắt` / `1 bài` / `Tất cả` (`Player.REPEAT_MODE_*`).
  - **Lặp đoạn A–B:** đặt mốc `A`, mốc `B`, nút `Xóa A–B` (tự tua về `A` khi chạm `B`, tự xóa khi đổi video).
  - **Phụ đề (CC):** lấy từ `StreamInfo.getSubtitles()`, **mặc định tắt**, bấm `CC` để chọn ngôn ngữ.
  - **Chương video (Chapters):** lấy từ `StreamInfo.getStreamSegments()`, hiện dải chip cuộn ngang (tự ẩn khi video không có chương), bấm để tua thẳng.
  - **Chế độ Chỉ âm thanh (`Chỉ nhạc`):** tắt track video (`TRACK_TYPE_VIDEO`) trực tiếp trên cùng luồng, không cần tải lại stream.
  - **Hẹn giờ tắt (`Sleep Timer`):** `15 / 30 / 45 / 60 phút` / `Hết video này` / `Tắt hẹn giờ`, đếm ngược ngay trên nút và dừng hẳn khi hết giờ.

- **Nâng cấp `v2.4.0`:**
  - **Thư viện phân nhóm ngày tháng** (`Hôm nay`, `Hôm qua`, `dd/MM/yyyy`, `Trước đó`) kèm giờ xem ở tab Lịch sử.
  - **Nút `<` màn phát** luôn quay về Trang chủ mà **không dừng/reload** video đang nghe.
  - **Thoát ứng dụng tự phát nền** (không tự bật Pop-up PiP; nút `Pop-up` vẫn mở tay được).
  - **Gom `Độ phân giải`, `Lặp`, `Phụ đề (CC)`, `Chỉ nhạc`, `Hẹn giờ tắt` vào 1 nút `Cài đặt video`**, giữ nguyên dải `Đặt A / Đặt B` gọn bên ngoài.
  - **Hiệu ứng chuyển cảnh mượt (~0.55s)** chạy song song lúc trích xuất link video.
  - **Double-tap tua 10 giây** bên trái (`« -10s`) / phải (`+10s »`) có cộng dồn.
  - **Đề xuất & Trang chủ vô hạn** (tự tải thêm + fallback khi hết video liên quan).
  - **Tự động phát video tiếp theo** khi hết video (trừ khi bật Hẹn giờ hết bài hoặc Lặp 1 bài).

- **Nâng cấp `v2.5.0` — Con AI gợi ý cục bộ (thuần Kotlin, siêu nhẹ):**
  - Tự học hành vi xem, `Like`, `Lưu`, và `Bỏ qua sớm (<15s)`.
  - Học **từ khóa bắc cầu** từ danh sách liên quan để đề xuất video **khác từ khóa chính** nhưng vẫn đúng gu.
  - Thêm mục **⚙️ Cài đặt video → Gợi ý AI & Prompt gu**:
    - **Prompt gu cá nhân:** nhập tự nhiên kiểu `"Ưu tiên dark trap, remix chill; né ballad, quá ồn"`.
    - **Độ mở rộng gu:** `Bám sát` / `Cân bằng` / `Khám phá rộng`.
    - **Xóa trí nhớ gợi ý** để reset lại gu từ đầu.

- **Bản vá `v2.5.1`:** Sửa lỗi cú pháp Kotlin khi build (`MainActivity.kt` dòng `setMessage` thiếu escape dấu ngoặc kép và `RecommendationEngine.kt` thiếu escape regex `\\p{L}`, `\\p{N}`, `\\s`).

- **Nâng cấp `v2.6.0` (Origin Player + Fix nút `<` + Live):**
  - Đổi `applicationId` sang `com.luna.music` (giữ `namespace = "com.tgy.player"`) để Origin Player trên Vivo OriginOS nhận diện TGY qua mục `Qi Shui Yin Yue`.
  - Sửa nút `<` trên Trang chủ (`btnBackHome`) chỉ lùi trong lịch sử Trang chủ/Tìm kiếm (`homeBackStack`), không nhảy ngược về Player; `restoreScreenState` không tải lại (`loadAndPlay`) nếu video đó đang phát.
  - Thêm hỗ trợ **Video Live**: nhận diện `StreamType.LIVE_STREAM`, hiện nhãn đỏ **`LIVE`**, mục **Thiết lập video Live** (Bộ lọc Live + Tự bật Chỉ nhạc khi xem Live), nút **`Về trực tiếp (LIVE)`**, tự tắt auto-next khi xem Live.
  - Xin quyền **`POST_NOTIFICATIONS`** trên Android 13+ và gắn **`artworkUri`** vào `MediaMetadata`.

- **Bản `v2.10.3`:**
  - Thanh video hiện đoạn **trắng** cho phần đã tải; tải trước xa hơn (tối đa ~3 phút).
  - Nút điều khiển **đen viền trắng neon**, thêm vòng xoay khi đang tải.
  - Chạy nền: giữ kết nối trình phát để **tự qua bài tiếp** khi hết video, có thử lại khi lấy link lỗi.

- **Bản `v2.11.0`:**
  - Icon người đăng + nút Theo dõi / Hủy theo dõi ở màn phát; mục Đang theo dõi có dải icon kênh.
  - Khóa ký cố định qua secret `TGY_KEYSTORE_B64` để cài đè, giữ liên kết tài khoản.

- **Bản `v2.12.0`:**
  - Nút toàn màn hình trên thanh video.
  - Đè mép phải để x2, thả ra về tốc độ cũ.
  - Vuốt dọc nửa trái chỉnh độ sáng, nửa phải chỉnh âm lượng.

- **Bản `v2.13.0` (nhẹ RAM khi chơi game):**
  - Chạy nền không giải mã hình, xả bộ nhớ ảnh; giảm bộ đệm còn ~1 phút / tối đa 32MB.
  - Ảnh thu nhỏ, dùng chung bộ nhớ 12MB.
  - Không hiện thông báo đè lên app khác; thông báo trong app đen viền trắng neon.

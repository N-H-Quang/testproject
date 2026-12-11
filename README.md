# Truyện Ru Ngủ 🌙

App Android nghe truyện, sách nói trước khi ngủ.

## Tính năng
- **Truyện chữ → giọng đọc tiếng Việt**: nhập tệp `.txt` / `.epub`, máy đọc to bằng TTS (Google), nhớ vị trí đang nghe, chỉnh tốc độ đọc, tua theo đoạn.
- **Sách nói từ file trên máy**: chọn nhiều tệp mp3/m4a, app tự xếp thành các phần theo tên (Chương 2 trước Chương 10).
- **Khám phá LibriVox**: tìm và nghe trực tuyến hàng nghìn sách nói miễn phí, bản quyền công cộng (chủ yếu tiếng Anh: Andersen, Grimm, Aesop, Sherlock Holmes…).
- **Hẹn giờ ngủ**: 10–120 phút hoặc "hết chương"; âm lượng nhỏ dần trong 1 phút cuối rồi tự dừng.
- Phát nền, tắt màn hình vẫn nghe, điều khiển từ màn hình khoá / tai nghe; giao diện tối dịu mắt.
- Tự lưu tiến độ từng cuốn để lần sau nghe tiếp.

## Build APK

### Cách 1 – Android Studio
1. Mở thư mục `TruyenRuNgu` bằng Android Studio (Koala trở lên).
2. Chờ Gradle sync xong → **Build › Build APK(s)**, hoặc cắm điện thoại và bấm ▶ Run.

### Cách 2 – Dòng lệnh (cần JDK 17 + Android SDK)
```bash
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

### Cách 3 – GitHub Actions (không cần cài gì)
Đẩy thư mục này lên một repo GitHub. Workflow `.github/workflows/build.yml` tự build;
vào tab **Actions** › lần chạy mới nhất › tải artifact `TruyenRuNgu-apk`.

> Bản release đang ký bằng key debug để cài thử ngay. Muốn đưa lên Play Store thì tạo keystore riêng.

## Giọng đọc tiếng Việt
Nếu app báo thiếu giọng: **Cài đặt › Hệ thống › Ngôn ngữ › Chuyển văn bản thành giọng nói**
→ chọn **Google** → bánh răng → **Cài đặt dữ liệu giọng nói** → tải **Tiếng Việt**.

## Cấu trúc mã
| File | Vai trò |
|---|---|
| `Data.kt` | Lưu thư viện, tiến độ; hẹn giờ ngủ (`SleepTimer`) |
| `Sources.kt` | API LibriVox, nhập TXT/EPUB, tạo sách nói từ file máy |
| `PlaybackService.kt` | Phát sách nói nền (Media3 ExoPlayer + MediaSession) |
| `ReaderService.kt` | Đọc truyện chữ bằng TextToSpeech ở nền |
| `Ui.kt`, `MainActivity.kt` | Giao diện Jetpack Compose |

## Gợi ý mở rộng
- Thêm nguồn khác (Internet Archive, RSS podcast truyện) trong `Sources.kt` theo mẫu `LibriVox`.
- Thêm âm thanh nền (mưa, sóng biển) phát song song.

# AutoSmart Clicker

Ứng dụng tự động click và swipe thông minh cho Android, phát hiện ảnh điều kiện để thực hiện các thao tác tự động.

## Tính năng

- Chụp màn hình liên tục và so sánh ảnh điều kiện bằng OpenCV
- **Click thông minh**: click tại vị trí cố định hoặc tại vị trí ảnh điều kiện phát hiện được
- **Random offset cho click**: thêm độ ngẫu nhiên cho vị trí click (±px tùy chỉnh)
- **Swipe 4 kiểu**: Linear, Curve, Zigzag, Bounce
- **Swipe ON_DETECTED_CONDITION**: swipe đến vị trí ảnh điều kiện phát hiện được
- Hỗ trợ nhiều điều kiện: ảnh, motion, timer, counter, broadcast
- Gesture tracks song song (tối đa 4 tracks)

## Tải về

Xem [Releases](../../releases/latest) để tải APK mới nhất.

## Cài đặt

1. Tải file `smartautoclicker-fDroid-release.apk` từ Releases
2. Trên Android: **Cài đặt → Bảo mật → Cho phép cài từ nguồn không rõ**
3. Mở file APK vừa tải → Cài đặt

## Yêu cầu

- Android 8.0 (API 26) trở lên
- Quyền Accessibility Service
- Quyền chụp màn hình (Media Projection)

## Build từ source

```bash
git clone https://github.com/haidepzai269/AutoSmart-Clicker.git
cd AutoSmart-Clicker
./gradlew assembleFDroidDebug
```

## License

GNU General Public License v3.0

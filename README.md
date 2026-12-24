# Lướt Bằng Mắt

App Android (8.0 trở lên) lướt và điều khiển điện thoại bằng ánh mắt và khuôn mặt.
Hình ảnh camera được xử lý trên máy, không lưu và không gửi đi. App không xin quyền đọc nội dung màn hình.
Lưu ý: thư viện MediaPipe của Google có thể tự thêm quyền Internet để gửi số liệu sử dụng ẩn danh.

## Build APK
- **GitHub:** đẩy mã nguồn lên một kho, chờ mục Actions chạy xong, tải `LuotBangMat.apk` ở mục Releases.
- **Android Studio:** mở thư mục này, chọn Build > Build APK(s).

Lần build đầu tự tải mô hình Face Landmarker của Google.

## Chỉnh cử chỉ
Mọi ngưỡng và thời gian nằm trong `GestureEngine.kt`, có kiểm thử ở `GestureEngineTest.kt`.

# STRINOVA Stats Widget Public v2.0.2

Bản public dành cho cộng đồng Strinova. APK không khóa vào UID của người tạo project: mỗi người cài ứng dụng, nhập UID trong game của chính mình và nhận dữ liệu từ hồ sơ Statnova tương ứng.

## Tính năng

- Có app icon và màn hình thiết lập riêng.
- Nhập UID Strinova (4–15 chữ số); API Profile và Summary được tạo động theo UID đã nhập, không có UID người chơi mẫu được hard-code.
- Một thiết bị sử dụng một UID đang được chọn cho tất cả widget trên thiết bị đó. Người khác có thể cài cùng APK trên thiết bị riêng và nhập UID riêng.
- Khởi tạo anonymous session qua trang Statnova trong WebView nội bộ; dùng cookie `sn_s` do Statnova cấp cho API Profile và Summary. Không nhúng token/cookie cá nhân vào APK.
- Không yêu cầu mật khẩu Statnova/Discord. Nếu Cloudflare/Turnstile yêu cầu thao tác xác minh, ứng dụng hiện trang để người dùng hoàn tất; không giả lập hoặc vượt Turnstile.
- Tên người chơi, cấp, TOP và rank badge được lấy từ hồ sơ Statnova của UID đã chọn. ELO không hiển thị để tránh dùng nhầm `grade_score`.
- Main-character artwork được lấy riêng từ hero image trong hồ sơ Statnova, không dùng ảnh nhân vật cố định.
- Background mặc định là `home-map.webp` do người dùng cung cấp. Nửa trái có gradient alpha để wallpaper điện thoại xuyên qua; phía phải giữ ảnh rõ hơn.
- Nút upload nhỏ trên widget mở trình chọn ảnh của Android. Ảnh riêng được lưu cục bộ trên thiết bị; không tải lên máy chủ. Nếu chưa chọn ảnh riêng hoặc khôi phục mặc định, app dùng Home-map.
- Thanh thống kê soft-glass lấy màu chủ đạo từ hình nền hệ thống Android, pha tối để nội dung dễ đọc.
- Icon refresh và upload dùng opacity 20%, không có capsule/nền/nhãn.
- Hai layout lớn và compact; tự đổi theo kích thước widget. Có Win Rate, K/D, ADR và số trận.
- Cache dữ liệu khi mất mạng; WorkManager yêu cầu làm mới định kỳ mỗi 30 phút. Android có thể trì hoãn tác vụ nền theo chính sách pin của từng thiết bị.
- Hỗ trợ Android API 26 trở lên; không phụ thuộc Xiaomi/HyperOS. Launcher icon hỗ trợ adaptive icon.
- Font Saira dùng Android Downloadable Fonts provider; nếu thiết bị không có Google Fonts provider thì hệ thống có thể dùng font thay thế.

## Cách cài đặt và sử dụng

1. Cài APK từ GitHub Actions Artifact.
2. Mở ứng dụng **STRINOVA Stats**.
3. Nhập UID Strinova của bạn và nhấn **Lưu UID và kết nối**.
4. Chờ Statnova tạo session. Nếu hiện yêu cầu xác minh Cloudflare, hoàn tất trong màn hình ứng dụng rồi nhấn kiểm tra lại.
5. Thêm widget STRINOVA Stats vào màn hình chính.
6. Chạm icon upload trên widget để chọn ảnh nền riêng; nếu không chọn, Home-map mặc định được sử dụng.
7. Chạm icon refresh để cập nhật dữ liệu thủ công.

## Tài nguyên hình ảnh

- `home_map_original.webp`: bản gốc của Home-map do người dùng cung cấp, giữ nguyên byte.
- `widget_bg.webp`: bản Home-map đã tạo gradient alpha bên trái, dùng làm background mặc định.
- `ic_upload_action.png`: icon upload do người dùng cung cấp, hiển thị ở opacity 20%.
- `ic_refresh_action.png`: icon refresh, hiển thị ở opacity 20%.
- `mipmap-*` và `mipmap-anydpi-v26`: app icon do người dùng cung cấp, gồm icon adaptive cho launcher hỗ trợ.
- Main character và rank badge: tải độc lập theo URL được phát hiện trong hồ sơ Statnova của UID hiện tại.

## GitHub Actions

Workflow: `.github/workflows/build-apk.yml`

- JDK 17
- Gradle 8.9
- Build: `clean assembleDebug`
- Artifact: `Strinova-Stats-Public-v2.0.2-APK`
- Dùng stable debug keystore cache key hiện có của repository để các bản build tiếp theo giữ cùng chữ ký khi cache được giữ nguyên.

## Giới hạn phát hành

- APK GitHub Actions là debug-signed sideload build, chưa phải bản release-signed dành cho Google Play.
- Một thiết bị lưu một UID người chơi đang chọn; nhiều người dùng trên các thiết bị khác nhau có thể sử dụng cùng APK với UID riêng.
- Khả năng tự khởi tạo session phụ thuộc vào Statnova/Cloudflare. Nếu Turnstile yêu cầu tương tác, người dùng phải hoàn tất xác minh trên màn hình trong ứng dụng.
- Không đưa cookie/session, token Turnstile hoặc thông tin đăng nhập cá nhân vào mã nguồn/repository.


## Widget-only edition note

This package installs a native Android home-screen widget. It does not register a MAIN/LAUNCHER activity, so it will not add a normal app shortcut to the launcher. The internal setup/configuration Activity remains available from the widget configuration flow and its controls. Add the widget from the device launcher’s Widgets picker.


## Widget-only packaging correction (2.0.2)

The public edition remains a native Android home-screen widget, following the prior Chika widget model. The internal MainActivity is retained only for widget setup/configuration and user actions; its MAIN/LAUNCHER intent filter is removed, so no normal app-drawer launcher shortcut is created. Add the widget through the launcher Widgets picker. The APK is only the Android installation package that carries the widget.


## v2.0.2 – Fix ảnh nhân vật
- Không còn phụ thuộc selector `[data-hero-art]` không ổn định.
- Tự dò ảnh profile theo đường dẫn `/game/art/*.webp`, ưu tiên ảnh hiển thị lớn nhất; có hỗ trợ trường hợp ảnh được đặt bằng CSS background.
- Rank badge tiếp tục được dò riêng từ `/game/badge/*.webp`.

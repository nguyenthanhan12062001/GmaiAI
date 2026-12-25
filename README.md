# MailAI

![Platform](https://img.shields.io/badge/Platform-Android%20(API%2024--37)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Architecture](https://img.shields.io/badge/Modules-18%20Clean%20Feature--API%2FImpl-0F172A)
![Channel](https://img.shields.io/badge/Version-1.0.0--beta.1-F59E0B)
![License](https://img.shields.io/badge/License-Non--Commercial-DC2626)

Ứng dụng **Gmail Client đa tài khoản tích hợp Trợ lý AI** dành cho Android, xây dựng theo kiến trúc **18 module** (`:feature:<name>:{api,impl}`), **local-first**, **unidirectional data flow (MVI / StateFlow)** và giao diện tối **Material Design 3** thích ứng (Compact / Medium / Expanded).

> **Application ID:** `com.nexo.mailai` · **Phiên bản hiện tại:** `1.0.0-beta.1` (code `1`, kênh `beta` — mục tiêu stable `1.0.0`)

---

## Tính năng chính

### Gmail Client & Bảo mật hộp thư
- **Đa tài khoản Gmail OAuth2:** Đăng nhập qua Google Authorization Client với phạm vi `openid`, `email`, `profile`, `gmail.modify`.
- **Chế độ Khách (Guest mode) vào thẳng app:** Không bắt buộc đăng nhập khi mở lần đầu — có thể dùng ngay Trợ lý AI, Web Search, Memory, Todo và Nhắc việc; khi đăng nhập Google, toàn bộ dữ liệu khách được chuyển sang tài khoản Gmail thật.
- **Offline-first & Outbox:** Lưu cache email theo tài khoản trên **Room v9** (27 entities, 22 DAOs), hỗ trợ hàng đợi gửi offline (Outbox), đồng bộ nền với **WorkManager** và quy tắc lọc cục bộ (`MARK_IMPORTANT`, `TRASH`, tự động lưu tệp đính kèm).
- **Trình đọc & soạn thư an toàn:** WebView sandboxed, kiểm tra phishing (G1), Smart Cards — thêm lịch, sao chép OTP, nhắc hóa đơn (G2), kiểm tra trước khi gửi (G3), AI Smart Reply Chips (G4), nhắc nhẹ (G6), dịch trực tiếp trong thread (G8), đính kèm ảnh/tài liệu qua Photo/Document Picker.

### Trợ lý AI đa nhà cung cấp & Kiểm soát suy luận
- **Gemini qua Firebase AI Logic + App Check:** Hỗ trợ chọn model (`gemini-4-hydrogen`, `gemini-helium`, `gemini-3.5-flash-lite`, `gemini-auto`) và **tùy chọn mức độ suy luận** (`GeminiThinkingMode`: `AUTO`, `MINIMAL`, `LOW`, `MEDIUM`, `HIGH`), tự động hiển thị luồng suy nghĩ (`includeThoughts`) và bảo toàn an toàn khi failover chéo model (`thought_signature` rewrite).
- **Tùy chọn nhà cung cấp bổ sung:** Hỗ trợ Kilo Free Gateway tùy chọn bên cạnh Gemini.
- **Thực thi đa bước bền vững:** `RunManager` quản lý streaming theo từng hội thoại (`liveMessageId`), phục hồi khi phản hồi bị cắt (`TurnResponseRecovery`), checklist `TodoStore`, chống ghi trùng (`RecoveryLedger`), và hẹn giờ nhắc việc tuân thủ Google Play (`AlarmManager.setAndAllowWhileIdle`).

### Inbox AI Hub (5 công cụ)
1. **Inbox Zero 60s Swipe Deck:** Vuốt nhanh để phân loại chuỗi email theo gợi ý AI.
2. **AI Mail Playbooks:** Tạo và chạy ngay quy tắc xử lý email từ ngôn ngữ tự nhiên.
3. **Contact & Project Radar:** Tổng hợp dòng thời gian liên hệ và dự án.
4. **Gemini Vision Scanner:** Quét ảnh tài liệu/hóa đơn bằng `CAMERA` (xin quyền runtime) hoặc Photo Picker.
5. **Subscription Cleaner:** Gom nhóm bản tin theo header, hỗ trợ hủy đăng ký 1 chạm (RFC 8058) và dọn dẹp hàng loạt.

---

## Kiến trúc 18 Module

Dự án tuân thủ nghiêm ngặt **Feature-first + API/Impl separation** (`:feature:<A>:impl` không bao giờ import `:feature:<B>:impl`, chỉ giao tiếp qua `:api` hoặc `:core:*`).

| Module | Vai trò |
|---|---|
| `:app` | Entry point (`MailAiApplication`, `AppCheckInitializer`, `MainActivity`), Hilt root, shell điều hướng thích ứng (`NavigationBar` / `NavigationRail` + List-Detail), `MailSyncWorker`, `ReminderReceiver`, widget |
| `:core:common` | Kotlin thuần: `AppDispatchers`, `AppError`, `SecretRedactor`, `EmailTextSanitizer`, `UntrustedTagWrapper`, `MailSafetyRules`, helper xử lý lỗi AI |
| `:core:model` | Kotlin thuần: immutable models (`MailMessage`, `AppPreferences`, `GeminiThinkingMode`, `ChatMessage`, `AiGmailFeatureModels`, ...) |
| `:core:designsystem` | Material 3 dark-first theme (`MailAiTheme`), bộ font `.ttf` đóng gói (Plus Jakarta Sans, Inter, JetBrains Mono), model picker UI |
| `:core:database` | Room v9 (`MailAiDatabase` + migrations `1→9`), `UserPreferencesDataSource` (DataStore), `WebSearchKeyStore`, DI module |
| `:core:network` | `GmailApiService` (Retrofit v1), `GmailMimeCodec`, `NetworkResilience`, hợp đồng `WaitReplyScheduler` |
| `:feature:auth:{api,impl}` | Google OAuth2 đa tài khoản, di chuyển dữ liệu khách sang tài khoản thật, `SignInScreen`, `AccountSwitcherDialog` |
| `:feature:inbox:{api,impl}` | Cache danh sách thư theo tài khoản, lọc thư mục & quy tắc cục bộ, toàn bộ **Inbox AI Hub** |
| `:feature:thread:{api,impl}` | Chi tiết chuỗi thư, sandboxed WebView, đính kèm, Smart Cards, Phishing Banner, Smart Reply, dịch inline |
| `:feature:compose:{api,impl}` | Soạn/trả lời/chuyển tiếp, AI Co-Writer, kiểm tra trước khi gửi, Outbox offline |
| `:feature:assistant:{api,impl}` | `GeminiAiLogicProvider`, `GeminiHelpers`, `RunManager`, tool calling 3 tầng, `ComposerContextSheet` (`CAMERA`), failover & sanitization |
| `:feature:settings:{api,impl}` | Settings Accordion, chọn model & mức độ suy luận Gemini, tìm kiếm cài đặt, quy tắc/mẫu thư, Memory, Web Search, thống kê sử dụng, About |

Chi tiết hợp đồng và luồng dữ liệu xem tại [`docs/CODEBASE_MAP.md`](docs/CODEBASE_MAP.md).

---

## Công nghệ & Phiên bản

Tất cả phiên bản được quản lý tập trung tại [`gradle/libs.versions.toml`](gradle/libs.versions.toml):

| Thành phần | Phiên bản |
|---|---|
| Android Gradle Plugin (AGP) | `9.1.1` |
| Kotlin / KSP | `2.4.21` / `2.3.14` |
| SDK (`min` / `compile` / `target`) | `24` / `37` / `37` |
| Jetpack Compose BOM | `2026.06.01` |
| Hilt | `2.61` |
| Room | `2.7.0` |
| DataStore Preferences | `1.1.7` |
| Navigation Compose | `2.8.9` |
| WorkManager | `2.10.1` |
| Retrofit / OkHttp | `2.12.0` / `4.10.0` |
| Moshi / `kotlinx-serialization-json` | `1.15.2` / `1.8.1` |
| Coil Compose | `2.7.0` |
| CameraX | `1.5.0` |
| Firebase BOM | `35.1.0` |
| Play Services Auth / Credentials | `21.3.0` / `1.5.0` |

---

## Bắt đầu nhanh

### 1. Yêu cầu môi trường
- **JDK 17** (khớp với cấu hình GitHub Actions CI).
- **Android SDK** với `compileSdk 37` và biến môi trường `ANDROID_SDK_ROOT` (không commit `local.properties`).
- **Tài khoản Firebase & Google Cloud** nếu muốn chạy thật Firebase AI Logic và Gmail OAuth2.

### 2. Cấu hình dịch vụ
- Làm theo hướng dẫn chi tiết từng bước (Firebase AI Logic, App Check, Gmail API OAuth2, GitHub Secrets) trong:
  - [`huongdan.md`](huongdan.md) — Hướng dẫn cấu hình đầy đủ bằng tiếng Việt.
  - [`docs/GOOGLE_CLOUD_SETUP.md`](docs/GOOGLE_CLOUD_SETUP.md) — Ghi chú cấu hình Google Cloud.
- Biến môi trường cục bộ dùng qua `.env` (tạo từ `.env.example`), được đọc bởi Secrets Gradle Plugin. **Không commit** `.env`, `*.jks`, `*.keystore` hay `debug.keystore.base64`.

### 3. Build & kiểm thử cục bộ

```bash
# Kiểm tra version.json và changelog
./gradlew validateAppVersion

# Chạy unit test cốt lõi (khớp với CI)
./gradlew :core:common:test :core:network:testDebugUnitTest :feature:assistant:impl:testDebugUnitTest

# Biên dịch APK debug
./gradlew :app:assembleDebug
```

---

## Quản lý phiên bản & GitHub CI/CD

### Nguồn phiên bản duy nhất
- [`version.json`](version.json) là nguồn duy nhất cho `activeChannel`, `versionName`, `versionCode` và lịch sử phát hành.
- `app/build.gradle.kts` tự động đọc `versionCode`, `versionName` và `BUILD_CHANNEL` từ `version.json`.
- Phiên bản workflow CI/CD được quản lý độc lập tại [`workflow-manifest.json`](workflow-manifest.json).

### Workflows (`.github/workflows/`)
| Workflow | Kích hoạt | Secret cần thiết | Mô tả |
|---|---|---|---|
| `validate.yml` | Gọi từ CI/Release | Không | Kiểm tra tính hợp lệ của `version.json` và workflow |
| `ci.yml` | Push / PR vào `main` | Không | Validate, chạy unit test (`:core:common`, `:core:network`), build debug APK |
| `build-android.yml` | Reusable workflow | Tùy `build_type` | Build debug hoặc release APK/AAB |
| `release-beta.yml` | `workflow_dispatch` | 4 Release Secrets | Phát hành GitHub Prerelease (`beta`) |
| `release-stable.yml` | `workflow_dispatch` (nhập `RELEASE`) | 4 Release Secrets | Phát hành GitHub Latest Release (`stable`) |

### GitHub Secrets cho bản phát hành Release
Ký số release trên CI sử dụng `gradle/ci-signing.init.gradle.kts` (không sửa `signingConfigs` trong `app/build.gradle.kts`) và cần 4 secret sau:
1. `RELEASE_KEYSTORE_BASE64` — Nội dung file keystore release được mã hóa Base64.
2. `RELEASE_STORE_PASSWORD` — Mật khẩu keystore.
3. `RELEASE_KEY_PASSWORD` — Mật khẩu private key.
4. `RELEASE_KEY_ALIAS` — Alias của khóa ký.

### Công cụ quản trị (`scripts/`)
- `scripts/validate_workflows.py` — Kiểm tra cấu trúc và manifest của GitHub Workflows.
- `scripts/write_provenance.py` — Ghi thông tin nguồn gốc bản build.
- `scripts/rollback_workflow.sh` — Quay lui bộ workflow về tag cũ (ví dụ: `bash scripts/rollback_workflow.sh wf-v1.0.0 --commit`).

---

## Tài liệu tham chiếu

| Tài liệu | Nội dung |
|---|---|
| [`huongdan.md`](huongdan.md) | Hướng dẫn cấu hình Firebase AI Logic, App Check, Gmail OAuth2, GitHub Secrets |
| [`docs/CODEBASE_MAP.md`](docs/CODEBASE_MAP.md) | Bản đồ kiến trúc 18 module, luồng khởi động và trạng thái xác minh |
| [`docs/GOOGLE_CLOUD_SETUP.md`](docs/GOOGLE_CLOUD_SETUP.md) | Chi tiết thiết lập Google Cloud Console |
| [`CHANGELOG_BETA.md`](CHANGELOG_BETA.md) | Lịch sử thay đổi kênh Beta |
| [`CHANGELOG_STABLE.md`](CHANGELOG_STABLE.md) | Lịch sử thay đổi kênh Stable |

---

## Lưu ý bảo mật & Quyền riêng tư
- **Không lưu cứng API key hay secret** trong mã nguồn; các thông tin nhạy cảm được quản lý qua `.env` / GitHub Secrets / Firebase App Check.
- **Tách biệt nội dung email không tin cậy:** Dùng `UntrustedTagWrapper` (delimiter nonce ngẫu nhiên + escape tag) và `SecretRedactor` trước khi đưa nội dung vào luồng AI hoặc log.
- **Quyền tối thiểu (Google Play compliant):** Chọn ảnh/tài liệu qua Photo Picker không cần quyền đọc bộ nhớ rộng; `CAMERA` và `POST_NOTIFICATIONS` chỉ xin tại runtime khi người dùng kích hoạt tính năng tương ứng; hẹn giờ dùng `AlarmManager.setAndAllowWhileIdle` (không dùng `USE_EXACT_ALARM`).

---

## Giấy phép

Dự án này được phát hành theo **Giấy phép sử dụng phi thương mại (Non-Commercial License)** — chỉ cho phép xem, biên dịch, chạy và chỉnh sửa cho mục đích cá nhân, học tập và nghiên cứu. Nghiêm cấm sử dụng hoặc phân phối cho mục đích thương mại khi chưa có chấp thuận bằng văn bản từ chủ sở hữu bản quyền. Xem chi tiết tại [`LICENSE`](LICENSE).


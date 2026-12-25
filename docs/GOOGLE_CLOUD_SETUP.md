# Hướng dẫn cấu hình Google Cloud & GitHub Release cho MailAI

Tài liệu này mô tả cách vận hành thực tế trên Google Cloud / GitHub mà **không** lưu bất kỳ secret hay khóa ký nào trong mã nguồn.

## 1. Cấu hình hiện tại trong AI Studio
- **Package Name:** `com.nexo.mailai`
- **Firebase Project ID:** `gen-lang-client-0545646447` (Number: `580539902535`)
- **OAuth Clients (trong `app/google-services.json`):** Đã có sẵn Android OAuth client (`client_type: 1`, SHA-1 `08:E4:3A:D0:68:89:71:E5:EC:12:4B:BA:4F:51:84:F0:C7:24:36:CF`) và Web OAuth client (`client_type: 3`).
- **OAuth Scopes:** `openid`, `email`, `profile`, `https://www.googleapis.com/auth/gmail.modify` (chỉ chuyển vào Thùng rác, không xóa vĩnh viễn).
- **App Check:** `configureAppCheck(this, intent)` chạy trong `MainActivity.onCreate()` trước `setContent` (Debug dùng `DebugAppCheckProviderFactory` với `.commit()`; Release dùng `recaptcha_site_key` trong `app/src/main/res/values/firebase_applet_config.xml`).

## 2. Chuyển sang dự án Google Cloud cá nhân (khi tự xuất bản)
1. Tạo project mới trên Google Cloud Console, bật **Gmail API** và **Firebase AI Logic**.
2. Cấu hình **OAuth consent screen** (External / Testing), thêm các test user và 4 scopes trên.
3. Tạo **Android OAuth 2.0 Client ID** cho package `com.nexo.mailai` với SHA-1 của cả Debug keystore và Release upload keystore.
4. Tạo **Web OAuth 2.0 Client ID** nếu cần server auth code.
5. Tải `google-services.json` mới thay thế vào `app/google-services.json` và tạo **reCAPTCHA Enterprise key (Android)** gán vào `recaptcha_site_key`.

## 3. GitHub Secrets cho Release Actions
Khai báo đúng 4 Secrets sau trong **Settings → Secrets and variables → Actions**:
- `RELEASE_KEYSTORE_BASE64`: chuỗi Base64 của file keystore release (`.jks`).
- `RELEASE_STORE_PASSWORD`: mật khẩu keystore.
- `RELEASE_KEY_PASSWORD`: mật khẩu key.
- `RELEASE_KEY_ALIAS`: alias của khóa ký (mặc định `upload`).

> Workflow `build-android.yml` áp dụng chúng qua `gradle/ci-signing.init.gradle.kts` mà không sửa `app/build.gradle.kts`.

## 4. Quy trình phát hành & Rollback Workflow
- **Phát hành Beta:** Sửa `version.json` (`activeChannel: "beta"`, tăng `versionCode`), push lên `main`, chạy manual workflow **Release Beta**. Bản Beta luôn gắn `--prerelease --latest=false`.
- **Phát hành Stable:** Sửa `version.json` (`activeChannel: "stable"`, tăng `versionCode`), chạy manual workflow **Release Stable** và nhập `RELEASE`.
- **Pin SHA cho GitHub Actions (khuyến nghị bảo mật):** Tra SHA 40 ký tự thực tế bằng `git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag>` rồi thay `@v4` trong `.github/workflows/*.yml`.
- **Rollback độc lập Workflow:**
  ```bash
  bash scripts/rollback_workflow.sh wf-v1.0.0 --commit
  ```
  Lệnh chỉ khôi phục `.github/workflows/`, `workflow-manifest.json`, `scripts/`, `gradle/ci-signing.init.gradle.kts` — không chạm tới mã nguồn ứng dụng hay tag phát hành.

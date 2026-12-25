# Hướng dẫn cấu hình Firebase AI Logic, Google Cloud Gmail API & GitHub Secrets (MailAI)

> Áp dụng cho dự án **MailAI** với:
> - `applicationId`: `com.nexo.mailai` (`namespace`: `com.example`)
> - Firebase project hiện tại: `gen-lang-client-0545646447` (Project number: `580539902535`)
> - `minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`
> - Không cần `GEMINI_API_KEY` khi dùng Firebase AI Logic (xác thực qua **App Check**).

---

## 1. Cấu hình Firebase AI Logic (Gemini + App Check)

Dự án đã tích hợp sẵn SDK trong `app/build.gradle.kts` (`firebase-ai`, `firebase-appcheck-recaptcha`, `firebase-appcheck-debug`) và khởi tạo App Check trong `AppCheckInitializer.kt` (gọi trước `setContent` tại `MainActivity.onCreate()`).

### Bước 1.1: Tạo hoặc chọn Firebase Project & thêm ứng dụng Android
1. Truy cập [Firebase Console](https://console.firebase.google.com/).
2. Chọn project hiện tại (`gen-lang-client-0545646447`) hoặc tạo project mới (tối ưu nhất là dùng chung project với Google Cloud / Gmail API bên dưới).
3. Vào **Project settings** → **General** → **Your apps** → chọn **Add app** → **Android**.
4. Nhập thông tin:
   - **Android package name:** `com.nexo.mailai` *(bắt buộc khớp chính xác `applicationId`, không dùng `com.example`)*
   - **App nickname:** `MailAI` (tùy chọn)
   - **Debug / Release SHA-1 & SHA-256:** xem cách lấy ở Bước 1.2 bên dưới.
5. Tải file `google-services.json` và đặt tại:
   ```text
   app/google-services.json
   ```

### Bước 1.2: Lấy SHA-1 và SHA-256 của Keystore
- **Debug keystore** (mặc định của AI Studio / máy dev):
  ```bash
  keytool -list -v -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android
  ```
- **Release keystore** (bản phát hành GitHub / Google Play):
  ```bash
  keytool -list -v -keystore <duong-dan-release.jks> -alias <key-alias>
  ```
- Nếu dùng **Google Play App Signing**, lấy thêm **SHA-1 / SHA-256** trong *Play Console → Setup → App integrity → App signing key certificate*.
- Vào **Firebase Console → Project settings → Your apps → MailAI → Add fingerprint**, dán **cả SHA-1 và SHA-256** của:
  - Debug keystore (để chạy dev / emulator)
  - Release keystore (để chạy APK ký bằng GitHub Actions)
  - Play App Signing key (nếu phát hành qua Play Store)

> Sau khi thêm fingerprint mới, nên tải lại `google-services.json` mới nhất thay vào `app/google-services.json`.

### Bước 1.3: Bật Firebase AI Logic
1. Trong Firebase Console → menu trái chọn **AI** → **AI Logic** (hoặc **Build → Firebase AI Logic**).
2. Bấm **Get started**.
3. Chọn **Gemini Developer API** (gói miễn phí — không bắt buộc nâng lên Blaze cho các model chữ/suy luận miễn phí như `gemini-4-hydrogen`, `gemini-3.5-flash-lite`, `gemini-helium` nếu project đã được mở).
4. Kiểm tra Google Cloud Console → **APIs & Services → Enabled APIs** đã bật:
   - `Firebase AI Logic API` (`firebasevertexai.googleapis.com` / `aiplatform` tùy cấu hình)
   - `Firebase App Check API` (`firebaseappcheck.googleapis.com`)

### Bước 1.4: Cấu hình Firebase App Check (Rất quan trọng — tránh lỗi 403)
Dự án dùng hai chế độ:
- **Debug build (`DebugAppCheckProviderFactory`):**
  1. Cài và chạy bản debug trên thiết bị/emulator.
  2. Mở Logcat, lọc tag `DebugAppCheckProvider` hoặc `AppCheckInitializer` để lấy **debug token** (UUID).
  3. Vào **Firebase Console → App Check → Apps → MailAI → dấu 3 chấm → Manage debug tokens** → **Add debug token** → dán UUID đó vào.
  4. *(Tùy chọn cho test tự động)*: Có thể truyền `FIREBASE_APPCHECK_DEBUG_TOKEN` qua intent extra khi mở `MainActivity`.
- **Release build (`RecaptchaAppCheckProviderFactory`):**
  1. Trong **Google Cloud Console → Security → reCAPTCHA Enterprise**, tạo một Android Site Key cho package `com.nexo.mailai` (hoặc dùng site key do Firebase/AI Studio cấp sẵn).
  2. Trong **Firebase Console → App Check → Apps → MailAI**, đăng ký provider **reCAPTCHA Enterprise** (nhập site key tương ứng).
  3. Khai báo key trong `app/src/main/res/values/firebase_applet_config.xml`:
     ```xml
     <?xml version="1.0" encoding="utf-8" standalone="no"?>
     <resources>
         <string name="recaptcha_site_key" translatable="false"><YOUR_RECAPTCHA_ENTERPRISE_SITE_KEY></string>
     </resources>
     ```
  4. **Enforce App Check:** Chỉ bật **Enforce** cho Firebase AI Logic sau khi cả bản debug (debug token) lẫn bản release (reCAPTCHA Enterprise) đã xác nhận request hợp lệ trong biểu đồ App Check.

### Bước 1.5: Kiểm tra model & suy luận trong app
- Vào **Cài đặt → Nhà cung cấp AI → Gemini**:
  - `gemini-4-hydrogen`: Mặc định, hỗ trợ suy luận `LOW` / `MEDIUM` / `HIGH` (không hỗ trợ `MINIMAL`).
  - `gemini-helium`: Mới, hỗ trợ `MINIMAL` / `LOW` / `MEDIUM` / `HIGH`. *(Lưu ý: nếu project Firebase chưa được rollout model này sẽ báo 404 và tự chuyển dự phòng).*
  - `gemini-3.5-flash-lite`: Siêu nhanh, hỗ trợ đầy đủ 4 mức suy luận và làm dự phòng tự động.
  - `gemini-auto`: Tự chọn Flash-Lite cho tác vụ nhanh, Hydrogen cho tác vụ nhiều bước.
- **Lưu ý hiển thị suy nghĩ:** App đã bật `includeThoughts = level != ThinkingLevel.MINIMAL`, nên chọn **Tự động / Thấp / Trung bình / Cao** sẽ hiển thị khối **Đã suy nghĩ…**.

---

## 2. Cấu hình Google Cloud API cho Gmail (OAuth 2.0 Android)

Dự án đăng nhập Gmail bằng `Identity.getAuthorizationClient` (Google Play Services Auth) và xin **4 scope**:
- `openid`
- `email`
- `profile`
- `https://www.googleapis.com/auth/gmail.modify` *(đọc, soạn, gắn nhãn, chuyển thùng rác — không xóa vĩnh viễn)*

### Bước 2.1: Bật Gmail API
1. Mở [Google Cloud Console](https://console.cloud.google.com/).
2. Chọn **đúng project** đang dùng cho Firebase (`gen-lang-client-0545646447`).
3. Vào **APIs & Services → Library**.
4. Tìm **Gmail API** → bấm **Enable**.

### Bước 2.2: Cấu hình OAuth Consent Screen (Google Auth Platform)
1. Vào **Google Auth Platform → Branding / OAuth consent screen**.
2. Chọn **External** (nếu cho tài khoản Gmail cá nhân bất kỳ).
3. Điền:
   - **App name:** `MailAI`
   - **User support email:** email của bạn
   - **Developer contact email:** email của bạn
4. Sang mục **Data Access / Scopes** → **Add or remove scopes**, thêm đủ:
   - `openid`
   - `.../auth/userinfo.email`
   - `.../auth/userinfo.profile`
   - `https://www.googleapis.com/auth/gmail.modify` *(lưu ý: `gmail.modify` là **Restricted scope**; khi còn ở chế độ Testing chỉ cần thêm Test Users là chạy được).*
5. Sang mục **Audience / Test users** → bấm **Add users** → thêm tất cả địa chỉ `@gmail.com` bạn muốn đăng nhập thử nghiệm.
6. *(Khi phát hành công khai cho mọi người)*: Cần hoàn tất **Google OAuth App Verification** + kiểm tra bảo mật **CASA** vì có `gmail.modify`.

### Bước 2.3: Tạo OAuth 2.0 Client ID cho Android (Bắt buộc cho từng keystore!)
1. Vào **Google Auth Platform → Clients** (hoặc **APIs & Services → Credentials**) → **Create Credentials → OAuth client ID**.
2. Chọn **Application type:** `Android`.
3. Nhập:
   - **Name:** `MailAI Android Release` (hoặc `MailAI Android Debug`)
   - **Package name:** `com.nexo.mailai`
   - **SHA-1 certificate fingerprint:** SHA-1 tương ứng (xem Bước 1.2).
4. **Tạo riêng Client ID** cho mỗi keystore bạn chạy app:
   - 1 Client ID cho **Debug keystore**
   - 1 Client ID cho **Release keystore** (GitHub Actions)
   - 1 Client ID cho **Play App Signing key** (nếu lên Google Play)
5. Bấm **Create**. *(Không cần tải JSON hay dán client secret vào mã nguồn Android — Google Play Services tự đối chiếu `packageName + SHA-1`).*

### Bước 2.4: Khắc phục lỗi OAuth thường gặp
| Lỗi / Hiện tượng | Nguyên nhân | Cách sửa |
|---|---|---|
| `DEVELOPER_ERROR` / mã `10` | Package name hoặc SHA-1 của bản APK không khớp bất kỳ Android OAuth Client nào | Kiểm tra `com.nexo.mailai` và SHA-1 của đúng keystore đang ký APK (debug vs release). |
| `Access blocked: app has not completed Google verification` | Tài khoản Gmail chưa nằm trong **Test users** | Thêm email vào **OAuth consent screen → Test users**. |
| `403 insufficientPermissions` / `403 accessNotConfigured` | Chưa bật Gmail API hoặc chưa cấp `gmail.modify` | Bật Gmail API ở Bước 2.1, gỡ tài khoản trong app rồi đăng nhập lại. |
| Không đăng nhập được khi chuyển sang bản tải từ GitHub Release | Chỉ mới tạo OAuth Client cho debug SHA-1, thiếu release SHA-1 | Tạo thêm Android OAuth Client ID với SHA-1 của `RELEASE_KEYSTORE_BASE64`. |

---

## 3. GitHub Secrets cần thiết cho CI/CD

### 3.1: Danh sách Secret hiện tại trong `.github/workflows/`
| Tên Secret | Bắt buộc? | Dùng ở workflow | Ý nghĩa |
|---|---|---|---|
| `RELEASE_KEYSTORE_BASE64` | **Bắt buộc** (khi build release) | `release-beta.yml`, `release-stable.yml` | Nội dung file keystore `.jks` mã hóa Base64 một dòng (`base64 -w 0 release.jks`). |
| `RELEASE_STORE_PASSWORD` | **Bắt buộc** (khi build release) | `release-beta.yml`, `release-stable.yml` | Mật khẩu mở keystore. |
| `RELEASE_KEY_PASSWORD` | **Bắt buộc** (khi build release) | `release-beta.yml`, `release-stable.yml` | Mật khẩu của private key bên trong keystore. |
| `RELEASE_KEY_ALIAS` | **Bắt buộc** (khi build release) | `release-beta.yml`, `release-stable.yml` | Tên alias của key. |

> `ci.yml` (kiểm tra PR / push nhánh `main`, chạy unit test & compile debug APK) **không cần secret nào**.

### 3.2: Có cần thêm Secret cho `google-services.json` trên GitHub không?
- **Hiện tại là KHÔNG bắt buộc** để build chạy được, vì cả `app/google-services.json` và `app/src/main/res/values/firebase_applet_config.xml` đều **không** nằm trong `.gitignore` (đang được commit sẵn trong repo). Các workflow trong `.github/workflows/build-android.yml` hiện cũng chưa đọc secret nào tên `GOOGLE_SERVICES_JSON`.
- **Khi nào nên chuyển sang GitHub Secret?**
  - Nếu repo GitHub là **Public** (hoặc bạn không muốn lưu file cấu hình Firebase trong lịch sử Git), bạn có thể thêm secret `GOOGLE_SERVICES_JSON` (dán nguyên nội dung JSON) và thêm một bước nhỏ trong `.github/workflows/build-android.yml` trước bước `./gradlew`:
    ```yaml
    - name: Write google-services.json from secret
      if: ${{ secrets.GOOGLE_SERVICES_JSON != '' }}
      env:
        GOOGLE_SERVICES_JSON: ${{ secrets.GOOGLE_SERVICES_JSON }}
      run: |
        printf '%s' "${GOOGLE_SERVICES_JSON}" > app/google-services.json
    ```
    *(Lưu ý: nếu muốn dùng cú pháp `if:`, nên khai báo `GOOGLE_SERVICES_JSON` trong `on.workflow_call.secrets` của `build-android.yml` và truyền từ `ci.yml` / `release-beta.yml` / `release-stable.yml`).*
  - Đồng thời, trên thực tế với Firebase Android, `api_key` trong `google-services.json` là public identifier — bảo mật thực sự nằm ở **App Check + SHA-1/SHA-256 restrictions** trong Google Cloud Console (**APIs & Services → Credentials → API key → Android apps restriction**).
- **Nhắc lại quan trọng:** Không cần thêm `GEMINI_API_KEY` vào GitHub Secrets khi dùng Firebase AI Logic.

### 3.3: Checklist tạo Release Keystore cho GitHub
```bash
# 1. Tạo keystore (chỉ làm 1 lần, sao lưu kỹ)
keytool -genkeypair -v -keystore mailai-release.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias mailai

# 2. Lấy SHA-1 & SHA-256 để thêm vào Firebase Console & Google Cloud OAuth Client
keytool -list -v -keystore mailai-release.jks -alias mailai

# 3. Mã hóa Base64 để dán vào secret RELEASE_KEYSTORE_BASE64
base64 -w 0 mailai-release.jks
```
Vào **GitHub Repo → Settings → Secrets and variables → Actions → New repository secret**, nhập đủ 4 secret ở mục 3.1.

---

## 4. Về việc cho người dùng tự nhập API key để dùng Gemini 4 (BYOK)

- **Mặc định hiện tại:** App dùng **Firebase AI Logic (`Firebase.ai`) + App Check**, nên người dùng **không cần** tạo hay nhập API key mà vẫn gọi được `gemini-4-hydrogen`, `gemini-3.5-flash-lite`, `gemini-helium`.
- **Nếu muốn thêm chế độ tự nhập API key (Bring Your Own Key — BYOK):**
  - Về kỹ thuật **hoàn toàn làm được** bằng cách bổ sung 1 provider mới (song song với `Gemini (Firebase AI Logic)` và `Kilo Free`), lưu key cục bộ bằng mã hóa Android Keystore trên máy người dùng (tương tự cơ chế lưu Search API key trong `WebSearchKeyStore`), và gọi thẳng Gemini Developer REST API (`generativelanguage.googleapis.com`).
  - **Ưu điểm:** Người dùng có hạn mức/billing riêng ở Google AI Studio, tự chọn model Gemini mới nhất (hoặc preview chưa mở trên Firebase project), và không phụ thuộc quota chung của app.
  - **Lưu ý / Nhược điểm:**
    - Không thay thế được xác thực Firebase App Check khi build công khai dùng quota chung.
    - Cần tách biệt rõ ràng: **không** ghi API key người dùng vào `google-services.json`, `BuildConfig` hay GitHub Secrets.
    - Chỉ áp dụng cho model thực tế mà Gemini Developer API tài khoản đó được cấp quyền (quota/giá tùy theo gói Free/Paid của key người dùng).

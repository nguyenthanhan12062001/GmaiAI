# MailAI — Kế Hoạch Nâng Cấp Đợt 2 (Gmail Native AI & Chat Upgrades)

> **Trạng thái:** Đã duyệt toàn bộ — đang triển khai. Hoàn thành mục nào sẽ đánh dấu `[x]` ngay tại đây.  
> **Tiếp nối:** `upgrade.md` (đã hoàn tất Cụm 1–4 ở lõi Assistant, Memory, Todo/Reminders, Web Search).  
> **Trọng tâm Đợt 2:** Đưa AI từ màn hình **Chat** nhúng **trực tiếp, chủ động và đúng ngữ cảnh** vào các màn hình Gmail gốc (`ThreadDetailScreen`, `ComposeScreen`, `InboxScreen`, `MailSyncWorker`), đồng thời nâng cấp toàn diện màn hình **Chat** (`AssistantUi.kt`, `ChatDrawerAndParts.kt`, `VoiceAndTtsController.kt`).

---

## 1. Bảng theo dõi tiến độ tổng thể

### A. Gmail Native AI (Đợt 2A–2C)
| Trạng thái | # | Tính năng | Màn hình / Thành phần | Ưu tiên | Cơ chế AI |
|---|---|---|---|---|---|
| [x] | **G1** | **Cảnh báo lừa đảo & rủi ro (Phishing Banner)** | `ThreadDetailScreen` | Cao | Rule tĩnh (`MailSafetyRules`) + `Schema.obj` khi nghi ngờ |
| [x] | **G2** | **Thẻ thông minh (Smart Cards)** hóa đơn, vé bay, đơn hàng, OTP, lịch hẹn | `ThreadDetailScreen` | Cao | `Firebase.ai` + `Schema.obj` (cache Room v7) |
| [x] | **G3** | **Kiểm tra trước khi gửi (Pre-send AI Check)** | `ComposeScreen` | Cao | Rule tĩnh (`MailSafetyRules`) + AI kiểm tra nhanh |
| [x] | **G4** | **Smart Reply Chips** (3 gợi ý trả lời theo ngữ cảnh) | `ThreadDetailScreen` | Cao | `Schema.obj` (3 phương án ngắn, 1 chạm mở nháp) |
| [x] | **G5** | **Bản tin tóm tắt sáng / tối (Daily Briefing)** | `MailSyncWorker` + Notification | TB | Chạy nền qua `WorkManager` → deep-link vào Chat |
| [x] | **G6** | **Theo dõi Follow-up ("Cần trả lời" / "Chờ phản hồi")** | `InboxScreen` + `ThreadDetailScreen` | TB | Rule cục bộ + badge + filter chip + 1 chạm soạn nhắc |
| [x] | **G7** | **Tìm kiếm Gmail bằng ngôn ngữ tự nhiên** | `InboxScreen` search bar | TB | Dịch câu tiếng Việt → cú pháp Gmail query |
| [x] | **G8** | **Dịch nhanh nội tuyến (Inline Translate)** | `ThreadDetailScreen` | Thấp–TB | Heuristic ngôn ngữ + dịch 1 chạm + cache Room v7 |

### B. Nâng cấp màn hình Chat
| Trạng thái | # | Tính năng | Thành phần chính | Nhóm |
|---|---|---|---|---|
| [x] | **C1** | **Hiển thị lỗi thân thiện (bóc tách JSON 404 Kilo Free + nút đổi model + nút đóng)** | `AssistantUi.kt`, `ChatErrorFormatter.kt` | UX & Ổn định |
| [x] | **C2** | **Lưu nháp ô nhập theo từng cuộc trò chuyện (`conversationId`)** | `AssistantViewModel.kt` | UX & Ổn định |
| [x] | **C3** | **Chip xem nhanh email đang gắn (`attachedThreadSubject`) trên composer** | `AssistantUi.kt` | UX & Ổn định |
| [x] | **C4** | **Sao chép linh hoạt: văn bản thuần (bỏ Markdown) & Select Text Sheet** | `AssistantUi.kt`, `ChatTextUtils.kt` | UX & Ổn định |
| [x] | **C5** | **Tăng vùng chạm ≥ `48.dp` cho các nút nhỏ trong Chat** | `AssistantUi.kt` | Quick Win |
| [x] | **C6** | **Slash Commands (`/`) & `@` Mentions popup ngay trên ô nhập** | `AssistantUi.kt`, `ChatCommands.kt` | Tính năng mới |
| [x] | **C7** | **Tìm kiếm bên trong cuộc trò chuyện (In-Chat Search + Jump/Highlight)** | `AssistantUi.kt`, `ChatSearchBar` | Tính năng mới |
| [x] | **C8** | **Trích dẫn 1 phần câu trả lời để hỏi tiếp (Quote / Ask Selection)** | `AssistantUi.kt`, `ChatDrawerAndParts.kt` | Tính năng mới |
| [x] | **C9** | **Lật lại các phiên bản khi `Regenerate` (`< 1 / 2 >`)** | `AssistantViewModel.kt`, `RunManager.kt`, `AssistantUi.kt` | Tính năng mới |
| [x] | **C10** | **Thư viện Prompt mẫu cá nhân (CRUD + gọi nhanh từ `/` hoặc sheet)** | Room v7 (`prompt_templates`), `AssistantUi.kt` | Tính năng mới |
| [x] | **C11** | **Chế độ thoại 2 chiều đơn giản (Hands-free Voice Mode)** | `VoiceAndTtsController.kt`, `AssistantUi.kt` | Tính năng mới |
| [x] | **C12** | **Mục lục nhảy nhanh theo câu hỏi người dùng (Jump Timeline Sheet)** | `AssistantUi.kt` | Quick Win |

---

## 2. Phần ĐÃ CÓ trong MailAI (tái sử dụng, KHÔNG viết lại)

Đối chiếu thực tế trong codebase để tận dụng tối đa hạ tầng sẵn có:

- `feature/assistant/impl/.../MailSafetyGuards.kt`: đã có sẵn các hàm thuần Kotlin `mentionsAttachment()`, `missingAttachmentWarning()`, `isReplyToMismatch()`, `findConflictingReminders()`, `formatConflictNote()`. Sẽ chuyển logic thuần dùng chung sang `:core:common` (`MailSafetyRules.kt`) để `:feature:thread:impl` và `:feature:compose:impl` tái sử dụng trực tiếp mà không phụ thuộc chéo vào `:feature:assistant:impl`.
- `feature/assistant/impl/.../MailSafetyGuards.kt` (`MailQuickWorkflows`): đã có sẵn 8 quick prompt ở màn hình **Chat**.
- `feature/assistant/impl/.../GmailRichCards.kt`: tái sử dụng ngôn ngữ thiết kế thẻ cho hóa đơn/vé/đơn hàng trong `ThreadDetailScreen`.
- `feature/assistant/impl/.../ReminderScheduler.kt`: tái sử dụng để đặt nhắc thanh toán / nhắc follow-up (đã tuân thủ `POST_NOTIFICATIONS` + `WorkManager`, không dùng `USE_EXACT_ALARM`).
- `feature/assistant/impl/.../GeminiAiLogicProvider.kt`: dùng `Firebase.ai` (`gemini-4-hydrogen` / `gemini-3.5-flash-lite`), **không** dùng `GEMINI_API_KEY` trực tiếp.
- `core/database/.../MailAiDatabase.kt`: hiện đang ở **Room `version = 6`** (`mail_threads`, `reminders`, `email_templates`, `local_rules`, `usage_events`, ...). Đợt 2 nâng **1 lần duy nhất** lên **`version = 7`** bằng Migration tường minh (thêm `thread_ai_cache`, `prompt_templates`, và cột `variantsJson` trên `chat_messages`).

---

## 3. Chi tiết triển khai Gmail Native AI

### [x] G1 — Cảnh báo lừa đảo & rủi ro ngay trong `ThreadDetailScreen`
- **Tầng 1 (0 token):** `MailSafetyRules.assessHeuristic()` kiểm tra `From` vs `Reply-To`, domain giả mạo/rút gọn link, từ khóa thúc giục OTP/chuyển khoản/khóa tài khoản.
- **Tầng 2 (khi nghi ngờ hoặc bấm "Phân tích sâu"):** gọi `Firebase.ai` (`Schema.obj`) trả `{ riskLevel, reasons, recommendedAction }`.
- Cache trong bảng `thread_ai_cache` (`kind = "phishing"`) theo `accountId + threadId + lastMessageId`.

### [x] G2 — Thẻ thông minh trích xuất dữ liệu (Smart Cards)
- Heuristic phát hiện loại thư (hóa đơn, vé bay, đơn hàng, OTP, lịch hẹn) trước khi gọi AI (`Schema.obj`).
- Hành động 1 chạm: **Sao chép mã OTP**, **Nhắc hạn thanh toán** (`ReminderScheduler`), **Thêm vào Lịch** bằng **zero-permission `Intent(Intent.ACTION_INSERT)`** (không xin `READ_CALENDAR`/`WRITE_CALENDAR`).
- Cache trong `thread_ai_cache` (`kind = "smart_card"`).

### [x] G3 — Kiểm tra trước khi gửi (`Pre-send AI Check`) trong `ComposeScreen`
- Cảnh báo tức thì (0 token): tái sử dụng `missingAttachmentWarning()` và kiểm tra tiêu đề rỗng.
- Nút **Kiểm tra AI**: gọi `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`, `Schema.obj`) kiểm tra 4 tiêu chí (thiếu đính kèm, ngữ pháp/giọng điệu, rủi ro người nhận, dữ liệu nhạy cảm). Luôn giữ quyền quyết định cho người dùng (**Sửa tiếp** / **Vẫn gửi**).

### [x] G4 — `Smart Reply Chips` ngữ cảnh trong `ThreadDetailScreen`
- Bỏ qua thư `no-reply` / có `List-Unsubscribe`. Sinh 3 gợi ý ngắn bằng `gemini-3.5-flash-lite` (`Schema.obj`).
- Chip đạt chuẩn `≥ 48.dp`; chạm mở thẳng `ComposeScreen` với nội dung điền sẵn.
- Cache trong `thread_ai_cache` (`kind = "smart_replies"`).

### [x] G5 — Bản tin tóm tắt sáng / tối (Daily Briefing)
- Tùy chọn trong Cài đặt → Đồng bộ & Thông báo (mặc định **tắt**, chọn giờ sáng/tối).
- `MailSyncWorker` kiểm tra khung giờ đã đến (mỗi ngày tối đa 1 lần sáng/tối qua preference date key), quét thư chưa đọc quan trọng, tóm tắt ngắn bằng `gemini-3.5-flash-lite`, bắn notification cục bộ (kiểm tra `POST_NOTIFICATIONS`) deep-link thẳng vào `MainTab.CHAT`.

### [x] G6 — Theo dõi `Follow-up Tracker` ("Cần trả lời" / "Chờ phản hồi")
- Rule cục bộ (0 token):
  - `"Chờ phản hồi"`: tin cuối do user gửi ≥ 3 ngày trước.
  - `"Cần trả lời"`: thư đến (không promo/no-reply/unsubscribe) ≥ 24h chưa phản hồi.
- Badge trên dòng email ở `InboxScreen`, filter chip **`Cần trả lời` / `Chờ phản hồi`**, nút **"Nhắc nhẹ"** 1 chạm trong `ThreadDetailScreen`.

### [x] G7 — Tìm kiếm Gmail bằng ngôn ngữ tự nhiên
- Khi người dùng gõ truy vấn tiếng Việt tự nhiên trong thanh tìm kiếm `InboxScreen`, hiện nút/chip **"Hiểu theo AI"**.
- Gọi `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`) dịch sang cú pháp Gmail query (`from:`, `has:attachment`, `newer_than:`, `is:unread`, ...), hiển thị query đã dịch để sửa/xóa trước khi tìm.

### [x] G8 — Dịch nhanh nội tuyến trong `ThreadDetailScreen`
- Heuristic phát hiện nội dung thư không phải tiếng Việt → hiện thanh **"Dịch sang tiếng Việt"**.
- Dịch tại chỗ, chuyển qua lại **Bản dịch / Bản gốc**, cache trong `thread_ai_cache` (`kind = "translate"`).

---

## 4. Chi tiết nâng cấp màn hình Chat

### [x] C1 — Hiển thị lỗi thân thiện (Error Formatter)
- Bóc tách JSON lỗi từ Kilo Free Gateway (vd: HTTP 404 `"Not found for account..."`, 429, 503, timeout) thành thông báo tiếng Việt ngắn gọn, rõ nguyên nhân.
- Thêm nút đổi nhanh sang `kilo-auto/free` (khi lỗi 404 model Kilo), nút `Chuyển sang Gemini`, nút `Thử lại`, và nút đóng/ẩn thông báo lỗi.

### [x] C2 — Lưu nháp ô nhập theo từng cuộc trò chuyện
- Quản lý `composerDraftsByConvId: Map<String, String>` trong `AssistantViewModel` để chuyển qua lại giữa các hội thoại không bị lẫn hoặc mất chữ đang gõ.

### [x] C3 — Chip xem nhanh email đang gắn (`attachedThreadSubject`)
- Hiện 1 chip gọn ngay trên ô nhập (khi hội thoại có gắn email), chạm vào mở thẳng email gốc (`onOpenThread`), nút `×` gỡ đạt chuẩn `48.dp`.

### [x] C4 — Sao chép linh hoạt & Select Text Sheet
- Thêm helper thuần `stripMarkdownForPlainText()` trong `MailSafetyRules.kt`.
- Trong menu `⋯` của tin nhắn AI: thêm **"Sao chép văn bản thuần"** và **"Chọn đoạn văn bản"** (mở `ModalBottomSheet` có `SelectionContainer`).

### [x] C5 — Tăng vùng chạm ≥ `48.dp` cho các nút nhỏ trong Chat
- Đảm bảo nút `×` gỡ context chip, nút `"Tắt"` trên thanh ẩn danh, và `"Dùng Gemini"` trên thanh cảnh báo đều có `Modifier.minimumInteractiveComponentSize()` hoặc `IconButton` chuẩn `48.dp`.

### [x] C6 — Slash Commands (`/`) & `@` Mentions
- Gõ `/` ở đầu ô nhập: hiện bảng gợi ý lệnh nhanh (`/btw`, `/summary`, `/draft`, `/todo`, `/remind`, `/search`, `/compact`, `/incognito`, và các Prompt mẫu đã lưu).
- Gõ `@`: hiện danh sách email gần đây và nhãn Gmail để gắn ngữ cảnh nhanh.

### [x] C7 — Tìm kiếm bên trong cuộc trò chuyện (In-Chat Search)
- Thêm mục **"Tìm trong hội thoại"** trong menu `⋮` của Chat → hiện thanh tìm kiếm compact có bộ đếm `i / N`, nút lên/xuống, tô sáng và cuộn thẳng tới tin nhắn khớp (`highlightedMessageId`).

### [x] C8 — Trích dẫn 1 phần câu trả lời để hỏi tiếp (Quote / Ask Selection)
- Nút **"Trích dẫn"** trong menu `⋯` (và hỗ trợ chọn đoạn trong Select Text Sheet → **"Trích dẫn hỏi"**) để chèn trích đoạn `> ...` vào ô nhập.

### [x] C9 — Lật lại phiên bản khi `Regenerate` (`< 1 / 2 >`)
- Thêm cột `variantsJson` trên `chat_messages` (Room v7).
- Khi bấm **Tạo lại** trên phản hồi AI cuối, lưu bản cũ vào danh sách variants thay vì ghi đè mất; hiện thanh điều hướng `< 1 / 2 >` ngay trên footer của tin nhắn.

### [x] C10 — Thư viện Prompt mẫu cá nhân
- Thêm bảng `prompt_templates` trong Room v7 (`id`, `accountId`, `title`, `content`, `category`, `updatedAtMs`).
- Quản lý ngay trong Chat (menu `⋮` / nút trong popup `/`): thêm, sửa, xóa, 1 chạm chèn vào ô nhập.

### [x] C11 — Chế độ thoại 2 chiều đơn giản (Hands-free Voice Mode)
- Mở rộng `VoiceAndTtsController` với trạng thái loop đơn giản: Nghe → Tự gửi khi nhận xong câu nói → Đợi AI trả lời xong → Tự đọc TTS → Nghe lượt tiếp (nút dừng nổi rõ, vẫn tôn trọng quyền runtime `RECORD_AUDIO`).

### [x] C12 — Mục lục nhảy nhanh theo câu hỏi (Jump Timeline Sheet)
- Thêm mục **"Mục lục câu hỏi"** trong menu `⋮` (chỉ hiện khi có ≥ 3 câu hỏi), liệt kê các lượt `USER` để bấm cuộn nhanh tới đúng đoạn trong cuộc trò chuyện dài.

---

## 5. Nguyên tắc kỹ thuật & tuân thủ chính sách

1. **AI Provider:** Dùng `Firebase.ai` (`gemini-4-hydrogen` cho phân tích sâu, `gemini-3.5-flash-lite` với `ThinkingLevel.MINIMAL` cho tác vụ nhanh). Tuyệt đối không hardcode `GEMINI_API_KEY`.
2. **Tiết kiệm quota & chống trễ:** Luôn chạy lớp heuristic 0 token trước khi gọi AI; cache kết quả AI theo `threadId + lastMessageId` / `messageId` trong Room v7 (`thread_ai_cache`).
3. **Chính sách Google Play & Creator Program:**
   - Thêm vào Lịch bằng `Intent(Intent.ACTION_INSERT)` (zero-permission).
   - Daily Briefing dùng `WorkManager` + kiểm tra quyền runtime `POST_NOTIFICATIONS` (Android 13+).
   - Voice Mode dùng API `SpeechRecognizer` / `TextToSpeech` có sẵn + quyền runtime `RECORD_AUDIO`.
4. **Kiến trúc đa module (18 modules):** Helper và service AI dùng chung đặt ở `:core:common`, `:core:model`, `:core:database` và `:core:network` (hoặc interface trong `:core:common`/`:feature:assistant:api` bind qua Hilt) để không tạo phụ thuộc vòng giữa các `:feature:*:impl`.
5. **Accessibility & UI:** `MaterialTheme.colorScheme` tokens, `contentDescription`, `testTag` (`snake_case`), vùng chạm `≥ 48.dp`.

---

## 6. Tiêu chí nghiệm thu

- Toàn bộ tính năng đánh dấu `[x]` trong file này đã được code đầy đủ, không có placeholder.
- Không gọi AI lặp lại cho email đã cache trong `thread_ai_cache`.
- Các lớp heuristic hoạt động offline / khi hết quota AI.
- Unit test JVM xanh cho các helper/parser/error formatter mới.
- `compile_applet` xanh và cập nhật `docs/CODEBASE_MAP.md`.

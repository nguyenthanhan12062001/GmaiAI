# Ghi nhận trao đổi & đặc tả ứng dụng — MailAI

> **Trạng thái hiện tại:** Đang trao đổi & chốt yêu cầu — **chưa bắt đầu viết code**.

---

## 1. Tổng quan ý tưởng
- Tên ứng dụng: **MailAI** (dùng cho tên app launcher, tiêu đề trong Drawer Hộp thư thay cho chữ `"Gmail"`, và `metadata.json`).
- **Package / `applicationId`:** `com.nexo.mailai` (dùng cho app, đăng ký Firebase AI Logic & OAuth Google; giữ `namespace = "com.example"` của template để an toàn đường dẫn resource `R` khi khởi tạo).
- Ứng dụng Android (Kotlin + Jetpack Compose + Material 3) hoạt động như một **ứng dụng Gmail qua Gmail API**, tích hợp **Trợ lý AI (Gemini)** ngay trong app.
- Cấu trúc điều hướng chính gồm **2 tab dưới cùng** (thay tab *Họp mặt / Meet* của Gmail bằng tab *Chat / Trợ lý AI*):
  1. **Tab Hộp thư (Mail)**
  2. **Tab Chat (Trợ lý AI)**
- Trên màn hình lớn / tablet / foldable (`Expanded`): chuyển `NavigationBar` thành `NavigationRail` và bố cục *List-Detail*.
- **Hamburger Menu (Navigation Drawer) đổi theo ngữ cảnh tab đang mở:**
  - Khi ở **Tab Hộp thư:** Drawer danh sách hộp thư / nhãn giống Gmail.
  - Khi ở **Tab Chat:** Drawer **Lịch sử đoạn chat**.

---

## 2. Giao diện & Hệ thống thiết kế (bám sát 3 ảnh tham khảo)
Ảnh tham khảo đã gửi:
- `public/assets/aistudio/Screenshot_20261224-165238_2811fc22.png` (Màn hình Hộp thư chính)
- `public/assets/aistudio/Screenshot_20261224-165246_cba86a50.png` (Drawer Hộp thư - phần trên)
- `public/assets/aistudio/Screenshot_20261224-165252_0adc018e.png` (Drawer Hộp thư - phần dưới)

### Phong cách & Màu sắc (Dark Mode mặc định, có thể đổi Light/Dark/System)
- Nền tối xanh xám than (charcoal/slate dark surface).
- Thanh tìm kiếm bo tròn dạng pill ở đầu màn hình: nút Hamburger bên trái, placeholder giữa, ảnh đại diện tài khoản bên phải.
- Màu nhấn chung: **xanh tím trầm (slate-indigo)** cho pill mục đang chọn (trong Drawer & Bottom Navigation) và nút hành động chính (FAB `"Soạn thư"`).
- Badge số mục mới (ví dụ `"4 mới"`, `"4 mục mới"`): nền **xanh bạc hà (mint green)**, chữ tối.
- Avatar người gửi: hình tròn chữ cái đầu, màu pastel đa dạng.

### Thành phần giao diện dùng chung giữa Tab Hộp thư & Tab Chat
- **Top Pill Bar:** Hamburger (đổi drawer theo tab) | Ô tìm kiếm / ngữ cảnh | Avatar tài khoản.
- **Navigation Drawer container:** Nền, khoảng cách, pill highlight cạnh phải bo tròn, tiêu đề nhóm và mục **Cài đặt** / **About**.
- **Bottom Navigation Bar** (2 tab: `Hộp thư` | `Chat`), tự thích ứng thành `NavigationRail` trên màn hình lớn.
- **Màu sắc, typography, shapes, buttons** dùng chung qua `:core:designsystem`.
- Ô nhập chat phía dưới đồng bộ tông bo tròn pill với thanh tìm kiếm phía trên.

---

## 3. Tính năng Hộp thư (Tab Mail) — Đã chốt
- **Đăng nhập & Gmail API đầy đủ** với scope `gmail.modify` (+ `openid`, `email`, `profile`):
  - Đọc, tìm kiếm, làm mới, phân trang theo luồng (thread).
  - Gửi thư mới, trả lời, trả lời tất cả, chuyển tiếp.
  - Gắn/bỏ sao, đánh dấu đã đọc/chưa đọc, đánh dấu quan trọng, lưu trữ.
  - Quản lý nhãn (hệ thống & nhãn tùy chỉnh), tạo/sửa/gửi thư nháp.
  - **Dùng Thùng rác (Trash)** — không xin scope xóa vĩnh viễn (`https://mail.google.com/`).
- **Danh sách mục trong Drawer Hộp thư:**
  - `Tất cả hộp thư đến`
  - `Chính` (mặc định được chọn)
  - `Quảng cáo` (kèm badge số mục mới)
  - `Mạng xã hội`
  - Nhóm *Tất cả nhãn*:
    - `Có gắn dấu sao`
    - `Quan trọng`
    - `Đã gửi`
    - `Hộp thư đi (Outbox)` — **GIỮ LẠI** để hiển thị thư đang chờ gửi khi mất mạng (hàng đợi gửi local)
    - `Thư nháp`
    - `Tất cả thư` (hiển thị tổng số ở bên phải)
    - `Thư rác`
    - `Thùng rác`
    - Các nhãn tùy chỉnh của người dùng từ Gmail API
  - Đường kẻ phân cách:
    - `Cài đặt`
    - `About` (đổi từ *Trợ giúp và phản hồi*)
- **Các mục ĐÃ LƯỢC BỎ:**
  - ~~`Đã tạm ẩn` (Snooze)~~ — chưa cần ở hiện tại.
  - ~~`Đã lên lịch` (Scheduled send)~~ — chưa cần ở hiện tại.
  - ~~`Các ứng dụng của Google` (Lịch, Danh bạ)~~ — lược bỏ hẳn (xác nhận lại trong câu hỏi 4 để không tạo nút vô hiệu hóa thừa).
- **Ghi chú cần xác nhận nhẹ:** Ở lượt trước bạn xác nhận **giữ `Outbox` (Hộp thư đi)** cho hàng đợi offline; ở lượt mới câu 4 chọn *Lược bỏ* — hiện tạm giữ `Outbox` theo ghi nhận cụ thể trước đó và bỏ *Lịch/Danh bạ*, sẽ xác nhận lại lần cuối trước khi code.
- **Màn hình About:**
  - Tác giả / chủ sở hữu: `Nguyen Thanh An`
  - Email liên hệ: `thanhann224@gmail.com`
  - Thông tin app (tên app **MailAI**, phiên bản, mô tả ngắn, thông tin kỹ thuật/công nghệ sử dụng).
- **Lưu ý bảo mật / đính kèm:**
  - Chọn tệp đính kèm qua Android Photo Picker / Document Picker (không xin quyền bộ nhớ rộng).
  - Hiển thị HTML email an toàn qua WebView sandboxed với contract typed rõ ràng.

---

## 3B. Trợ lý AI (Tab Chat & AI theo ngữ cảnh) — Gần hoàn tất đặc tả
### Đã chốt
- **Tab Chat kết nối trực tiếp với hộp thư Gmail (Hướng B — Tool Calling / Function Calling) — LÀM ĐẦY ĐỦ cả 3 tầng ngay từ v1:**
  - **Tầng 1 (Chỉ đọc — tự chạy):** `search_emails`, `get_inbox_summary`, `read_thread`, `list_labels`.
  - **Tầng 2 (Tạo nháp & chỉnh sửa nhẹ):** `create_draft`, `set_thread_flags` (đã đọc/chưa đọc, gắn sao, lưu trữ, nhãn; tác động `> 3` thư cùng lúc sẽ yêu cầu xác nhận).
  - **Tầng 3 (Nhạy cảm — bắt buộc thẻ xác nhận người dùng):** `send_email` / `send_draft`, `trash_threads`.
- **Chip nguồn email (Email Citation Chips):** mỗi email AI nhắc tới hiển thị dạng chip bấm được để mở thẳng màn đọc thư.
- **Nút "Hỏi AI về thư này":** trong màn đọc thư mở thẳng Tab Chat kèm ngữ cảnh luồng thư đính kèm.
- **AI theo ngữ cảnh ngoài Tab Chat (Có):**
  - Màn hình đọc thư (Thread Detail): nút / card **Tóm tắt AI** (cache trong Room để mở lại nhanh).
  - Màn hình Soạn thư (Compose): công cụ **AI viết nháp / chỉnh giọng văn / sửa chính tả**.
- **Drawer Lịch sử đoạn chat (Tab Chat) — Đầy đủ tính năng:**
  - Nút **Cuộc trò chuyện mới** ngay đầu Drawer.
  - **Tìm kiếm** lịch sử chat.
  - Nhóm theo thời gian (*Hôm nay / 7 ngày qua / Cũ hơn*).
  - **Đổi tên**, **Ghim**, **Xóa** đoạn chat.
- **Trạng thái làm việc của AI kiểu Google Antigravity (đã tìm hiểu & đưa vào thiết kế):**
  - **Khối hoạt động thu gọn/mở rộng (*Expandable Activity Block*):** lúc đang chạy hiện bước hiện tại + thời gian trôi qua; khi xong tự thu gọn thành 1 dòng kiểu `Đã xử lý trong 4s · 3 bước ▾`, bấm vào mới bung chi tiết từng tool call.
  - **Cây bước thực thi theo thời gian thực (*Task Steps*):** trạng thái rõ ràng cho từng bước (`đang chạy`, `xong`, `lỗi` kèm nút Thử lại, `chờ xác nhận`).
  - **Pills kết quả / nguồn tham khảo:** tương tự *edited file pills*, hiển thị các email/nháp liên quan để bấm mở nhanh.
  - **Thẻ chờ xác nhận (*Needs you / Pending Approval*):** tách biệt hành động tự chạy vs hành động cần duyệt (`Xác nhận` / `Chỉnh sửa` / `Hủy`; hỗ trợ thanh gom nếu có nhiều hành động chờ duyệt).
  - **Card kết quả có cấu trúc (*Artifacts gọn trên mobile*):** tóm tắt sáng, bản nháp dài có nút hành động nhanh (*Mở trong Soạn thư*, *Sao chép*...).
  - Lưu lịch sử các bước (`AgentStep` / `PendingAction` / `EmailCitation`) vào Room để mở lại cuộc chat cũ vẫn xem được.
- **Không dùng OpenCode:** Đã kiểm tra bộ code tham khảo (Go bridge + binary `opencode serve` ~255 MB chạy qua glibc/Termux → không phù hợp APK MailAI và vi phạm DCL nếu tải runtime).
- **Nhà cung cấp AI — Đã chốt Hướng 2 (Gemini mặc định + Kilo Free tùy chọn):**
  - **Mặc định (khuyên dùng cho Gmail cá nhân):** **Firebase AI Logic (Gemini)** — bảo mật qua App Check, không cần API key, hỗ trợ đầy đủ 3 tầng tool calling.
  - **Tùy chọn dự phòng (miễn phí, không cần API key):** **Kilo Free Gateway** (`https://api.kilo.ai/api/gateway`, thuần Kotlin + OkHttp + `kotlinx.serialization`, không vi phạm DCL):
    - Tự động lấy danh sách `/models` và lọc theo `isFree == true` + `supported_parameters` có `"tools"`; model mặc định `kilo-auto/free` (kèm `sanitize()` fallback).
    - **Cảnh báo quyền riêng tư rõ ràng** trước khi người dùng bật/chuyển sang Kilo (vì nội dung email sẽ đi qua gateway miễn phí bên thứ ba).
    - **Xử lý hạn mức & mạng (học từ `HarnessFreeLimit`, `RetryPolicy`, `OpenAiCompatProvider`):**
      - Phân biệt `429` tạm thời (retry được) vs hết quota theo giờ `PROMOTION_MODEL_LIMIT_REACHED` (không retry, gợi ý chuyển nhanh về Gemini).
      - Kiểm tra `ApiException` trước `IOException`, không retry TLS/400, backoff kèm jitter ±30%.
      - Stream SSE an toàn: gom `tool_calls` song song theo `call id` (không theo index), xử lý `JsonNull` (`jsonObjectOrAbsent`/`jsonArrayOrAbsent`), chỉ nhận chunk `Usage` cuối, bắt lỗi trong SSE HTTP 200, giữ ký tự `\r` qua `readSseLine()`.
    - OpenCode Zen hiện trả `403 FreeTierError` nên **bỏ qua**; Pollinations chỉ là fallback text đơn giản nếu cần sau này.
  - *Lưu ý:* Cho phép chọn/đổi provider ngay trong **Cài đặt → Trợ lý AI** (và trên nút chuyển nhanh trong Chat khi chạm hạn mức). Kiểm tra kết nối thực tế khi chạy app.
- **Các kỹ thuật/UX hay đáng học từ bộ code tham khảo (đợi xác nhận áp dụng hết hay chọn lọc):**
  - *Stream mượt:* throttle cập nhật UI ~80ms (`emitSoon`) + cache message theo `fingerprint` để `LazyColumn` bỏ qua recompose tin nhắn cũ.
  - *Quản lý lịch sử dài:* phân trang tải tin cũ theo dung lượng và luôn cắt ở ranh giới prompt người dùng.
  - *Stall Watchdog thông minh:* chỉ đếm chờ khi đang đợi AI trả lời (không đếm lúc chờ bạn duyệt hoặc gọi Gmail API); hiện notice sau ~20s, dừng sau timeout cấu hình được.
  - *Retry giới hạn (`MAX_RETRIES = 3`):* tránh vòng lặp retry vô hạn khi mạng chập chờn/rate-limit.
  - *Tự đặt tên đoạn chat:* 1 lời gọi ngắn độc lập sau câu trả lời đầu tiên (chỉ gửi tin nhắn mở đầu, không kèm cả lịch sử).
  - *Đo thời gian chính xác:* tách thời gian chờ bạn duyệt (`waitedMs`) và thời gian thực thi thật (`durationMs`).
  - *Từ chối kèm lý do (`onDeny` note):* khi bấm Hủy trên thẻ xác nhận gửi/xóa, có thể nhập nhanh yêu cầu thay thế cho AI.
  - *Card lỗi nhận diện lỗi xác thực:* 401/403/hết phiên Gmail → hiện thẳng nút **Đăng nhập lại Google**.
  - *Regenerate & Edit prompt:* thử lại câu trả lời hoặc sửa tin nhắn cũ ngay trong cuộc chat.
  - *Tách an toàn log/ID:* chuẩn hóa `safeId` cho tool call và tránh in token/dữ liệu nhạy cảm trong `toString()` / log.
- **Tính năng & nền tảng AI chọn lọc từ AndroidHarness — ĐÃ CHỐT (cả lõi Phần 1 & 4 mục Phần 2):**
  - *Lõi thực thi & UX mượt:*
    - Contract thống nhất `LlmProvider`, `StreamEvent`, `ToolSchema`, `ModelCapabilities` bọc cả Gemini + Kilo Free.
    - `RunManager` (app scope): chạy bền khi chuyển tab `Hộp thư`/`Chat` hoặc xoay màn hình; song song tool chỉ đọc, tuần tự tool ghi/xác nhận; chặn lặp tool lỗi (`deterministicFailures`).
    - `StreamRetrier` + `stallGuard`: phân tách timeout chờ token đầu vs giữa chừng, không đếm khi chờ user duyệt/tool, chỉ retry khi chưa stream ký tự nào ra UI.
    - `MarkdownStreamTracker` + `stabilizeLiveTail`: stream Markdown mượt không nhảy layout.
    - `ChatContextPolicy` + `HistoryCompactor` (bản gọn): tự nén lịch sử cũ khi hội thoại dài, không cắt rời cặp `tool_call`/`tool_result`, giữ nguyên transcript gốc trong Room.
    - `ComposerInputLayout` (từ `MessageComposer`): tự chuyển ô nhập lên trên hàng nút khi gõ nhiều dòng mà không mất focus/bàn phím.
    - `PromptImprover`: nút ✨ viết lại prompt/nháp rõ hơn trước khi gửi (chỉ thay thế khi người dùng bấm chấp nhận).
  - *4 tính năng mở rộng (Phần 2 — LẤY HẾT):*
    1. **Memory cá nhân ngắn** (`remember` / `recall` lưu Room, tối đa ~400 mục, chống trùng/tương tự, chấm điểm liên quan, bật/tắt trong Cài đặt & theo từng đoạn chat): nhớ giọng văn, chữ ký, người liên hệ VIP, thói quen xử lý thư.
    2. **Steering / xếp hàng tin nhắn:** tin nhắn gửi thêm lúc AI đang xử lý nhiều thư có thể chen vào bước kế tiếp hoặc xếp chờ chạy sau khi lượt hiện tại xong (bền vững, không mất/trùng).
    3. **Hỏi phụ (kiểu `/btw`):** hỏi nhanh 1 câu về ngữ cảnh đang xem trong sheet tạm mà không ghi vào lịch sử chat chính.
    4. **Persona / Agent mẫu & Cá nhân hóa** (`ChatPersonalizationDropdown`): chọn chế độ (*Bình thường / Không dùng trí nhớ*) và các trợ lý mẫu (*Tóm tắt nhanh*, *Viết mail công việc*...); snapshot vào từng cuộc chat để sửa mẫu không làm đổi chat cũ.
  - *Bỏ qua (không hợp MailAI):* Linux/Termux, Shizuku/root, SSH, Git/GitHub, Plugin hooks, Subagent song song phức tạp, `MemoryNotes`/`MemoryTopics` trên ổ đĩa, `LiveCodeDraft`/diff, `ModelsDev` đầy đủ, Groq Whisper voice recorder.
- **An toàn & kỹ thuật:**
  - Xem nội dung email là *dữ liệu không tin cậy* (chống prompt injection — email không thể tự kích hoạt lệnh gửi/xóa).
  - Cắt gọn plain text (lược HTML/tracking/chữ ký dài) trước khi đưa vào prompt.
  - Contract typed qua `Result<T>`, không rò rỉ JSON thô hay exception lên UI.

---

## 4. Kiến trúc & Công nghệ — Đã chốt
- **Áp dụng kiến trúc đa module toàn diện ngay từ đầu** (`:feature:<name>:api` / `:feature:<name>:impl`, `:core:*`):
  - `:core:common` — Pure Kotlin (dispatchers, `Result<T>`, error types, helpers; zero `android.*`).
  - `:core:model` — Pure Kotlin (immutable domain models; zero `android.*`).
  - `:core:designsystem` — Material 3 theme, colors, typography, shared components (Top Pill Bar, Drawer shell, Bottom Bar/Rail, Avatar, Badges).
  - `:core:database` — Room database (cache email, nhãn, Outbox offline queue, lịch sử chat AI) + DataStore (tùy chọn người dùng như theme).
  - `:core:network` — OkHttp, Retrofit, Moshi, Gmail REST API client, OAuth token interceptor.
  - `:feature:auth:api` / `:feature:auth:impl` — Đăng nhập Google OAuth & session state.
  - `:feature:inbox:api` / `:feature:inbox:impl` — Danh sách thư, phân loại Chính/Quảng cáo/Mạng xã hội, Outbox, tìm kiếm, nhãn, Drawer Hộp thư.
  - `:feature:thread:api` / `:feature:thread:impl` — Chi tiết luồng thư, HTML renderer contract, thao tác thư & tệp đính kèm.
  - `:feature:compose:api` / `:feature:compose:impl` — Soạn thư, nháp, hàng đợi gửi offline (Outbox), đính kèm.
  - `:feature:assistant:api` / `:feature:assistant:impl` — Tab Chat, Drawer Lịch sử đoạn chat, contract trừu tượng & tích hợp Trợ lý AI.
  - `:feature:settings:api` / `:feature:settings:impl` — Cài đặt (theme, tài khoản, xóa cache, AI) & màn hình About.
  - `:app` — App shell, Navigation graph, Hilt `@HiltAndroidApp`, `MainActivity` edge-to-edge.
- **Pattern:** MVI / Unidirectional Data Flow (mỗi màn hình có 1 immutable `UiState` qua `StateFlow`, sealed `UiEvent`/`UiIntent`, `Effect` channel cho snackbar/navigation).
- **DI:** **Hilt** (đã được người dùng xác nhận chọn; khi code sẽ kiểm tra phiên bản tương thích với Kotlin `2.4.21`, AGP `9.1.1`, KSP `2.3.14` hiện có trong `gradle/libs.versions.toml`).
- **Lưu trữ dữ liệu:** **Local trên máy** (Room + DataStore). Không đồng bộ lịch sử chat lên Firestore.
- **Tài liệu dự án sẽ tạo khi code:**
  - `docs/CODEBASE_MAP.md` (cập nhật đồng bộ theo kiến trúc thực tế).
  - `docs/GOOGLE_CLOUD_SETUP.md` (hướng dẫn chi tiết tự cấu hình nếu sau này chuyển sang project Google Cloud riêng).

---

## 5. Cấu hình chạy thử & Môi trường — Đã chốt
- Người dùng **chưa có Google Cloud project riêng**.
- **Không làm chế độ Demo / dữ liệu mail mẫu:** đăng nhập Gmail OAuth thật để test.
- Trong giai đoạn đầu, tận dụng cấu hình tích hợp sẵn của môi trường AI Studio để chạy thử:
  - **OAuth Gmail API** (scopes: `openid`, `email`, `profile`, `https://www.googleapis.com/auth/gmail.modify`) qua bước thiết lập OAuth của AI Studio khi bắt đầu code.
  - **AI (Gemini)** qua **Firebase AI Logic** (và App Check) thông qua hộp thoại xác nhận thiết lập Firebase của AI Studio khi bắt đầu code (không dùng API key hardcode).
- Kèm file `docs/GOOGLE_CLOUD_SETUP.md` để hướng dẫn cấu hình thủ công bằng project Google Cloud riêng khi cần.

---

## 6. Các mục còn đang trao đổi / Chưa chốt
- [x] **Tên app:** `MailAI` (đã chốt).
- [x] **Package / `applicationId`:** `com.nexo.mailai` (đã chốt).
- [x] **Chế độ Demo / mail mẫu:** Không làm — chỉ dùng Gmail OAuth thật (đã chốt).
- [x] **AI theo ngữ cảnh (Tóm tắt trong đọc thư + Viết nháp/chỉnh giọng trong soạn thư):** Có (đã chốt).
- [x] **Quản lý lịch sử đoạn chat (Drawer Tab Chat):** Mới, Tìm kiếm, Đổi tên, Xóa, Ghim (đã chốt).
- [x] **Bộ tool AI (3 tầng đầy đủ):** Đã chốt bật cả 3 tầng ngay từ v1 (có thẻ xác nhận cho Tầng 3 và sửa hàng loạt > 3 thư).
- [x] **Citation chips & nút "Hỏi AI về thư này":** Có (đã chốt).
- [x] **UX trạng thái làm việc kiểu Google Antigravity:** Đã tìm hiểu & ghi vào mục 3B (chờ bạn xác nhận có cần tinh chỉnh chi tiết nào không).
- [x] **Nhà cung cấp AI (Hướng 2):** Gemini (Firebase AI Logic) mặc định + Kilo Free tùy chọn dự phòng (đã chốt).
- [x] **AndroidHarness (Lõi Phần 1 & đủ 4 tính năng Phần 2: Memory ngắn, Steering/Queue, Hỏi phụ `/btw`, Persona/Cá nhân hóa):** Đã chốt.
- [x] **Quản lý phiên bản App & Vòng đời Workflow GitHub + 4 GitHub Secrets:** Đã ghi nhận đầy đủ tại mục 7 (sẽ triển khai khi bắt đầu code).
- [ ] **Các kỹ thuật/UX học từ bộ code OpenCode (throttle 80ms, fingerprint, tự đặt tên chat, onDeny, regenerate/edit...):** chờ xác nhận nốt.
- [ ] **Giọng điệu / ngôn ngữ mặc định & system prompt của AI:** Bàn sau.
- [ ] **Xác nhận nhẹ lại mục `Outbox` vs `Lịch/Danh bạ`** (giữ `Outbox`, lược bỏ hẳn `Lịch/Danh bạ`).
- [ ] **Chi tiết khác từ người dùng** (người dùng sẽ cung cấp tiếp trước khi ra lệnh bắt đầu code).
- [ ] **Xác nhận bắt đầu code.**

---

## 7. Hệ thống Quản lý Phiên bản & Vòng đời Workflow GitHub — Đã chốt đặc tả
> Hai hệ thống **độc lập hoàn toàn** (không dùng chung tag, không đánh đồng phiên bản workflow với phiên bản app).

### 7.1 Quản lý Phiên bản Ứng dụng
- **Nguồn dữ liệu duy nhất:** `version.json` ở thư mục gốc (`stable`, `beta`, `versionName`, `versionCode`, `minSupportedVersionCode`, `releaseNotes`, trạng thái phát hành & cập nhật). Gradle đọc trực tiếp từ file này, không khai báo trùng lặp.
- **Hai kênh độc lập:**
  - `Stable`: bản chính thức, gắn cờ *Latest Release*, kênh mặc định.
  - `Beta`: cho phép nhiều bản thử nghiệm trước Stable, **không** ghi đè Stable Latest, lịch sử & changelog riêng.
  - `versionCode` **tăng đơn điệu**, không bao giờ tái sử dụng.
- **Gradle task kiểm tra theo Git history & tags (fail build khi vi phạm):**
  - Trùng `versionCode` đã cấp / thấp hơn mã lớn nhất đã cấp.
  - Đổi `versionCode` của `versionName` đã phát hành.
  - Tag phát hành (app tag riêng, ví dụ `v1.0.0` / `v1.0.0-beta.1`) thiếu hoặc trỏ sai commit.
  - Git history bị cắt nông (shallow clone) không đủ để xác thực.
  - Cho phép sửa nội dung changelog cũ nếu giữ nguyên danh tính phiên bản (`versionName`, `versionCode`).
- **Tự động tạo changelog từ Git:** tách riêng Stable vs Beta, đủ `versionName`, `versionCode`, kênh, ngày phát hành, nội dung thay đổi — không sinh dữ liệu giả.

### 7.2 Quản lý Vòng đời Workflow GitHub (độc lập với app)
- Theo dõi toàn bộ `.github/workflows/`, reusable workflows, composite actions nội bộ, script CI/CD & cấu hình phát hành trong Git history.
- **Mốc phiên bản Workflow riêng:** metadata / tag riêng (ví dụ `wf-v<major>.<minor>.<patch>`), phân biệt rõ:
  - *Patch:* sửa lỗi / tinh chỉnh nhỏ (không bắt buộc tạo mốc mới cho mọi sửa YAML vụn vặt).
  - *Minor (tương thích):* thêm bước/tính năng mới.
  - *Major (phá vỡ tương thích):* đổi luồng, input/output, cách vận hành (cảnh báo rõ).
- **Kiểm soát trước khi áp dụng:** cú pháp YAML, job/dependency graph, thứ tự step, xung đột workflow, thay đổi `permissions`/`secrets`, ảnh hưởng build/release & tương thích source cũ.
- **Rollback độc lập:** khôi phục riêng các file workflow (`git checkout`/`git revert` đúng path) mà **không** đụng source app, không mất lịch sử Git, không di chuyển/ghi đè tag release, truy xuất rõ commit trước/sau rollback.
- **Truy nguyên mỗi lần chạy (provenance):** lưu artifact metadata ghi rõ file workflow, source commit SHA, ref/branch, app version (nếu có), external Actions & commit SHA pin, kết quả job, danh sách/hash artifact.

### 7.3 Tổ chức GitHub Actions & 4 Secrets
- Tách module workflow rõ ràng: **CI**, **Validation** (app version + workflow validation), **Build** (tạo artifact + provenance), **Release** (Stable & Beta độc lập), **Reusable workflows** (chỉ khi thực sự tái sử dụng).
- Nguyên tắc bắt buộc: `fetch-depth: 0` khi kiểm tra lịch sử, tách Build & Release, least-privilege `permissions`, `concurrency` chống xung đột phát hành, chặn release khi validation fail hoặc tag/release trùng, ưu tiên **pin external Action theo commit SHA**.
- Giữ nguyên toolchain thực tế của dự án (Gradle/AGP/Kotlin/JDK/SDK — không tự ý nâng cấp).
- **4 GitHub Secrets (chỉ lưu tên secret, không hardcode):**
  - `RELEASE_KEYSTORE_BASE64`
  - `RELEASE_STORE_PASSWORD`
  - `RELEASE_KEY_PASSWORD`
  - `RELEASE_KEY_ALIAS` (giá trị trên GitHub là `upload`, đọc qua `secrets.RELEASE_KEY_ALIAS`).
- **Lưu ý quan trọng khi triển khai trong AI Studio:** không xoá/sửa `signingConfigs` (`release`/`debugConfig`) hay `debug.keystore` sẵn có của môi trường AI Studio; việc ký release bằng keystore từ 4 GitHub Secrets sẽ được truyền qua cơ chế CI riêng (Gradle init script / biến môi trường chỉ chạy trong GitHub Actions) để vừa chạy tốt trên AI Studio vừa ký chuẩn trên GitHub.
- **6 giai đoạn triển khai khi bắt đầu code:** Khảo sát → `version.json` & Gradle validator → Quản lý Workflow & rollback → Tích hợp GitHub Actions → Changelog & provenance → Kiểm thử các kịch bản (tăng hợp lệ, trùng/hạ code, sửa bản đã phát hành, Beta/Stable, đổi cấu trúc workflow, rollback workflow, shallow Git, trùng tag, phát hành đồng thời) và báo cáo rõ phần đã xác minh cục bộ vs phần cần chạy trên GitHub.

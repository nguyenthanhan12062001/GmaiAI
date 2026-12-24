# Lộ trình chung: Tối ưu Token/Context & Mở rộng Tác vụ AI Mail (`tietkiem.md`)

> **Mục tiêu kép:**
> 1. Giảm lượng input token nền ngay từ **tin nhắn #1** (từ ~2.700–4.500+ tok xuống **~1.300–1.700 tok** Full Gmail / **~900–1.100 tok** Guest mode), giữ vững prompt prefix cache.
> 2. Mở rộng năng lực trợ lý Gmail theo `dexuatmail.md` mà **không làm phình schema token ở tin nhắn #1** (mọi tool mới/mở rộng đều nằm trong danh sách `deferred`, tác vụ dựa trên workflow được đóng gói dạng quick-action/prompt gọn).
>
> **Nguồn tham khảo:** AndroidHarness (tối ưu token/context) + `dexuatmail.md` (tác vụ AI cho Mail).
>
> **Trạng thái hiện tại:** `Hoàn tất triển khai & kiểm thử (Giai đoạn 1–5)`.

---

## 0. Hiện trạng đã kiểm chứng trên code MailAI

### 0.1. Số đo token nền (Turn #1, chưa có lịch sử)

| Thành phần trong 1 request | Ký tự (xấp xỉ) | Token ước tính | Ghi chú |
|---|---:|---:|---|
| 28 Tool Schemas (Full Gmail) | ~10.739 | **~2.685 – 4.130** *(TB ~3.250)* | Thủ phạm chính (~65–75%) |
| 13 Tool Schemas (Chế độ khách) | ~5.691 | **~1.420 – 2.190** *(TB ~1.725)* | Vẫn gửi Memory + Web + Chat/Todo/Reminder |
| Static System Prompt (`buildStaticSystemPrompt`) | ~3.867 | **~950 – 1.100** | Đủ luật bảo mật, formatting, reasoning, web |
| Dynamic Context (`[Live Turn Context]`) | ~131 | **~40 – 60** | Ngày giờ + `Smart Context Hint` |
| Memory (trần cố định hiện tại) | 0 – 4.000 | **0 – ~1.300** | Nên co giãn theo context window |
| Custom Instructions | 0 – 3.000 | **0 – ~950** | About me + Preferred style |
| Tin nhắn người dùng | vài chục | **~5 – 20** | Không đáng kể |

### 0.2. Hạ tầng MailAI ĐÃ có (tận dụng, không làm lại)
- **Tối ưu Cache & Usage:**
  - [x] `PromptCachePolicy.supportsKey(baseUrl)` (chỉ gửi `prompt_cache_key`/`user` cho `api.openai.com`, `openrouter.ai`).
  - [x] Tách `buildStaticSystemPrompt` / `buildDynamicContextBlock` (`includeToolList = false`).
  - [x] Đọc `cached_tokens` / `cache_write_tokens` / `reasoning_tokens` (Kilo & Gemini).
  - [x] Room v6 `usage_events`, `CacheUsageFooter`, `ContextWindowRingButton`, `ThinkingTraceSheet` breakdown, thống kê & công tắc trong Settings.
  - [x] `ToolOutputPruner` (giữ 2 nhóm tool gần nhất, rút gọn tool cũ >400 ký tự) và `HistoryCompactor` (ngưỡng 12 tin / 12k ký tự / 14k tok).
  - [x] `TodoPrompt` nhắc cập nhật sau 3 vòng.
- **Hạ tầng Mail & Trợ lý:**
  - [x] Đầy đủ tool nền: `search_emails`, `get_inbox_summary`, `read_thread`, `read_attachment`, `batch_email_action`, `contact_brief`, `create_draft`, `send_email`, `send_draft`, `trash_threads`, `set_thread_flags`, `list_labels`, `apply_label`, `remove_label`, `create_label`, `remember`, `recall`, `consolidate_memories`, `todo_write`, `reminder_set`, `reminder_list`, `reminder_cancel`, `search_chats`, `recent_chats`, `read_chat_snippet`, `web_search`, `web_fetch`, `browser_read`.
  - [x] `EmailTemplateDao` & `EmailTemplate` (đã dùng ở Compose, Thread quick-reply, Settings — AI chưa có tool đọc/gợi ý).
  - [x] `LocalRuleDao` & `LocalRuleAction` (`MARK_READ`, `STAR`, `ARCHIVE`, `APPLY_LABEL`) — tự chạy khi đồng bộ hộp thư (`GmailMailRepositoryImpl.applyLocalRules`).
  - [x] `List-Unsubscribe` / `List-Unsubscribe-Post` đã được `GmailMimeCodec` parse sẵn (`unsubscribeUrl`, `unsubscribeMailto`, `unsubscribePostOneClick` trên `MailMessage` & `ThreadDetail`).

### 0.3. Lỗ hổng thực tế phát hiện trong code *(Đã khắc phục ở Giai đoạn 3)*
- [x] `runReadThread` (`ToolExecutor.kt`) **chưa xuất danh sách file đính kèm** (`messageId`, `attachmentId`, `fileName`, `sizeBytes`) → đã xuất đầy đủ dòng `[Attachment: ...]`.
- [x] `GmailMimeCodec.kt` / `MailMessage` / `runReadThread` **chưa đọc/xuất header `Reply-To`** → đã parse `MailMessage.replyToEmail` & cảnh báo khi khác `From`.
- [x] `runReadAttachment` (`ToolExecutor.kt`) với `.pdf` mới chỉ lọc chuỗi ASCII thô → đã nâng cấp `AttachmentTextExtractor` hỗ trợ PDF FlateDecode/UTF-16BE tiếng Việt, `.docx` và `.xlsx` giới hạn size chống zip-bomb.
- [x] Chưa có cảnh báo tự động khi nội dung nhắc *"đính kèm"* nhưng thiếu file, và chưa có kiểm tra xung đột deadline với `reminders`/`todos` → đã bổ sung `MailSafetyGuards` + guard trong `create_draft`, `send_email`, `InlineDraftComposerCard`, `reminder_set`.

---

## Giai đoạn 1 — Cắt mạnh token nền ngay tin nhắn #1 *(Hoàn thành)*

### 1.1. Tải tool theo yêu cầu: `DeferredTools` + `ToolSearchTool`
- [x] Tạo `DeferredTools.kt` & `ToolSearchTool.kt`: chỉ gắn full schema **core tools** (6 Gmail / 3 Guest), defer toàn bộ tool còn lại thành index ≤110 ký tự/dòng, replay từ lịch sử append-only (`MIN_DEFERRED = 3`), kèm công tắc `deferTools` trong **Settings**.

### 1.2. Rút gọn mô tả tool sang tiếng Anh siêu ngắn
- [x] Rút gọn toàn bộ `ToolSchema` & parameter descriptions trong `ToolExecutor.kt` + `AssistantToolsExtra.kt`, giữ 100% tiếng Việt trên UI.

### 1.3. Tinh gọn `HarnessEnvironmentPrompt.buildStaticSystemPrompt`
- [x] Tinh gọn static prompt (`AiContracts.kt`), `WebTools.kt`, `ChatIntelligence.kt` giữ nguyên toàn bộ luật an toàn & thứ tự static-first / dynamic-last.

---

## Giai đoạn 2 — Chẩn đoán minh bạch, Memory & Chống tràn Context *(Hoàn thành)*

### 2.1. `ContextBreakdown` trong `ContextWindowRingButton`
- [x] Tạo `ContextBreakdown.kt` + nối vào `RunManager`, `AssistantViewModel`, `AssistantUi`, `CacheUsageUi` (`ContextWindowRingButton` hiển thị từng nhóm `Core Prompt`/`Tools`/`Memory`/`Custom Instructions`/`Hội thoại & Tool results`, top tool lớn nhất và gợi ý tối ưu).

### 2.2. Nâng cấp `ToolOutputPruner` (`head + tail`)
- [x] Nâng cấp `ToolOutputPruner.truncateHeadTail` giữ 65% đầu + 35% đuôi (an toàn UTF-16 surrogate pair) kèm nhãn `pruned <tool> id=...`.

### 2.3. Dynamic `MemoryPrompt.budgetFor(contextLimit)` + sửa `countUse`
- [x] Thêm `MemoryPromptBuilder.budgetFor(effectiveLimit)`, `selectWithOverflow` (hiển thị `- N more saved memories: call recall(query).`) và `matchedIdsForQuery` chỉ tăng `accessCount` 1 lần/câu hỏi user.

### 2.4. `ContextOverflow` + hệ số `estimateScale` + Compaction an toàn
- [x] Tạo `ContextOverflow.kt` (loại trừ 429/rate-limit/quota, calibrate `estimateScale` tối đa `4.0×`, recovery retry tối đa 2 lần trong `RunManager.kt`).
- [x] Nâng cấp `LlmHistoryCompactor.kt` (`disableThinking = true`, chia đôi an toàn UTF-16 khi truncation).
- [x] Thêm cấu hình **Ngưỡng nén lịch sử tự động** (`Tự động`, `16k`, `32k`, `64k`) vào Settings (`AppPreferences.autoCompactTokens`).

---

## Giai đoạn 3 — Nâng cấp lõi dữ liệu MailAI cho tác vụ thông minh *(Hoàn thành · Không tốn token Turn #1)*

- [x] **3.1. `read_thread`, `Reply-To` & `List-Unsubscribe`:** thêm `MailMessage.replyToEmail` (`MailModels.kt`, `GmailMimeCodec.kt`); `runReadThread` xuất dòng `[Unsubscribe: ...]`, `[WARNING: Reply-To=... khác From=...]` và `[Attachment: fileName=... mime=... size=...B messageId=... attachmentId=...]`.
- [x] **3.2. `AttachmentTextExtractor` cho PDF tiếng Việt, DOCX, XLSX:** giải nén XML `.docx` & `.xlsx` với giới hạn entry/kích thước chống zip-bomb + giải nén FlateDecode & UTF-16BE `<FEFF...>` cho `.pdf`.
- [x] **3.3. `MailSafetyGuards` trước khi gửi & đặt nhắc hẹn:** kiểm tra thiếu tệp đính kèm (`create_draft`, `send_email`, `InlineDraftComposerCard`), lệch `Reply-To != From`, và xung đột khung ±60 phút trong `reminder_set`.
- [x] **3.4. Deferred tools nối hạ tầng sẵn có:** thêm `template_list`, `template_save` (approval), `rule_suggest` (approval) nối `EmailTemplateDao`/`LocalRuleDao`, và `unsubscribe_candidates` trong `ToolExecutor.kt` + `DeferredTools.kt`.

---

## Giai đoạn 4 — Bộ tác vụ AI & Quick-Action Workflows *(Hoàn thành)*

- [x] Đóng gói `MailQuickWorkflows` (8 chip tác vụ nhanh: *Tóm tắt hôm nay, Bảng hóa đơn, Cần follow-up, Gợi ý trả lời, Kiểm tra lừa đảo, Dọn hộp thư, Hủy đăng ký rác, Chuyển thành Todo*) hiển thị dạng thanh chip cuộn ngang trong `AssistantUi.kt` khi kết nối Gmail & ô nhập trống — bơm prompt động đúng lúc bấm nên **0 token nền ở Turn #1**.

---

## Giai đoạn 5 — Tối ưu nâng cao *(Hoàn thành)*
- [x] **`/btw` Side Question tái sử dụng warm prefix (`RunManager.askSideQuestion`):** dùng `SideContext` snapshot + `closePendingToolCalls(...)` + `disableThinking = true`.
- [x] **Kiểm chứng `GeminiAiLogicProvider` `outputTokens`:** xác nhận & giữ nguyên tách bạch `outputTokens = candidatesTokenCount` và `reasoningTokens = thoughtsTokenCount` để UI không đếm trùng.

---

## 6. Ước tính hiệu quả token (sau Giai đoạn 1–2, kể cả khi đã có Giai đoạn 3–4)

| Kịch bản (Tin nhắn #1, chưa lịch sử) | Trước tối ưu | Sau tối ưu (ước tính) | Mức giảm |
|---|---:|---:|---:|
| **Full Gmail (28+ tool)** | ~3.800 – 4.500 tok | **~1.300 – 1.700 tok** | **~60 – 65%** |
| **Chế độ khách (13 tool)** | ~2.700 tok | **~900 – 1.100 tok** | **~60 – 65%** |
| **Vòng 2+ (load thêm tool qua `tool_search`)** | Không đổi (gửi full) | Chỉ nối thêm đúng schema cần dùng | **Giữ prefix cache** |

---

## 7. Nguyên tắc an toàn, bảo toàn tính năng & kiểm thử
- **An toàn dữ liệu:** Mọi nội dung email (tiêu đề, người gửi, body, file đính kèm) luôn bọc trong `<untrusted_email>` như *untrusted data*. Mọi thao tác ghi/gửi/xóa/tạo rule/nhắc hẹn/unsubscribe đều **đi qua thẻ xác nhận người dùng**.
- **Bảo toàn tính năng hiện có:** đồng bộ model Settings/Chat, searchable Kilo Nemotron picker, `Approve`/`Deny`, `InlineDraftComposerCard`, `FloatingTaskDock`, Voice/TTS, Incognito, Fork, Pin, Export, chạm ngoài ẩn bàn phím, `CacheUsageFooter`, `ContextWindowRingButton`, `ThinkingTraceSheet`, Room v6 `usage_events`.
- **Unit test đã bổ sung & kiểm chứng:**
  - [x] `TokenOptimizationTest.kt`: `DeferredTools.split` (append-only, `MIN_DEFERRED`, đọc lại từ `tool_search` history), `ToolSearchTool`, `ContextBreakdown`, `ContextOverflow` (exclude 429, `estimateScale`), `ToolOutputPruner` head+tail (`PromptCacheTest`), `MemoryPromptBuilder.budgetFor` & `matchedIdsForQuery`.
  - [x] `MailTasksEnhancementTest.kt` + `GmailMimeCodecTest.kt`: parse `Reply-To`, xuất metadata `attachments` + `unsubscribe` trong `read_thread`, đọc DOCX/XLSX/PDF UTF-16BE an toàn giới hạn kích thước, kiểm tra `MailSafetyGuards` & `MailQuickWorkflows`.
- **Quy tắc chạy test:** `compile_applet`, sau đó chạy unit test **tuần tự từng module một với `--max-workers=1`** (không chạy song song).

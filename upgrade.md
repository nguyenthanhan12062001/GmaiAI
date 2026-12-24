# MailAI — Kế Hoạch Nâng Cấp (Upgrade Plan)

> **Trạng thái:** Đã hoàn thành **Cụm 1, Cụm 2, Cụm 3 (Task & Todo + Hàng chờ + Nhắc việc) & Cụm 4 (Tìm kiếm Internet + Đọc trang + Trình duyệt nền WebView)**.  
> **Nguồn tham khảo:** Các file AndroidHarness tại `/public/assets/aistudio/` (tuân thủ tách module `:api`/`:impl`, MVI/StateFlow và Play Policy của MailAI).

---

## 1. Phạm vi đã chốt

| Hạng mục | Quyết định | Ghi chú |
|---|---|---|
| **Cụm 1 — Engine & History** | **DUYỆT** | Ưu tiên làm trước (giảm flicker, tăng độ bền tool-call history, nén hội thoại bằng LLM, tra cứu lại chat cũ kèm thẻ receipt xác thực, hardening Gemini + Kilo Free). |
| **Cụm 2 — Memory nâng cao + Receipt** | **DUYỆT** | Làm sau Cụm 1 (tối ưu truy xuất, chống ghi đè, vòng đời 400 mục, thẻ receipt ngay trong tin nhắn AI, backup/restore JSON). |
| **Cụm 3 — Task, Todo, Hàng chờ & Nhắc việc** | **HOÀN TẤT** | `TodoStore`/`todo_write`/`FloatingTaskPill`, `RunRecovery` + `RecoveryLedger` chống chạy trùng thao tác ghi, `MessageQueueCard` mở rộng, và `reminder_set`/`list`/`cancel` qua thẻ phê duyệt (bỏ `AutomationTools`). |
| **Cụm 4 — Tìm kiếm Internet & Trình duyệt nền** | **HOÀN TẤT** | `web_search` (tìm công khai DuckDuckGo/Bing/Brave/Google + 11 API tìm kiếm có xoay key + đọc song song + BM25 `SearchPassages`), `web_fetch` (chống SSRF, Reddit JSON, JSON-LD, Tavily Extract + fallback trình duyệt), `browser_read` (`OffscreenPageReader` dùng `VirtualDisplay` + `Presentation` trích xuất bài viết trên trang JS/chặn bot), chip nguồn `WebSourcesRow`, và Cài đặt `WebSearchSettingsCard`. |
| **Mục loại trừ vĩnh viễn** | **BỎ** | Interactive Browser Automation (`browser_navigate`/`click`/`type`/`scroll`/`eval`/`screenshot`), `WebPreviewSheet`, WorkspaceFileHistory, RootBrowser, Code Automation (`AutomationTools`). |
| **Anthropic / OpenAI Responses** | **BỎ (hiện tại)** | MailAI dùng Firebase AI Logic + Kilo Free (không hỗ trợ API key Claude/OpenAI riêng); chỉ giữ ý tưởng `cache_control` breakpoint & `drainAccumulated` nếu sau này mở rộng provider. |

---

## 2. Những phần ĐÃ CÓ trong MailAI (không làm lại)

Đã kiểm tra trực tiếp trong workspace để tránh trùng lặp:

- `core/network/.../NetworkResilience.kt`: đã có `jsonObjectOrAbsent()`, `jsonArrayOrAbsent()`, `primitiveOrAbsent()`, `parseOpenAiChunkError()`, `RetryPolicy`, `HarnessFreeLimit`, và `SseStreamReader.readSseLine()` tách theo `\n` giữ nguyên `\r` nội bộ.
- `feature/assistant/impl/.../KiloFreeProvider.kt`: đã dùng đầy đủ các JSON safe accessor và `SseStreamReader`.
- `feature/assistant/impl/.../AiContracts.kt`, `GeminiAiLogicProvider.kt`, `RunManager.kt`: đã bảo toàn `ProviderTurnPart` + `thought_signature` khi replay tool call.
- `feature/assistant/impl/.../InlineDraftComposerCard.kt`: đã có mini composer sửa/lưu/gửi trực tiếp trong câu trả lời AI.
- `core/database/.../Daos.kt`: `ChatMessageEntity` lưu `stepsJson`, `citationsJson`, `pendingActionsJson`, `artifactsJson` dưới dạng JSON string (thêm field mặc định mới cho model JSON lồng nhau không cần migrate Room).

---

## 3. Cụm 1 — Engine & History (Đã duyệt)

### 3.1. `liveMessageId` in-place handoff + `answerNudge`
- **Vấn đề giải quyết:** Tránh nháy/mất vị trí khi tin nhắn streaming được ghi xuống Room và kết thúc run; xử lý trường hợp model suy luận/gọi tool xong nhưng trả về nội dung text rỗng.
- **Tham khảo:** `Core_Context__...__RunManager_b7c8e2a6.kt`, `Core_Context__...__AgentEngine_332afdc9.kt`.
- **File dự kiến sửa:**
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/RunManager.kt`
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/AssistantViewModel.kt`
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/AssistantUi.kt` (chỉ chỉnh key/merge nếu cần)
- **Thiết kế:**
  - Sinh sẵn `liveMessageId` khi bắt đầu lượt trợ lý; UI hợp nhất `messages` + `streamingMessage` theo `id` (cập nhật tại chỗ, không tạo item tạm rồi xoá/thêm item mới).
  - Thêm `answerNudge` giới hạn tối đa 1 lần/lượt khi stream kết thúc với `text` rỗng sau bước tool call hoặc suy luận, nhắc model trả lời ngắn gọn kết quả cho người dùng (không loop vô hạn).

### 3.2. `CompatHistory.normalize()` (chỉ chuẩn hoá request view)
- **Vấn đề giải quyết:** Một số provider (đặc biệt Kilo Free Gateway / OpenAI-compatible hoặc Gemini khi retry/cắt ngữ cảnh) lỗi 400 nếu lịch sử gửi lên chứa cặp `tool_call` / `tool_result` mồ côi hoặc sai thứ tự.
- **Tham khảo:** `History__...__CompatHistory_58a7f7ef.kt`.
- **File dự kiến thêm/sửa:**
  - Thêm `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/CompatHistory.kt` (pure Kotlin, dễ unit test).
  - Gọi `CompatHistory.normalize(request.messages)` ngay trước khi build payload trong `GeminiAiLogicProvider.kt` và `KiloFreeProvider.kt`.
- **Nguyên tắc:**
  - **Không sửa dữ liệu gốc trong Room DB** — chỉ lọc/ghép lại trên bản sao gửi tới LLM.
  - Bảo toàn `providerParts` (và `thought_signature`) của Gemini khi turn assistant hợp lệ.
  - Loại bỏ `TOOL` result không có `ASSISTANT.toolCalls` khớp phía trước; thêm placeholder kết quả lỗi hoặc loại bỏ tool call mồ côi ở cuối lịch sử.

### 3.3. Nâng cấp `HistoryCompactor` (tóm tắt theo chunk bằng LLM)
- **Vấn đề giải quyết:** `HistoryCompactor` hiện tại trong `AiContracts.kt` chỉ cắt ghép chuỗi thô (`.takeLast(14)` / `.take(260)`), dễ mất ngữ cảnh quan trọng trong hội thoại dài.
- **Tham khảo:** `History__...__HistoryCompactor_4c0b5adc.kt`.
- **File dự kiến sửa:**
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/AiContracts.kt` (giữ helper thuần xác định cửa sổ cắt `recentWindow` + `shouldCompact`).
  - Thêm `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/LlmHistoryCompactor.kt` hoặc mở rộng trong `RunManager.kt` (tách file để giữ `RunManager.kt` gọn).
- **Thiết kế:**
  - Chia các tin nhắn cũ thành chunk vừa ngân sách ký tự; gọi LLM hiện tại (không gắn tools) để cập nhật `compactSummary` nối tiếp `previousSummary`.
  - Nếu bị cắt bởi output budget hoặc lỗi định dạng, tự động chia đôi chunk (half-split fallback) và thử lại tối đa 1 tầng.
  - Nếu mạng lỗi/hết quota, fallback an toàn về tóm tắt rút gọn cục bộ hiện có (không làm hỏng lượt chat chính).

### 3.4. Công cụ tra cứu lịch sử chat + `ChatHistoryReceipt`
- **Vấn đề giải quyết:** Cho phép AI tìm lại cuộc trò chuyện cũ của **cùng tài khoản** và hiển thị thẻ receipt bấm được do app tự sinh (model không thể bịa `conversationId`/`messageId`).
- **Tham khảo:** `History__...__ChatRecallTools_4c636a02.kt`, `History__...__ChatHistoryReceipt_ac3ed4a1.kt`, `History__...__ChatHistoryCards_...kt`.
- **File dự kiến sửa/thêm:**
  - `core/model/src/main/kotlin/com/nexo/mailai/core/model/AiModels.kt`: thêm model `ChatHistoryReceipt` (JSON-serialized, có mặc định rỗng trên `ChatMessage` — **không cần migrate Room**).
  - `core/database/src/main/kotlin/com/nexo/mailai/core/database/Daos.kt`: thêm query tìm kiếm/gần đây giới hạn theo `accountId` trong `ChatDao`.
  - `feature/assistant/api/src/main/kotlin/com/nexo/mailai/feature/assistant/api/AssistantApi.kt`: bổ sung contract nếu cần cho search/recent/snippet.
  - `feature/assistant/impl/.../AssistantRepositoryImpl.kt` + `ToolExecutor.kt`: thêm 3 tool `READ_ONLY`:
    - `search_chats(query, limit)`
    - `recent_chats(limit)`
    - `read_chat_snippet(conversationId, messageId?, window?)`
  - `feature/assistant/impl/.../ChatDrawerAndParts.kt` + `AssistantUi.kt`: render thẻ `ChatHistoryReceipt` nhỏ gọn; bấm vào chuyển sang cuộc trò chuyện đó.
- **Bảo mật & Phạm vi:** Luôn lọc nghiêm ngặt `accountId == activeAccountId`; ID trên receipt lấy trực tiếp từ kết quả Room query, không nhận từ text do model sinh.

### 3.5. Hardening Provider (`GeminiAiLogicProvider` & `KiloFreeProvider`)
- **Tham khảo:** `GeminiProvider_db70c6a3.kt`, `OpenAiCompatProvider_f91eba46.kt` (chỉ học protocol-level rules; giữ nguyên Firebase AI Logic SDK, không chuyển sang REST API key).
- **`GeminiAiLogicProvider.kt` (Firebase AI Logic):**
  - **Chặn `providerCallId` mồ côi (`nativeCallIds`):** chỉ gắn `id` vào `FunctionResponsePart` khi `id` đó thực sự có mặt trong các `FunctionCallPart` đang replay của request hiện tại, tránh lỗi lệch ID 400.
  - **Model/provider-bound `providerParts`:** lưu kèm `providerId` + `modelId` nguồn cho `providerParts` (`AiContracts.kt` + `RunManager.kt`), chỉ replay `thoughtSignature` nguyên bản khi đúng model/provider tạo ra (tránh lỗi khi failover `gemini-4-hydrogen` → `gemini-3.5-flash-lite` hoặc chuyển sang Kilo Free).
  - **Không drop `LlmRole.SYSTEM` giữa lịch sử:** gộp các ghi chú hệ thống giữa hội thoại vào `systemPrompt` hoặc chuyển thành nội dung `user` hợp lệ thay vì bỏ qua im lặng (`LlmRole.SYSTEM -> i++`).
  - **Ổn định prefix/cache:** `tools.sortedBy { it.name }` trước khi tạo `Tool.functionDeclarations(...)`.
  - **Usage:** kiểm tra bytecode `firebase-ai:18.1.0` trước khi đọc thêm `thoughtsTokenCount` / `cachedContentTokenCount` (chỉ thêm nếu SDK hỗ trợ công khai).
- **`KiloFreeProvider.kt` (OpenAI-compatible SSE — sửa 4 bug tiềm ẩn thật):**
  - **Gộp `tool_calls` khi gateway đổi `id` mỗi fragment:** nếu fragment không có `name` mà call đang mở ở cùng `index` đã có `name`, nối tiếp vào entry đang mở thay vì mở entry mới rỗng `{}`.
  - **Gộp `LlmRole.SYSTEM` giữa lịch sử vào `system` message duy nhất ở index 0:** tránh lỗi 400 từ các chat template nghiêm ngặt (Qwen/vLLM/SGLang trên gateway miễn phí).
  - **Xóa sạch `toolAccumulators` & `indexToId` khi gặp lỗi giữa stream** (chunk chứa `error` hoặc `finish_reason == "error"`), đảm bảo không bao giờ chạy tool với `arguments` cụt.
  - **Đọc payload linh hoạt + cache:** hỗ trợ `delta.content` dạng `JsonArray` (mảng part có `text`), `function.arguments` dạng `JsonObject` snapshot (replace thay vì append), và `tools.sortedBy { it.name }`.

### Tiêu chí hoàn thành Cụm 1
- Stream dài không bị nháy khi chuyển từ trạng thái streaming sang persisted.
- Model gọi tool rồi trả rỗng tự được nudge đúng 1 lần.
- Không còn lỗi HTTP 400 do tool call mồ côi khi cắt ngữ cảnh/retry giữa Gemini & Kilo.
- Gemini chỉ gửi `FunctionResponsePart.id` nằm trong `nativeCallIds` và chỉ replay `thoughtSignature` đúng model nguồn.
- Kilo Free không tạo tool call rỗng khi gateway đổi `id` theo fragment, gộp đúng `system` về index 0, xóa accumulator khi stream lỗi, hỗ trợ `content` dạng mảng và `arguments` dạng object.
- Tool `search_chats`/`recent_chats`/`read_chat_snippet` chỉ trả dữ liệu thuộc đúng `accountId`, thẻ receipt bấm mở đúng hội thoại.
- `compile_applet` xanh + unit test cho `CompatHistory`, `HistoryCompactor`, và chunk parser của `KiloFreeProvider`.

---

## 4. Cụm 2 — Memory nâng cao + Receipt (Đã duyệt)

### 4.1. Mở rộng dữ liệu `AiMemoryItem` & Room schema
- **Tham khảo:** `Memory__...__MemoryPolicy_...kt`, `Memory__...__MemoryRepository_...kt`.
- **Kiểm tra schema bắt buộc trước khi code:**
  - `core/database/.../Entities.kt` hiện `AiMemoryEntity` có: `id`, `accountId`, `content`, `category`, `updatedAtMs`, `accessCount`.
  - **Phương án lưu trữ (sẽ chốt khi bắt đầu code):** Nâng `MailAiDatabase` từ `version = 1` lên `version = 2` kèm **Migration tường minh** (`ALTER TABLE ai_memories ADD COLUMN ...`) — không dùng destructive migration để tránh mất dữ liệu người dùng.
- **Các trường mở rộng đề xuất:**
  - `keywords: String = ""` (chuỗi từ khoá ngăn cách bằng dấu phẩy hoặc JSON array)
  - `triggerOnly: Boolean = false` (chỉ nạp khi câu hỏi khớp keyword, tránh làm loãng system prompt)
  - `folder: String = "general"` (hoặc giữ ánh xạ với `category` hiện có, tránh dư thừa trường)
  - `isPinned: Boolean = false` (không bị soft-disable khi chạm trần 400)
  - `isEnabled: Boolean = true` (soft-disable thay vì xoá cứng)
  - `lastUsedAtMs: Long = 0L` (tính suy giảm 30 ngày half-life decay)

### 4.2. Chính sách chấm điểm, chống trùng & Optimistic Update Guard
- **Tham khảo:** `Memory__...__MemoryPolicy_...kt`, `Memory__...__MemoryRepository_...kt`, `Memory__...__MemoryTools_...kt`.
- **File dự kiến thêm/sửa:**
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/AiContracts.kt` (hoặc tách `MemoryPolicy.kt`).
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/ToolExecutor.kt`.
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/AssistantRepositoryImpl.kt`.
- **Thiết kế:**
  - **Xếp hạng liên quan:** kết hợp khớp `keywords`/nội dung + `MemoryUse` với suy giảm theo **chu kỳ bán rã 30 ngày** (`lastUsedAtMs`) + ưu tiên mục `isPinned`; chỉ đưa mục `isEnabled == true` vào prompt (và `triggerOnly` chỉ vào khi khớp truy vấn).
  - **Giới hạn 400 mục/tài khoản:** khi vượt ngưỡng, tự động **soft-disable** mục cũ nhất không ghim (`isPinned == false`), không xoá cứng để người dùng xem lại/bật lại được.
  - **Chống trùng gần giống (`similar()`):** kiểm tra độ tương đồng chuẩn hoá trước khi tạo mới, gợi ý cập nhật thay vì nhân bản.
  - **`previous_text` optimistic update guard:** tool cập nhật memory bắt buộc truyền `previous_text` khớp nội dung hiện tại để tránh ghi đè nhầm khi nội dung đã thay đổi.
  - **Gom nhóm / Consolidation digest (tùy chọn nhỏ trong Cụm 2):** hỗ trợ gộp bản ghi trùng ý nhưng **giữ nguyên bản gốc** ở trạng thái tắt (`isEnabled = false`) để có thể hoàn tác.

### 4.3. `ChatMemoryReceipt` pill trong câu trả lời AI
- **Tham khảo:** `History__...__ChatMemoryReceipt_...kt`.
- **File dự kiến sửa:**
  - `core/model/.../AiModels.kt`: thêm `ChatMemoryReceipt` (lưu JSON trong `ChatMessage`, không thêm migration ngoài bảng `ai_memories`).
  - `feature/assistant/impl/.../ToolExecutor.kt` + `RunManager.kt`: mỗi khi tool `remember` / cập nhật memory thành công, gắn receipt thật từ DB (`memoryId`, `action`, `snippet`).
  - `feature/assistant/impl/.../ChatDrawerAndParts.kt` + `AssistantUi.kt`: hiển thị pill nhỏ gọn dưới/trong câu trả lời AI; bấm vào mở hộp thoại xem nhanh / **Sửa** / **Xoá** hoặc **Tắt** trực tiếp memory đó.

### 4.4. Backup / Restore JSON cho Memory trong Cài đặt
- **Tham khảo:** `Memory__...__MemoryBackup_...kt`.
- **File dự kiến sửa:**
  - `feature/settings/impl/src/main/kotlin/com/nexo/mailai/feature/settings/impl/SettingsUi.kt` (tách `MemorySection.kt` nếu `SettingsUi.kt` vượt ~400 dòng).
  - `feature/assistant/api/.../AssistantApi.kt` & `AssistantRepositoryImpl.kt`: hàm `exportMemoriesJson(accountId)` và `importMemoriesJson(accountId, jsonString)` có kiểm tra version schema, giới hạn 400 mục, chống trùng và báo số mục thêm/bỏ qua/lỗi rõ ràng.
- **Lưu trữ không xin quyền rộng:** Dùng Android Storage Access Framework (`ActivityResultContracts.CreateDocument` / `OpenDocument`), tuân thủ Google Play Policy.

### Tiêu chí hoàn thành Cụm 2
- Migration Room v1 → v2 giữ nguyên dữ liệu cũ.
- `triggerOnly` không rò vào prompt khi không liên quan; soft-disable hoạt động đúng ở trần 400 mục và không đụng mục `isPinned`.
- Tool update memory từ chối khi `previous_text` không khớp.
- Pill `ChatMemoryReceipt` hiển thị và sửa/xoá/tắt được trực tiếp trong luồng chat.
- Xuất/nhập JSON hoạt động theo từng tài khoản, từ chối file sai định dạng an toàn.
- `compile_applet` xanh + unit test cho `MemoryPolicy` (decay, `similar()`, soft-disable cap, backup codec).

---

## 5. Cụm 3 — Task, Todo, Hàng chờ & Nhắc việc từ email (Đã duyệt)

### 5.1. `TodoStore` + tool `todo_write` + `TodoPrompt` + `FloatingTaskPill`
- **Mục tiêu:** Khi AI xử lý yêu cầu nhiều bước (tổng hợp nhiều thư, phân loại, tạo nhiều bản nháp), AI tự lập và cập nhật checklist tiến độ theo từng vòng tool, hiển thị thành pill nổi gọn ngay phía trên khung nhập trong Chat (dùng Compose `Popup` nội bộ app, **không** cần quyền `SYSTEM_ALERT_WINDOW`).
- **Tham khảo:** `TodoStore_1f64568e.kt`, `TodoPrompt_96f68e2e.kt`, `TodoWriteTool.kt_495fe672.txt`, `FloatingTaskPill_e5f2737c.kt`, `UI_Integration_Excerpts.kt_2472fe32.txt`.
- **Chi tiết thiết kế đã đối chiếu với MailAI:**
  - **`todo_write` schema & tolerant parser (`TodoWriteTool`):** Tham số `todos` khai báo kiểu `string` (JSON array `[{"content": "...", "status": "pending|in_progress|completed"}]`) — tương thích trực tiếp với `GeminiAiLogicProvider.toFunctionDeclaration()` (vì `array` hiện chỉ map sang `Schema.array(Schema.string())`) đồng thời vẫn nhận nếu model trả `JsonArray`. Hỗ trợ **tolerant parser** (strict JSON trước, regex fallback khi thiếu dấu phẩy) và chuẩn hoá alias (`done`/`finished` → `COMPLETED`; `active`/`started`/`working`/`doing` → `IN_PROGRESS`; `waiting`/`todo` → `PENDING`). Đặt `isReadOnly = false` để chạy tuần tự cùng thứ tự lượt tool.
  - **`TodoStore` + lọc theo `owner`:** `RunManager` gọi `todoStore.beginRun(conversationId)` ở đầu lượt chạy mới để xóa list cũ; `AssistantViewModel` dùng `combine(todoStore.todos, todoStore.owner, activeConversationId)` chỉ phát `todos` khi `owner == activeConversationId` (chống rò giữa các hội thoại).
  - **`TodoPrompt` & `roundsWithoutUpdate`:** `RunManager` đếm số vòng tool không gọi `todo_write`; khi `roundsWithoutUpdate >= 3` và còn mục chưa xong, `TodoPrompt.format(items, roundsWithoutUpdate)` tự chèn nhắc tiến độ vào prompt vòng kế tiếp.
  - **`FloatingTaskDock` & `FloatingTaskPill`:** Neo bằng `Box(Modifier.fillMaxWidth().height(0.dp))` ngay phía trên `ComposerInputLayout` (ẩn khi bàn phím IME mở, hỗ trợ `BackHandler` khi đang mở panel, tự bung 5s khi tạo list mới, bounce/thông báo mục vừa xong, tự ẩn sau 3.5s khi hoàn thành hết; dùng M3 shapes & progress indicator chuẩn đang có sẵn trong `:core:designsystem` của MailAI).
- **File dự kiến thêm/sửa:**
  - `core/model/.../AiModels.kt`: thêm `TodoItem(content, status: PENDING | IN_PROGRESS | COMPLETED)` (và tùy chọn `showTodoPill: Boolean = true` trong `AppPreferences`).
  - `feature/assistant/impl/src/main/kotlin/com/nexo/mailai/feature/assistant/impl/TodoStore.kt` (**mới**): `TodoStore`, `TodoPrompt`, `TodoParser`.
  - `feature/assistant/impl/.../ToolExecutor.kt` + `RunManager.kt`: thêm tool `todo_write`, `beginRun`, đếm `roundsWithoutUpdate`.
  - `feature/assistant/impl/.../FloatingTaskPill.kt` (**mới**) + `AssistantViewModel.kt` + `AssistantUi.kt`: lọc `owner == conversationId` và gắn `FloatingTaskDock` trên composer.

### 5.2. `TaskControl` / `RunRecovery` & `RecoveryLedger` (Chống gián đoạn & lặp thao tác ghi)
- **Mục tiêu:** Nếu app bị tắt/gián đoạn giữa lượt chạy nhiều tool, người dùng thấy thẻ **Tác vụ bị gián đoạn — Tiếp tục**; khi tiếp tục, các thao tác ghi đã thành công trước đó (`create_draft`, `set_thread_flags`, `send_email`, `trash_threads`) tuyệt đối **không** bị chạy lại lần 2.
- **Tham khảo:** `TaskControl_61156279.kt`, `TaskControls_aeed47fd.kt`.
- **File dự kiến thêm/sửa:**
  - `core/model/.../AiModels.kt` & `core/database/.../Entities.kt` (gộp trường trạng thái task trên `ChatConversationEntity` trong cùng lần migrate v1 -> v2 với Cụm 2 để chỉ migrate DB **1 lần duy nhất**): `taskStatus` (`idle`/`running`/`paused`/`interrupted`), `taskPauseReason`.
  - `feature/assistant/impl/.../RunRecovery.kt` (**mới**):
    - Đóng `toolCall` mồ côi thành kết quả `"Interrupted: outcome unknown..."` khi khôi phục.
    - `RecoveryLedger`: đối chiếu chữ ký `(toolName, normalizedArgs)` của các lần ghi đã thành công trước khi ngắt để trả về kết quả đã xong thay vì gọi Gmail API lần nữa.
  - `feature/assistant/impl/.../ChatDrawerAndParts.kt` + `AssistantUi.kt`: thêm `TaskProgressCard` (tự ẩn khi `isRunning` hoặc lỗi hết quota, có dialog **Chi tiết** cuộn được, nút **Tiếp tục** / **Đóng**).

### 5.3. `MessageQueueCard` mở rộng (Quản lý hàng chờ tin nhắn)
- **Mục tiêu:** Thay dải chip `"Hàng chờ: ..."` đơn giản hiện tại trong `AssistantUi.kt` bằng card thu gọn/mở rộng được.
- **Tham khảo:** `TaskControls_aeed47fd.kt` (`MessageQueueCard`), `TaskControl_61156279.kt` (`withEditedText`).
- **File dự kiến sửa:**
  - `core/database/.../Daos.kt` + `feature/assistant/api/.../AssistantApi.kt` + `AssistantRepositoryImpl.kt` + `AssistantViewModel.kt`: thêm thao tác `editQueuedMessage` (rỗng thì tự xoá khỏi hàng chờ), `moveQueuedMessage` (đổi thứ tự `createdAtMs`), `sendQueuedNow` (ngắt mềm hoặc ưu tiên xử lý ngay sau bước hiện tại).
  - `feature/assistant/impl/.../ChatDrawerAndParts.kt` + `AssistantUi.kt`: card hàng chờ cho phép **Sửa nội dung**, **Đẩy lên/xuống**, **Gửi ngay**, **Xoá**.

### 5.4. Nhắc việc từ email (`reminder_set`, `reminder_list`, `reminder_cancel`)
- **Mục tiêu:** Cho phép AI đặt lời nhắc từ nội dung email (ví dụ *"nhắc tôi trả lời báo giá lúc 9h sáng mai"*), hiển thị thông báo cục bộ trên máy đúng giờ tương đối.
- **Tham khảo:** `Task_Todo__...__ReminderTools_721a4ffb.kt`.
- **Tuân thủ Play Policy & Creator Program:**
  - Chỉ xin quyền runtime chuẩn `POST_NOTIFICATIONS` (Android 13+) khi người dùng duyệt tạo lời nhắc lần đầu; dùng `WorkManager` / `AlarmManager` không chính xác (`setAndAllowWhileIdle` hoặc `WorkManager` one-time/periodic) — **không** khai báo `USE_EXACT_ALARM` hay `SYSTEM_ALERT_WINDOW`.
  - Mọi lệnh `reminder_set` **bắt buộc** đi qua thẻ phê duyệt (`PendingAction`, tier `SENSITIVE` hoặc `LIGHT_WRITE` bắt buộc xác nhận) để email chứa prompt injection không thể tự cài lời nhắc ẩn.
- **File dự kiến thêm/sửa:**
  - `app/src/main/AndroidManifest.xml`: khai báo `POST_NOTIFICATIONS` (runtime request trong Compose khi cần).
  - `core/database/...`: bảng `reminders` (gộp chung trong migration v1 -> v2) + `ReminderDao`.
  - `feature/assistant/impl/.../ReminderScheduler.kt` (**mới**, dùng `NotificationCompat` + `WorkManager`/`BroadcastReceiver`) + `ToolExecutor.kt` (thêm `reminder_set`, `reminder_list`, `reminder_cancel`; bỏ `alarm_set`/`timer_set` & `AutomationTools`).

### Tiêu chí hoàn thành Cụm 3
- `todo_write` cập nhật `FloatingTaskPill` đúng theo từng conversation (không rò giữa các chat).
- Khi kill app giữa lúc chạy, mở lại hiện `TaskProgressCard` và `RecoveryLedger` ngăn không gửi/xoá/tạo nháp lặp lại.
- `MessageQueueCard` sửa, đổi vị trí, gửi ngay, xoá tin chờ hoạt động mượt.
- `reminder_set` luôn hiện thẻ duyệt trước khi lưu và bắn thông báo cục bộ khi tới hạn (kể cả trạng thái từ chối quyền `POST_NOTIFICATIONS` được báo rõ).
- `compile_applet` xanh + unit test cho `RecoveryLedger`, `TodoPrompt`, và bộ giải mã thời gian `ReminderTime`.

---

## 6. Backlog tùy chọn (chưa duyệt — chỉ làm nếu người dùng yêu cầu thêm)

- `MemoryMap` (trực quan hoá cụm trí nhớ trong Cài đặt)
- BM25 `SearchPassages` (xếp hạng tìm kiếm cục bộ tốt hơn)

---

## 7. Thứ tự thực hiện dự kiến (khi có lệnh bắt đầu)

1. Chốt yêu cầu bổ sung (nếu có) từ người dùng.
2. Triển khai **Cụm 1** (Engine, History, Provider hardening) → cập nhật `docs/CODEBASE_MAP.md` → `compile_applet` & unit test.
3. Thực hiện **1 lần migration Room v1 → v2** dùng chung cho **Cụm 2** (`ai_memories` mở rộng) và **Cụm 3** (`chat_conversations` task fields + bảng `reminders`).
4. Triển khai **Cụm 2** (Memory nâng cao, `ChatMemoryReceipt`, Backup/Restore JSON) → `compile_applet` & unit test.
5. Triển khai **Cụm 3** (`TodoStore` + `FloatingTaskPill`, `RunRecovery` + `RecoveryLedger`, `MessageQueueCard`, Reminders) → cập nhật `docs/CODEBASE_MAP.md` → `compile_applet` & unit test.
6. Báo kết quả ngắn gọn và danh sách kiểm tra thực tế trên thiết bị.

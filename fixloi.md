# Theo dõi sửa lỗi hiệu năng & cuộn chat khi AI trả lời (`fixloi.md`)

> **Trạng thái:** `Đã hoàn tất sửa lỗi & bổ sung tính năng — Đã compile & test unit đạt (chờ kiểm chứng thực tế trên máy ảo/thiết bị với chat dài)`

---

## 1. Mô tả vấn đề
1. **Khó vuốt đọc chat khi AI đang trả lời:** Vuốt lên để đọc phần trên hoặc tin nhắn cũ bị giật ngược xuống cuối, cảm giác khựng tay.
2. **ANR (Application Not Responding) khi AI trả lời dài, đặc biệt có hiển thị code/JSON:** Main Thread bị nghẽn kéo dài (lộ rõ trên máy ảo và vẫn gây giật/ANR trên máy thật nếu block code dài).
3. **Mất hồi âm khi đoạn chat đã dài:** Tin nhắn người dùng được gửi và hiển thị bình thường, nhưng không có phản hồi AI, không có thẻ báo lỗi hay thẻ tác vụ gián đoạn, và thanh nhập quay về trạng thái rảnh (icon micro).
4. **Thiếu trạng thái gửi & nút sao chép ở tin nhắn người dùng:** Bong bóng tin nhắn người dùng hiện chỉ có nút *Sửa câu hỏi* (`Icons.Outlined.Edit`), chưa có nút *Sao chép* (`Copy`) và chưa hiển thị trạng thái `Đang gửi…` / `Đã gửi` nên người dùng khó biết tin nhắn đang chờ xử lý hay đã hoàn tất gửi.
5. **Model suy luận dài nhưng không ra câu trả lời & chờ suy nghĩ xong mới thấy chữ:** Khi dùng reasoning model (như Nemotron 3.5 S / Gemini Thinking), lúc đang suy nghĩ chỉ thấy `"Đang suy luận…"` đóng kín nên tưởng không stream trực tiếp; nếu suy luận tiêu hết token thì kết thúc im lặng không có câu trả lời lẫn thẻ báo lỗi.
6. **Câu trả lời dài bị cắt giữa chừng gây gián đoạn:** Giới hạn `maxOutputTokens = 4096` và timeout tổng 25s–35s trên toàn bộ stream Gemini làm câu trả lời dài bị cắt ngang giữa câu.

---

## 2. Nguyên nhân gốc (đã kiểm chứng trên code)

### 2.1. Logic auto-scroll đánh nhau với thao tác vuốt (`AssistantUi.kt:165–176`)
- `isNearBottom` đang dùng điều kiện `lastVisible >= total - 2`:
  - Khi tin nhắn AI dài hơn 1 màn hình, người dùng vuốt lên xem phần đầu câu trả lời hoặc tin nhắn user trước đó (`total - 2`) vẫn bị tính là `isNearBottom == true`.
- `LaunchedEffect(displayMessages.size, state.streamingMessage?.content?.length)` không kiểm tra `listState.isScrollInProgress` và không có cờ `autoFollowBottom`:
  - Mỗi **80ms** (`RunManager.kt:907`), `content.length` tăng -> `LaunchedEffect` hủy coroutine cũ và gọi lại `listState.animateScrollToItem(displayMessages.lastIndex)`.
  - `animateScrollToItem` giành quyền cuộn (`MutatePriority.Default`), ngắt ngang thao tác kéo của ngón tay và liên tục kéo giật về cuối.
- `animateScrollToItem(displayMessages.lastIndex)` nhắm vào đỉnh (top) item cuối thay vì bám đáy thực sự (`!listState.canScrollForward`), gây rung/giật khi item cuối cao hơn viewport.

### 2.2. Nút cổ chai Main Thread gây khựng & ANR khi trả lời dài / có code (`RichMarkdownRenderer.kt`, `SyntaxHighlighter.kt`, `RunManager.kt`)
- **Lỗi $O(N^2)$ trong `SyntaxHighlighter.kt:105`:** Với mỗi chuỗi `"..."` trong JSON/code, lệnh `code.drop(j).trimStart().startsWith(":")` cắt & cấp phát lại toàn bộ phần chuỗi phía sau, làm bùng nổ bộ nhớ/CPU trên Main Thread khi code/JSON dài hoặc ít xuống dòng, hay khi bấm *"Xem thêm"*.
- **Re-parse & Re-highlight từ đầu mỗi 80ms (`RunManager.kt:907`, `RichMarkdownRenderer.kt:116–119, 375`):** `emitSoon()` bắn state mỗi 80ms (~12.5 lần/giây); mỗi nhịp đều chạy lại `parseMarkdownBlocks`, tính lại `parseInlineMarkdown(...)` (nhiều chỗ chưa bọc `remember`), hủy/tạo lại `checkedOverrides`, và chạy `SyntaxHighlighter.highlight(...)` liên tục trên Main Thread.
- **1 tin nhắn = 1 item khổng lồ trong `LazyColumn` + `SelectionContainer` (`RichMarkdownRenderer.kt:150`, `AssistantUi.kt:466`):** Toàn bộ câu trả lời (text + bảng + nhiều block code) nằm chung một `Column` trong `SelectionContainer`, nên Compose không ảo hóa từng đoạn và phải **re-measure toàn bộ 100% nội dung + hàng trăm `SpanStyle`** mỗi 80ms. Khi 1 frame > 80ms, khung hình dồn ứ gây **ANR**.

### 2.3. Mất hồi âm im lặng khi đoạn chat đã dài (`RunManager.kt`, `AssistantRepositoryImpl.kt`, `NetworkModule.kt`)
- **Lỗi `watchdog` hủy coroutine trước khi lưu kết quả/lỗi (`RunManager.kt:919–941, 1296–1318, 652–667`):** Khi phản hồi bị treo quá `stallTimeoutSeconds`, `watchdog` gán `providerError` rồi gọi `activeJobs[conversationId]?.cancel()`. Khối `catch (e: CancellationException)` ở dòng `1296` cho chạy tiếp xuống dòng `1305` (`saveMessageAny(accountId, finalMsg)`), nhưng coroutine đang ở trạng thái **cancelled** nên `withContext(dispatchers.io)` trong `AssistantRepositoryImpl.upsertMessage` (`AssistantRepositoryImpl.kt:204`) lập tức ném `JobCancellationException` trước khi kịp ghi `finalMsg` và cập nhật `updatedConv` (`RunManager.kt:1318`). Sau đó `startTurn` (`RunManager.kt:655`) nuốt im `CancellationException`, xóa `_runs` (trả lại nút micro), còn `taskStatus` kẹt ở `"running"` nên `TaskProgressCard` (`ChatReceiptsAndQueue.kt:321–324`) cũng không hiện.
- **Nén lịch sử ở đoạn chat dài chạy trước `emitSoon` và ngoài `watchdog` (`RunManager.kt:720–727, 914`, `AiContracts.kt:317–323`):** Khi chat vượt `HistoryCompactor.shouldCompact(allMessages)` (`>= 12` tin nhắn hoặc `> 12.000` ký tự hoặc `>= 14.000` token ước tính), **mọi lượt mới** đều chạy lại `LlmHistoryCompactor.summarizeWithLlm(...)` đồng bộ trước khi gọi `emitSoon(force = true)` (dòng `914`) và trước khi bật `watchdog` (dòng `919`), trên `sseClient` có `readTimeout = 0` (`NetworkModule.kt:65`). Trong lúc chờ nén, UI vẫn hiện nút micro (không shimmer, không nút Dừng).
- **Vùng ngoài `try/catch` & `SupervisorJob` nuốt ngoại lệ (`RunManager.kt:83, 652–667, 703–948, 1304–1318`):** `try/catch` chỉ bọc đoạn `949–1295` (và chỉ bắt `Exception`, bỏ lọt `Throwable`/`Error` từ dòng `1135`). Bất kỳ lỗi nào ở phần chuẩn bị hoặc lưu DB đều bị `SupervisorJob` làm rớt im lặng mà không lưu bong bóng báo lỗi.

### 2.4. Bong bóng tin nhắn người dùng thiếu trạng thái gửi & nút Copy (`AssistantUi.kt:1011–1037`)
- Nhánh `if (isUser)` trong `ChatMessageBubble` hiện chỉ render hộp văn bản và một `IconButton(Edit)` ở bên dưới; chưa có nút sao chép (`Icons.Outlined.ContentCopy`) và chưa hiển thị nhãn trạng thái (`Đang gửi…` khi lượt của tin nhắn đó đang chạy / `Đã gửi` khi đã hoàn tất hoặc đã lưu).

### 2.5. Suy luận dài không ra câu trả lời, mất cảm giác stream trực tiếp & cắt câu trả lời dài (`AiContracts.kt`, `KiloFreeProvider.kt`, `GeminiAiLogicProvider.kt`, `RunManager.kt`, `GmailRichCards.kt`)
- **Chờ suy luận xong mới thấy chữ:** Reasoning model xuất chuỗi suy nghĩ trước rồi mới xuất `content`; `ReasoningBlock` mặc định thu gọn hoàn toàn, còn `GeminiAiLogicProvider` bỏ qua `part.isThought` nên UI đứng im `"Đang nghĩ…"` suốt pha suy luận.
- **Suy luận hết token không ra đáp án:** `maxOutputTokens = 4096` dùng chung cho cả reasoning và câu trả lời; `RunManager` chỉ chạy `answerNudges` khi trước đó có gọi tool (`steps.isNotEmpty() || last == TOOL`), bỏ lọt lượt chat thường khiến DB lưu tin nhắn `content = ""`, `errorMessage = null`.
- **Cắt ngang câu trả lời dài:** `GeminiAiLogicProvider` dùng `withTimeout(25_000L)` trên tổng thời gian stream thay vì idle timeout giữa các chunk (cắt chết stream đang chạy quá 25s), và cả Gemini lẫn Kilo đều chưa xử lý `MAX_TOKENS` / `finish_reason = "length"` để tự nối tiếp câu trả lời.

---

## 3. Kế hoạch khắc phục
- [x] **Tách trạng thái `autoFollowBottom` thông minh (`AssistantUi.kt`):**
  - Tắt `autoFollowBottom` ngay khi người dùng bắt đầu cuộn lên (`listState.isScrollInProgress` hoặc người dùng kéo rời đáy).
  - Xác định "đang ở sát đáy" dựa trên khoảng cách pixel thực tế ở cuối item cuối (`canScrollForward == false` hoặc vượt đáy `<= 32.dp`) thay vì `lastVisible >= total - 2`.
  - Bật lại `autoFollowBottom` khi người dùng tự cuộn về sát đáy, bấm nút tròn cuộn xuống cuối (`KeyboardArrowDown`), hoặc vừa gửi tin nhắn mới.
  - Khi đang `autoFollowBottom && !listState.isScrollInProgress`, cuộn bám đáy mượt (`scrollToItem(lastIndex, Int.MAX_VALUE)`) thay vì hủy/chạy lại `animateScrollToItem` mỗi 80ms.
- [x] **Loại bỏ nghẽn $O(N^2)$ & giảm tải Main Thread khi render code/Markdown dài:**
  - `SyntaxHighlighter.kt`: Bỏ `code.drop(j)...`, thay bằng quét chỉ số `index` $O(1)$ và giới hạn độ dài tối đa được highlight (`MAX_HIGHLIGHT_CHARS = 12_000`, phần vượt ngưỡng vẫn giữ nguyên văn bản mono thuần).
  - `RichMarkdownRenderer.kt`: Khi `isStreaming == true`, tạm bỏ `SelectionContainer` (chỉ bật khi stream xong để chọn/copy) và chỉ chạy `SyntaxHighlighter` cho block đã đóng/sau khi stream xong; bọc `remember` cho `parseInlineMarkdown(...)` và dùng `messageKey` ổn định cho `checkedOverrides`.
  - `RunManager.kt`: Co giãn chu kỳ `emitSoon()` theo độ dài nội dung (`80ms` lúc ngắn, `180ms` từ `1.500` ký tự, `260ms` từ `4.000` ký tự) để tránh dồn frame UI.
- [x] **Sửa triệt để lỗi mất hồi âm ở đoạn chat dài (`RunManager.kt`, `LlmHistoryCompactor.kt`):**
  - Tách cô lập tác vụ lượt chạy qua `executeWithStallWatchdog` (hủy child job khi `watchdog` timeout thay vì hủy coroutine cha) + bọc lưu `finalMsg` & `updatedConv` trong `withContext(NonCancellable)` để **luôn** hiện thẻ lỗi/trạng thái gián đoạn thay vì bị `JobCancellationException` nuốt mất; sửa race condition xóa nhầm job mới trong `startTurn`.
  - Bọc toàn bộ phần xử lý trong `executeTurnInternal` (sau khi lưu `userMsg`) bằng `try/catch (Throwable)` (trừ `CancellationException` do user dừng) và thêm tầng phòng thủ cuối trong `startTurn` để không bao giờ chết im lặng.
  - Đẩy `emitSoon(force = true)` lên ngay đầu lượt (trước khi nén lịch sử) để UI chuyển sang trạng thái đang xử lý ngay lập tức; đặt timeout `20s` cho `LlmHistoryCompactor.summarizeWithLlm` với fallback cục bộ an toàn khi quá hạn.
- [x] **Bổ sung trạng thái `Đang gửi` / `Đã gửi` và nút `Copy` cho tin nhắn người dùng (`AssistantUi.kt`, `RunManager.kt`, `AssistantViewModel.kt`):**
  - Trong `ChatMessageBubble` (`if (isUser)`), thêm nút `Copy` (`Icons.Outlined.ContentCopy` với tick `Icons.Outlined.Check` phản hồi khi vừa chép + `48.dp` touch target) cạnh nút *Sửa câu hỏi*.
  - Hiển thị chỉ báo trạng thái gọn phía dưới bong bóng người dùng: `Đang gửi…` khi tin nhắn là tin nhắn user cuối đang chuẩn bị trước khi gửi (`isRunning && !isSentToModel`), và chuyển sang `Đã gửi` ngay khi yêu cầu đã gửi tới mô hình (`isSentToModel == true`) hoặc mô hình bắt đầu trả lời/streaming.
- [x] **Sửa lỗi suy luận dài không ra câu trả lời, hiển thị stream suy nghĩ trực tiếp & chống cắt câu trả lời dài (`AiContracts.kt`, `KiloFreeProvider.kt`, `GeminiAiLogicProvider.kt`, `RunManager.kt`, `GmailRichCards.kt`):**
  - Tăng mặc định `maxOutputTokens` từ `4096` lên `8192` (tự hạ `4096`/`2048` nếu model free trên Kilo từ chối 8192 bằng HTTP 400); thêm `StreamEvent.Truncated("length")` cho `finish_reason == "length"` (Kilo) và `MAX_TOKENS` (Gemini).
  - Trên `KiloFreeProvider`: hỗ trợ `reasoning_details` lẫn stream tách `<think>...</think>` thành `ReasoningDelta` (không trộn lẫn vào `roundText`), bổ sung `contextWindowFor` cho `ContextOverflow`, và bọc stream bằng `runStreamWithIdleTimeout` (`35s`) + retry `IOException` khi kết nối model free bị rớt trước khi ra chữ.
  - Trên `GeminiAiLogicProvider`: phát `StreamEvent.ReasoningDelta` cho `part.isThought` và thay `withTimeout(25s)` toàn stream bằng watchdog `runStreamWithIdleTimeout` (reset theo từng chunk để câu trả lời dài không bị ngắt ở 25s, chỉ failover nếu treo hoặc suy luận quá 25s không ra output).
  - Trên `RunManager` (`TurnResponseRecovery`): tự động nối tiếp tối đa 2 lần với `disableThinking = true` nếu model suy luận xong chưa xuất chữ (kể cả lượt không gọi tool) hoặc bị cắt giữa chừng do `length`/`MAX_TOKENS`; nếu vẫn rỗng thì gắn lỗi `"Phản hồi chưa hoàn tất"` để hiện thẻ **Thử lại / Chuyển sang Gemini**.
  - Trên `ReasoningBlock`: hiển thị dòng xem trước suy luận live (tối đa 2 dòng) + số ký tự trong lúc đang suy nghĩ trước khi có chữ trả lời, rồi tự gọn lại khi câu trả lời bắt đầu stream.
- [x] **Kiểm chứng:** `compile_applet` + unit test cho `executeWithStallWatchdog`, `LlmHistoryCompactor` timeout fallback, `SyntaxHighlighter` trên payload JSON lớn, `TurnResponseRecovery`, `KiloChunkParser` (`reasoning_details`, `<think>` tách chunk & `finish_reason = "length"`), và `runStreamWithIdleTimeout` đã xanh; *(còn kiểm chứng runtime trên chat dài với máy ảo/thiết bị thực).*

# MailAI — Danh sách triển khai nâng cấp (task.md)

> Đối chiếu trực tiếp từ `public/assets/aistudio/nangcap__1__6dea9716.md`.
> **Bỏ qua theo yêu cầu:** Mục 2.3 (Google Calendar).
> Trạng thái: `[ ]` Chưa làm · `[-]` Đang làm · `[x]` Hoàn thành · `[~]` Bỏ qua

## 1. Nâng cấp tính năng App
- [x] **1.1** Nhận thông báo email mới & đồng bộ nền thông minh (`MailSyncWorker` + `WorkManager` + chỉ Wi-Fi + bỏ qua `PROMOTIONS` + VIP/quan trọng + cấu hình trong Settings)
- [x] **1.2** Tải xuống & xem trước tệp đính kèm ngay trong App (endpoint `getAttachment`, decode Base64URL sang cache, preview ảnh/PDF/text trong `ThreadImpl`, lưu Downloads qua MediaStore/SAF, chia sẻ nhanh qua `FileProvider`)
- [x] **1.3** Đặt lại lời nhắc sau khi khởi động lại thiết bị (`BootReceiver` + `RECEIVE_BOOT_COMPLETED`), Unit Test cho `ReminderTime.resolveTriggerAtMs` và `GmailMimeCodec` *(Lưu ý: ghim 40-char SHA cho GitHub Actions cần truy cập remote GitHub để lấy SHA thật; không tạo SHA giả)*
- [x] **1.4** Dọn dẹp hộp thư: One-tap Unsubscribe (`List-Unsubscribe` / `List-Unsubscribe-Post`), Bulk Actions trong Inbox (`archive`, `mark_read`, `trash`, gắn nhãn), Undo Snackbar (hoàn tác swipe & bulk)
- [x] **1.5** Quick Replies & Email Templates (bảng Room theo `accountId`, thanh gợi ý ở `ThreadImpl`, chèn mẫu ở `ComposeImpl`, quản lý trong Settings)
- [x] **1.6** Quy tắc lọc tự động cục bộ (`LocalRuleEntity`, điều kiện `from`/`subject` → gắn nhãn/sao/đã đọc/lưu trữ, chạy sau khi sync)
- [x] **1.7** Widget màn hình chính (`MailAiWidgetProvider`: số thư chưa đọc, 3 tiêu đề quan trọng nhất, nút tắt mở `MainTab.CHAT`)

## 2. Nâng cấp tính năng Chatbot
- [x] **2.1** Mở rộng công cụ quản lý nhãn (`apply_label`, `remove_label`, `create_label` ở tầng `LIGHT_WRITE`)
- [x] **2.2** Đọc & tóm tắt tệp đính kèm (`read_attachment` ở tầng `READ_ONLY`, trích xuất TXT/CSV/HTML/PDF cơ bản)
- [~] **2.3** Tích hợp Google Calendar (`calendar_create_event`) — *Bỏ qua theo yêu cầu người dùng*
- [x] **2.4** Thao tác hàng loạt có kiểm soát (`batch_email_action(query, action, maxCount)` trả về 1 `PendingAction` xem trước tổng số + tối đa 5 tiêu đề mẫu)
- [x] **2.5** Nhập liệu giọng nói (`SpeechRecognizer` tiếng Việt kèm xin quyền `RECORD_AUDIO`) & đọc to câu trả lời (`TextToSpeech`)
- [x] **2.6** Gợi ý câu hỏi theo ngữ cảnh (Contextual Quick Chips sau mỗi câu trả lời AI via `FollowUpSuggester`)
- [x] **2.7** Auto-fallback giữa các AI provider (`GeminiAiLogicProvider` → `KiloFreeProvider` khi lỗi 429/quota/mạng tạm thời kèm thông báo UI) & thống kê sử dụng trong Settings (lượt gọi tool, web search calls, cache hit %, fallback switches)

## 3. Nâng cấp UI Chat (`feature/assistant/impl`)
- [x] **3.1** Nâng cấp Empty State thành "Command Center" động (lưới thẻ gợi ý theo nhóm, dữ liệu hộp thư thật, lời chào theo buổi)
- [x] **3.2** Render Markdown chuyên nghiệp (Table, Code block có Copy + monospace, blockquote, checklist tương tác, `SelectionContainer`)
- [x] **3.3** Thanh hành động nhanh dưới mỗi bong bóng AI (Copy, Chuyển thành bản nháp email, Đọc to TTS, Regenerate, Feedback Thích/Chưa tốt, Ghim, Rẽ nhánh, Xuất)
- [x] **3.4** Sửa auto-scroll (chỉ tự cuộn khi gần đáy) & thêm nút nổi "Cuộn xuống cuối"
- [x] **3.5** Đính kèm ngữ cảnh linh hoạt trong `ComposerInputLayout` (nút `+` mở bottom sheet: email thread, ảnh/PDF, nhãn Gmail; hiển thị chip phía trên ô nhập)
- [x] **3.6** Gom nhóm bước suy luận / tool calls (Collapsible Thinking Trace bar + timeline + `ToolDetailBottomSheet` thay `AlertDialog`)
- [x] **3.7** Tối ưu thanh personalization & `/btw` (`horizontalScroll`, pill chip đồng bộ M3, badge số câu hỏi phụ trên `/btw`)
- [x] **3.8** Micro-interaction & trạng thái streaming sống động (thanh tiến trình chờ token đầu, con trỏ nhấp nháy khi stream, haptic feedback)

## 4. Nâng cấp màn hình Soạn mail (`feature/compose/impl`)
- [x] **4.1** Layout không viền hiện đại (Borderless Clean Compose ngăn cách `HorizontalDivider`, `body` `weight(1f)`)
- [x] **4.2** Chip người nhận (`To` / `Cc` / `Bcc` thu gọn) & validate định dạng + autocomplete từ lịch sử email Room
- [x] **4.3** Thanh công cụ định dạng văn bản (Rich Text Toolbar: B, I, U, danh sách chấm/số, trích dẫn, chèn liên kết, xóa định dạng; mã hóa HTML sạch qua `GmailMimeCodec`)
- [x] **4.4** Nâng cấp dải AI Writing Helper thành "AI Co-Writer Bar" (Preview/Diff Sheet, Undo/Redo, Free-form prompt, preset giọng văn & độ dài)
- [x] **4.5** Quản lý tệp đính kèm trực quan (thumbnail ảnh Coil, icon phân loại, tên file + dung lượng, tổng/25MB, nút `x` gỡ từng tệp)
- [x] **4.6** Nút Gửi Pill Button nổi bật + menu Hẹn giờ gửi (Schedule Send cục bộ) & Lưu làm mẫu (Save as Template)
- [x] **4.7** Tự động lưu nháp (Auto-save sau 3s ngừng gõ, hiện giờ lưu) & dialog cảnh báo rời màn hình
- [x] **4.8** Chữ ký email riêng theo `accountId` & Smart Pre-send Check (trống tiêu đề, nhắc đính kèm nhưng chưa có tệp)

## 5. Nâng cấp `InlineDraftComposerCard`
- [x] **5.1** Bảo toàn nội dung đang sửa (State Persistence lên `AssistantViewModel`, đồng bộ khi mở toàn màn hình, giữ nhãn chưa lưu)
- [x] **5.2** Hỗ trợ `Cc` / `Bcc` thu gọn & Contact Chip + autocomplete lịch sử
- [x] **5.3** Thanh chỉnh sửa nhanh bằng AI ngay trên thẻ (Inline AI Rewriter: Ngắn hơn, Trang trọng hơn, Thân thiện hơn, Dịch tiếng Anh, yêu cầu khác; cập nhật tại chỗ + thanh tiến trình + Undo)
- [x] **5.4** Đính kèm ảnh / tệp trực tiếp trong thẻ inline (chip, dung lượng, nút `x`)
- [x] **5.5** Tự động điền ngữ cảnh trả lời (badge "Trả lời: <Tiêu đề gốc>") & chữ ký email theo `accountId` (công tắc bật/tắt)
- [x] **5.6** An toàn trước khi gửi (Smart Pre-send Guard, hoãn gửi 5 giây Undo Send, trạng thái sau gửi kèm giờ + nút "Mở thư đã gửi")

## 6. Tính năng mở rộng chuyên sâu cho Chat AI
- [x] **6.1** Rẽ nhánh hội thoại (Branch / Fork với `parentConversationId`, `forkedFromMessageId`, badge quay lại) & Ghim câu trả lời (`isPinned` trên message, thanh tin nhắn đã ghim + Bottom Sheet)
- [x] **6.2** Tổ chức Chat Drawer bằng Thư mục / Tag & Tìm kiếm (tìm cả tiêu đề + nội dung tin nhắn theo `accountId`, nhãn khớp nội dung, filter chip, thư mục + tạo mới + long-press menu)
- [x] **6.3** Tổng hợp hồ sơ theo người liên hệ (tool `contact_brief` giới hạn <=20 thread + nút trên `ThreadImpl` mở Chat tóm tắt liên hệ)
- [x] **6.4** Chế độ Riêng tư (Incognito Chat: giữ RAM, không ghi Room, tắt `useMemory`, chặn lưu/cập nhật trí nhớ, ẩn khỏi `search_chats`, badge + nút xóa ngay + ghi chú minh bạch)
- [x] **6.5** Xuất & chia sẻ kết quả (Plain text Share Sheet, `.md`, `.pdf`, tùy chọn kèm bước tool / ẩn địa chỉ email)

## 7. Nâng cấp System Prompt & Hành vi AI (`HarnessEnvironmentPrompt`)
- [x] **7.1** Ngữ cảnh thời gian đầy đủ (ngày, giờ, thứ, múi giờ thiết bị + quy đổi thời gian tương đối)
- [x] **7.2** Quy tắc trình bày & giọng văn thích ứng (`## Response Style & Formatting`)
- [x] **7.3** Cân bằng Chủ động & Hỏi lại đúng lúc (`## Reasoning & Action Policy`)
- [x] **7.4** Ưu tiên gọi `create_draft` để mở `InlineDraftComposerCard`
- [x] **7.5** Chiến lược tìm kiếm đa từ khóa & Trung thực dữ liệu (Epistemic Honesty)
- [x] **7.6** Nạp Memory thông minh theo độ liên quan & tự nhiên (bỏ giới hạn cứng `.take(20)`, ưu tiên keywords + persona + gần đây)
- [x] **7.7** Custom Instructions toàn cục (2 trường trong Settings lưu `UserPreferencesDataSource`, gộp vào `## User Custom Instructions` ưu tiên thấp hơn `## Security & Untrusted Data`)

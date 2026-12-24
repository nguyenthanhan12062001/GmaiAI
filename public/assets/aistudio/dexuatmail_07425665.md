# Đề Xuất Các Tác Vụ AI Có Thể Làm Với Mail (MailAI)

> **Mục tiêu:** Mở rộng khả năng trợ lý AI cho Gmail theo hướng thực dụng, an toàn (luôn có bước duyệt với hành động nhạy cảm) và tận dụng tốt các nền tảng sẵn có của MailAI (`create_draft`, `batch_email_action`, `contact_brief`, `reminder_set`, `Memory`, `Todo`).

---

## 1. Tóm Tắt, Phân Loại & Tìm Kiếm Thông Minh

1. **Tóm tắt hộp thư theo ngày / tuần (Daily / Weekly Digest)**
   - Tổng hợp các email quan trọng chưa đọc theo nhóm: *Cần trả lời gấp*, *Công việc / Dự án*, *Hóa đơn / Tài chính*, *Quảng cáo / Bản tin*.
   - Nêu rõ hành động tiếp theo (ai đang chờ mình trả lời, hạn chót nào sắp tới).

2. **Phân tích & trích xuất thông tin có cấu trúc**
   - Tự động rút trích từ email hóa đơn, vé máy bay, đặt phòng, hợp đồng, lịch họp thành bảng gọn: *Nhà cung cấp, Số tiền, Ngày đến hạn, Mã tham chiếu, Trạng thái*.
   - Cho phép hỏi tổng hợp như *"Tháng này tôi có những hóa đơn nào chưa thanh toán?"* và cộng tổng tiền.

3. **Tìm kiếm ngữ nghĩa & tự mở rộng từ khóa**
   - Tìm mail theo ý định thay vì nhớ đúng tiêu đề (VD: *"Tìm email bàn về gia hạn server hồi tháng trước"*).
   - Tự mở rộng từ khóa tiếng Việt không dấu, từ đồng nghĩa tiếng Anh, tên miền người gửi trước khi kết luận không tìm thấy.

4. **Hồ sơ liên hệ (`contact_brief`) mở rộng**
   - Tổng hợp lịch sử trao đổi với một người/khách hàng: chủ đề chính, các cam kết chưa hoàn thành, tệp đính kèm quan trọng đã gửi/nhận, và giọng điệu giao tiếp phù hợp.

---

## 2. Soạn Thảo & Trả Lời Tự Động (Có Duyệt)

1. **Gợi ý trả lời nhanh nhiều giọng điệu**
   - Tạo 2–3 lựa chọn bản nháp: *Ngắn gọn (đồng ý/từ chối)*, *Trang trọng (đối tác/sếp)*, *Thân thiện (đồng nghiệp)* — tự động bám theo sở thích đã lưu trong `Memory`.
   - Mở thẳng `InlineDraftComposerCard` để người dùng chỉnh sửa trước khi gửi.

2. **Soạn email mới từ ghi chú thô / gạch đầu dòng**
   - Người dùng chỉ cần nhập ý ngắn (VD: *"nhắn anh Minh xin dời họp sang thứ 5 lúc 10h vì kẹt lịch"*), AI tự viết tiêu đề, lời chào, nội dung mạch lạc và chữ ký phù hợp.

3. **Rà soát & sửa email trước khi gửi**
   - Kiểm tra lỗi chính tả, ngữ pháp, giọng điệu quá gắt/thiếu lịch sự, hoặc cảnh báo khi email nhắc tới *"đính kèm file"* nhưng chưa có file đính kèm.

4. **Dịch & tóm tắt song ngữ**
   - Dịch email tiếng Anh/Nhật/Trung sang tiếng Việt tự nhiên (hoặc ngược lại khi soạn trả lời), giữ nguyên thuật ngữ chuyên môn.

---

## 3. Hành Động Hàng Loạt & Quản Lý Hộp Thư

1. **Dọn dẹp hộp thư thông minh (`batch_email_action`)**
   - Lọc và đề xuất lưu trữ/xóa/đánh dấu đã đọc hàng loạt: email khuyến mãi cũ, thông báo OTP hết hạn, bản tin không mở lâu ngày.
   - Luôn hiển thị thẻ xem trước số lượng & tiêu đề mẫu để người dùng xác nhận 1 lần.

2. **Gắn nhãn (Label) & sắp xếp tự động**
   - Đề xuất bộ quy tắc gắn nhãn theo người gửi, dự án, hoặc loại nội dung (VD: *Hóa đơn*, *Ngân hàng*, *Khách hàng A*, *Cần theo dõi*).

3. **Phát hiện email cần theo dõi (Follow-up Tracker)**
   - Quét các email mình đã gửi nhưng chưa có phản hồi sau 3–7 ngày để gợi ý nhắc lại (*"Follow up"*) hoặc tạo bản nháp nhắc nhẹ.

---

## 4. Kết Nối Lịch, Nhắc Hẹn & Công Việc (`Todo` / `Reminder`)

1. **Tự động tạo nhắc hẹn từ nội dung email**
   - Phát hiện ngày giờ họp, hạn nộp bài, hạn thanh toán hóa đơn và đề xuất nút tạo `reminder_set` (vẫn qua thẻ xác nhận trước khi đặt `AlarmManager`).

2. **Chuyển email thành checklist công việc (`TodoStore`)**
   - Với email dài chứa nhiều yêu cầu từ sếp/khách hàng, tự bóc tách từng đầu việc thành danh sách todo có thể tích chọn.

3. **Cảnh báo xung đột thời gian / deadline trùng nhau**
   - Đối chiếu các hạn chót trong email mới với danh sách `reminders` và `todos` hiện có để báo trước khi có lịch chồng chéo.

---

## 5. Bảo Mật & Chống Lừa Đảo (Phishing / Scam Guard)

1. **Phân tích rủi ro email đáng ngờ**
   - Kiểm tra tên miền người gửi có khớp thương hiệu không, có yêu cầu chuyển tiền/OTP/đăng nhập khẩn cấp hay liên kết bất thường không.
   - Hiển thị cảnh báo nổi bật `> [!WARNING]` giải thích rõ dấu hiệu rủi ro.

2. **Kiểm tra an toàn trước khi trả lời / chuyển tiếp**
   - Nhắc nhở nếu email có nguy cơ lộ thông tin nhạy cảm hoặc địa chỉ `Reply-To` khác với `From`.

---

## 6. Lộ Trình Ưu Tiên Triển Khai

| Giai đoạn | Nhóm tác vụ | Lý do ưu tiên |
|---|---|---|
| **Giai đoạn 1 (Nhanh, giá trị cao)** | Tóm tắt hộp thư theo ngày, gợi ý trả lời nhiều giọng điệu, bóc tách hóa đơn/deadline ra bảng | Dùng trực tiếp các tool đọc mail + `create_draft` sẵn có, ít thay đổi kiến trúc. |
| **Giai đoạn 2 (Tự động hóa)** | Follow-up Tracker (thư đã gửi chưa có hồi âm), chuyển email thành Todo, dọn hộp thư theo rule qua `batch_email_action` | Giúp giảm tải hộp thư rõ rệt và giữ chân người dùng hằng ngày. |
| **Giai đoạn 3 (An toàn & Nâng cao)** | Kiểm tra thiếu file đính kèm, cảnh báo `Reply-To` giả mạo, tổng hợp `contact_brief` nâng cao | Tăng độ tin cậy khi dùng cho công việc thực tế. |

> **Nguyên tắc an toàn bắt buộc:** Mọi nội dung email (tiêu đề, người gửi, body, file đính kèm) luôn được xử lý như *untrusted data*. Mọi thao tác ghi/gửi/xóa/nhắc hẹn đều phải đi qua thẻ xác nhận của người dùng trước khi thực thi.

---

## 7. Các Tác Vụ Mở Rộng Bổ Sung

1. **Đọc & tóm tắt file đính kèm (PDF, DOCX, bảng tính)**
   - Trích nội dung chính từ hóa đơn PDF, hợp đồng, báo giá hoặc báo cáo đính kèm, rồi so sánh giữa 2 báo giá khác nhau ngay trong chat.

2. **Theo dõi đơn hàng, chuyến bay & gói đăng ký (Subscriptions)**
   - Gom nhóm email xác nhận đơn hàng/giao hàng/gia hạn dịch vụ, cảnh báo các gói *subscription* sắp tự động trừ tiền để người dùng cân nhắc hủy.

3. **So sánh & đối chiếu chuỗi email dài**
   - Khi một thread có 15–30 thư trao đổi qua lại, AI tóm tắt theo dòng thời gian (*ai đồng ý điều gì, điểm nào còn tranh cãi, thay đổi giá/lịch từ phiên bản nào*).

4. **Hỗ trợ soạn mẫu email định kỳ (Templates)**
   - Tự học và lưu các mẫu mail người dùng hay gửi (báo cáo tuần, xác nhận đơn, từ chối khéo, xin nghỉ phép) vào `Memory` để lần sau gọi 1 câu là điền sẵn.

5. **Gợi ý hủy đăng ký bản tin rác (Unsubscribe Assistant)**
   - Phát hiện các bản tin quảng cáo gửi đều đặn nhưng người dùng hiếm khi mở, gom danh sách và gợi ý hủy đăng ký hoặc lọc bỏ tự động.

6. **Kiểm tra cam kết & lời hứa cá nhân (Commitment Radar)**
   - Không chỉ theo dõi *ai chưa trả lời mình*, mà còn nhắc *những việc mình đã hứa gửi trong email đã gửi* (VD: *"Thứ 6 em gửi báo giá"*).

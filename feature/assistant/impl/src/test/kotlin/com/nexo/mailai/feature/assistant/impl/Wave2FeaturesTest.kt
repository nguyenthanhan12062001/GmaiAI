package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.MailThreadSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Wave2FeaturesTest {

  @Test
  fun workspacePolicySanitizesFileNamesAndBlocksZipSlip() {
    assertEquals("bao_cao_q1.xlsx", WorkspaceFilePolicy.sanitizeFileName("../../evil/bao cao q1.csv", "xlsx"))
    assertEquals("tep_tin.csv", WorkspaceFilePolicy.sanitizeFileName("...///", "csv"))

    assertTrue(WorkspaceFilePolicy.isSafeZipEntryPath("docs/bao_cao.csv"))
    assertTrue(WorkspaceFilePolicy.isSafeZipEntryPath("khach_hang.xlsx"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("../secret.txt"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("sub/../../secret.txt"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("/etc/passwd"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("C:\\Windows\\win.ini"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("./hidden"))
    assertFalse(WorkspaceFilePolicy.isSafeZipEntryPath("bad\u0000name.txt"))
  }

  @Test
  fun csvEncoderAddsBomAndNeutralizesFormulaInjectionWhileKeepingNumbers() {
    assertEquals("'=SUM(A1:A5)", WorkspaceFilePolicy.escapeCsvCell("=SUM(A1:A5)"))
    assertEquals("'+cmd", WorkspaceFilePolicy.escapeCsvCell("+cmd"))
    assertEquals("\"'@SUM(1,1)\"", WorkspaceFilePolicy.escapeCsvCell("@SUM(1,1)"))
    assertEquals("-1500.5", WorkspaceFilePolicy.escapeCsvCell("-1500.5"))

    val bytes = WorkspaceFilePolicy.encodeCsvWithBom(
      headers = listOf("Tên", "Ghi chú"),
      rows = listOf(listOf("An", "=1+1"), listOf("Bình", "1000")),
    )
    val text = String(bytes, StandardCharsets.UTF_8)
    assertTrue(text.startsWith("\uFEFF"))
    assertTrue(text.contains("'=1+1"))
  }

  @Test
  fun xlsxRoundTripPreservesVietnameseLeadingZerosAndSafeCells() {
    val bytes = WorkspaceFilePolicy.buildXlsxBytes(
      listOf(
        XlsxSheetInput(
          name = "Khách hàng",
          headers = listOf("Họ tên", "SĐT", "Số tiền", "Công thức"),
          rows = listOf(
            listOf("Nguyễn Văn An", "0901234567", "1500000", "=CMD()"),
            listOf("Trần Thị Bình", "0987654321", "250000", "Bình thường"),
          ),
        ),
      ),
    )

    val sheets = TabularDataCodec.parseXlsx("test.xlsx", bytes)
    assertEquals(1, sheets.size)
    val sheet = sheets.first()
    assertEquals("Khách hàng", sheet.sheetName)
    assertEquals(listOf("Họ tên", "SĐT", "Số tiền", "Công thức"), sheet.headers)
    assertEquals(2, sheet.rows.size)
    assertEquals("Nguyễn Văn An", sheet.rows[0]["Họ tên"])
    assertEquals("0901234567", sheet.rows[0]["SĐT"])
    assertEquals("1500000", sheet.rows[0]["Số tiền"])
    assertEquals("'=CMD()", sheet.rows[0]["Công thức"])
  }

  @Test
  fun xlsxParserMapsSparseColumnRefsAccurately() {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zip ->
      fun put(path: String, xml: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(xml.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
      }
      put(
        "xl/workbook.xml",
        """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets></workbook>""",
      )
      put(
        "xl/_rels/workbook.xml.rels",
        """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
      )
      put(
        "xl/worksheets/sheet1.xml",
        """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
          <row r="1"><c r="A1" t="inlineStr"><is><t>Ten</t></is></c><c r="B1" t="inlineStr"><is><t>GhiChu</t></is></c><c r="C1" t="inlineStr"><is><t>Email</t></is></c></row>
          <row r="2"><c r="A2" t="inlineStr"><is><t>Lan</t></is></c><c r="C2" t="inlineStr"><is><t>lan@example.com</t></is></c></row>
        </sheetData></worksheet>""",
      )
    }

    val sheets = TabularDataCodec.parseXlsx("sparse.xlsx", baos.toByteArray())
    assertEquals(1, sheets.size)
    val row = sheets.first().rows.first()
    assertEquals("Lan", row["Ten"])
    assertEquals("", row["GhiChu"])
    assertEquals("lan@example.com", row["Email"])
  }

  @Test
  fun csvAndRecipientValidationAndTemplateRenderWorkAccurately() {
    val csv = """Họ tên;Email;Số dư
Nguyễn An;an@example.com;500.000
Lê Bình;AN@example.com;300.000
Khách Lỗi;khong-hop-le;100.000
Thiếu Tên;;200.000"""

    val sheet = TabularDataCodec.parseCsv("ds.csv", csv)
    assertEquals(4, sheet.rows.size)
    val report = TabularDataCodec.validateRecipients(sheet.headers, sheet.rows, requiredFields = listOf("Họ tên"))
    assertEquals("Email", report.emailColumn)
    assertEquals(1, report.validRows.size)
    assertEquals("an@example.com", report.validRows.first()["Email"])
    assertEquals(listOf("an@example.com"), report.duplicateEmails)
    assertEquals(3, report.invalidReasons.size)

    val (rendered, missing) = TabularDataCodec.renderTemplate(
      "Chào {{ho_ten}}, số dư của bạn là {{so_du}} ({{ma_hop_dong}})",
      sheet.rows.first(),
    )
    assertEquals("Chào Nguyễn An, số dư của bạn là 500.000 ()", rendered)
    assertEquals(listOf("ma_hop_dong"), missing)

    assertEquals("an***@example.com", TabularDataCodec.maskCellForModel("Email", "an@example.com"))
    assertEquals("***4567", TabularDataCodec.maskCellForModel("SĐT", "0901234567"))
  }

  @Test
  fun gmailWorkflowParsersHandleExpensesCommitmentsSendersStyleAndSnippets() {
    val vnd = GmailWorkflowParsers.extractExpense("Hóa đơn tiền điện T12", "Số tiền cần thanh toán: 1.450.000 đ trước 28/12/2026")
    assertNotNull(vnd)
    assertEquals(BigDecimal("1450000"), vnd?.amount)
    assertEquals("VND", vnd?.currency)
    assertEquals("28/12/2026", vnd?.dueDateHint)

    val usd = GmailWorkflowParsers.extractExpense("Cloud Hosting Invoice", "Total due: $49.50")
    assertNotNull(usd)
    assertEquals(BigDecimal("49.50"), usd?.amount)
    assertEquals("USD", usd?.currency)

    val nullTiny = GmailWorkflowParsers.extractExpense("Mã OTP", "Mã của bạn là 123 đ")
    assertNull(nullTiny)

    val totals = GmailWorkflowParsers.sumExpensesByCurrency(
      listOf("1450000" to "VND", "550000" to "vnd", "49.50" to "USD"),
    )
    assertEquals(BigDecimal("2000000"), totals["VND"])
    assertEquals(BigDecimal("49.50"), totals["USD"])

    assertTrue(
      GmailWorkflowParsers.hasCounterpartyReplyAfter(
        messagesFromEmailsAndDates = listOf("me@gmail.com" to 100L, "partner@corp.com" to 200L),
        myEmail = "me@gmail.com",
        sinceMs = 150L,
      ),
    )
    assertFalse(
      GmailWorkflowParsers.hasCounterpartyReplyAfter(
        messagesFromEmailsAndDates = listOf("me@gmail.com" to 250L),
        myEmail = "me@gmail.com",
        sinceMs = 150L,
      ),
    )

    val ranked = GmailWorkflowParsers.rankCleanupSenders(
      listOf(
        MailThreadSummary("1", "a", senderName = "Shop A", senderEmail = "shop@a.com", subject = "Promo", snippet = "", timestampMs = 10L, isUnread = true, isStarred = false, isImportant = false, hasAttachments = false),
        MailThreadSummary("2", "b", senderName = "Shop A", senderEmail = "shop@a.com", subject = "Promo 2", snippet = "", timestampMs = 20L, isUnread = true, isStarred = false, isImportant = false, hasAttachments = false),
        MailThreadSummary("3", "c", senderName = "Boss", senderEmail = "boss@b.com", subject = "Hi", snippet = "", timestampMs = 30L, isUnread = false, isStarred = false, isImportant = false, hasAttachments = false),
      ),
    )
    assertEquals("shop@a.com", ranked.first().senderEmail)
    assertEquals(2, ranked.first().unreadThreads)

    val style = GmailWorkflowParsers.analyzeWritingStyleFromSentBodies(
      listOf(
        "Chào anh Minh,\nEm gửi anh báo giá mới nhất cho quý này nhé.\nTrân trọng,\nAn",
        "Chào chị Lan,\nEm đã cập nhật tiến độ công việc trong file đính kèm ạ.\nTrân trọng,\nAn",
      ),
    )
    assertEquals(2, style.sampleCount)
    assertEquals("Tiếng Việt", style.preferredLanguage)
    assertTrue(style.signOffs.contains("Trân trọng,"))

    val snippet = GmailWorkflowParsers.extractMatchingSnippet(
      "Điều khoản chung của hợp đồng cung cấp dịch vụ năm 2026 quy định thanh toán trong vòng 15 ngày.",
      "thanh toán",
      radius = 20,
    )
    assertTrue(snippet.contains("thanh toán"))
  }
}

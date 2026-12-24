package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.ReminderItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MailTasksEnhancementTest {

  private fun buildZip(entries: Map<String, String>): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { zos ->
      entries.forEach { (name, content) ->
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
    }
    return bos.toByteArray()
  }

  @Test
  fun attachmentExtractorExtractsDocxAndXlsxAndVietnamesePdfHex() {
    val docxBytes = buildZip(
      mapOf(
        "word/document.xml" to """
          <w:document><w:body>
            <w:p><w:r><w:t>Hợp đồng báo giá &amp; thanh toán</w:t></w:r></w:p>
            <w:p><w:r><w:t>Hạn chót: 30/12</w:t></w:r></w:p>
          </w:body></w:document>
        """.trimIndent(),
      ),
    )
    val docxOut = AttachmentTextExtractor.extract("bao_gia.docx", docxBytes)
    assertTrue(docxOut.contains("Hợp đồng báo giá & thanh toán"))
    assertTrue(docxOut.contains("Hạn chót: 30/12"))

    val xlsxBytes = buildZip(
      mapOf(
        "xl/sharedStrings.xml" to """
          <sst><si><t>Nhà cung cấp</t></si><si><t>VNPT</t></si></sst>
        """.trimIndent(),
        "xl/worksheets/sheet1.xml" to """
          <worksheet><sheetData>
            <row r="1"><c t="s"><v>0</v></c><c><v>1500000</v></c></row>
            <row r="2"><c t="s"><v>1</v></c><c><v>250000</v></c></row>
          </sheetData></worksheet>
        """.trimIndent(),
      ),
    )
    val xlsxOut = AttachmentTextExtractor.extract("hoa_don.xlsx", xlsxBytes)
    assertTrue(xlsxOut.contains("Nhà cung cấp | 1500000"))
    assertTrue(xlsxOut.contains("VNPT | 250000"))

    // UTF-16BE hex string inside PDF for Vietnamese diacritics: "Hóa đơn"
    val hex = "Hóa đơn".toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }
    val fakePdf = "%PDF-1.4\n(<FEFF$hex>)\n[(Total: 500k)] TJ\n%%EOF".toByteArray(Charsets.ISO_8859_1)
    val pdfOut = AttachmentTextExtractor.extract("invoice.pdf", fakePdf)
    assertTrue(pdfOut.contains("Hóa đơn"))
  }

  @Test
  fun mailSafetyGuardsDetectsMissingAttachmentReplyToMismatchAndReminderConflict() {
    assertNotNull(
      MailSafetyGuards.missingAttachmentWarning(
        subject = "Gửi báo giá",
        body = "Em gửi file đính kèm bên dưới ạ.",
        hasAttachments = false,
      ),
    )
    assertNull(
      MailSafetyGuards.missingAttachmentWarning(
        subject = "Gửi báo giá",
        body = "Em gửi file đính kèm bên dưới ạ.",
        hasAttachments = true,
      ),
    )
    assertNull(
      MailSafetyGuards.missingAttachmentWarning(
        subject = "Xin chào",
        body = "Chúc anh chị tuần mới vui vẻ.",
        hasAttachments = false,
      ),
    )

    assertTrue(MailSafetyGuards.isReplyToMismatch("alerts@bank.com", "hacker@evil.xyz"))
    assertFalse(MailSafetyGuards.isReplyToMismatch("Alerts@Bank.com", "alerts@bank.com"))
    assertFalse(MailSafetyGuards.isReplyToMismatch("alerts@bank.com", null))

    val baseMs = 1_800_000_000_000L
    val existing = listOf(
      ReminderItem(id = "r1", accountId = "acc_1", conversationId = "c_1", text = "Họp dự án", triggerAtMs = baseMs + 20 * 60_000L, isCancelled = false),
      ReminderItem(id = "r2", accountId = "acc_1", conversationId = "c_1", text = "Đã hủy", triggerAtMs = baseMs + 10 * 60_000L, isCancelled = true),
      ReminderItem(id = "r3", accountId = "acc_1", conversationId = "c_1", text = "Khác khung giờ", triggerAtMs = baseMs + 180 * 60_000L, isCancelled = false),
    )
    val conflicts = MailSafetyGuards.findConflictingReminders(baseMs, existing)
    assertEquals(1, conflicts.size)
    assertEquals("r1", conflicts.first().id)
    assertTrue(MailSafetyGuards.formatConflictNote(conflicts).contains("Họp dự án"))
  }

  @Test
  fun quickWorkflowsHaveUniqueIdsNonBlankPromptsAndDeferredIndexIncludesMailTools() {
    val items = MailQuickWorkflows.items
    assertEquals(items.size, items.map { it.id }.distinct().size)
    assertTrue(items.size >= 6)
    items.forEach { wf ->
      assertTrue(wf.labelVi.isNotBlank())
      assertTrue(wf.prompt.isNotBlank())
    }

    val newDeferredNames = listOf("template_list", "template_save", "rule_suggest", "unsubscribe_candidates")
    val schemas = newDeferredNames.map {
      ToolSchema(
        name = it,
        description = "desc $it",
        tier = com.nexo.mailai.core.model.ActionTier.READ_ONLY,
        parametersJson = kotlinx.serialization.json.buildJsonObject {},
      )
    }
    val idx = DeferredTools.index(schemas)
    newDeferredNames.forEach { name ->
      assertTrue("Missing $name in DeferredTools index", idx.contains(name))
    }
  }
}

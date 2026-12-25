package com.nexo.mailai.feature.assistant.impl

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class Wave3FeaturesTest {

  @Test
  fun smartContextRouterUsesWholeWordBoundaries() {
    val reviewDecision = SmartContextRouter.classify(
      rawQuery = "Hãy đánh giá chất lượng phục vụ hôm qua",
      hasGmail = false,
      hasAttachedThread = false,
    )
    assertEquals(ChatRouteKind.GENERAL, reviewDecision.route)

    val priceDecision = SmartContextRouter.classify(
      rawQuery = "Xem giá vàng SJC",
      hasGmail = false,
      hasAttachedThread = false,
    )
    assertEquals(ChatRouteKind.WEB, priceDecision.route)
  }

  @Test
  fun autoGeminiModelSelectsFallbackForLightAndPrimaryForHeavy() {
    assertEquals(
      GEMINI_FALLBACK_MODEL,
      selectGeminiModelByDifficulty(GEMINI_AUTO_MODEL, suggestHeavyModel = false),
    )
    assertEquals(
      GEMINI_PRIMARY_MODEL,
      selectGeminiModelByDifficulty(GEMINI_AUTO_MODEL, suggestHeavyModel = true),
    )
    assertEquals(
      GEMINI_PRIMARY_MODEL,
      selectGeminiModelByDifficulty(GEMINI_PRIMARY_MODEL, suggestHeavyModel = false),
    )
    assertEquals(
      GEMINI_FALLBACK_MODEL,
      selectGeminiModelByDifficulty(GEMINI_FALLBACK_MODEL, suggestHeavyModel = true),
    )
  }

  @Test
  fun docxExportRoundTripsThroughAttachmentTextExtractor() {
    val docxBytes = WorkspaceFilePolicy.buildDocxBytes(
      title = "Báo cáo Q4 & Kế hoạch",
      body = """
        # Tổng quan
        - Doanh thu tăng trưởng 15%
        * Chi phí tối ưu < 10%
      """.trimIndent(),
      sheets = listOf(
        XlsxSheetInput(
          name = "Chi tiết",
          headers = listOf("Mục", "Giá trị"),
          rows = listOf(listOf("Marketing", "1.500.000đ")),
        ),
      ),
    )
    assertTrue(docxBytes.isNotEmpty())
    val extracted = AttachmentTextExtractor.extract("bao_cao.docx", docxBytes)
    assertTrue(extracted.contains("Báo cáo Q4 & Kế hoạch"))
    assertTrue(extracted.contains("Tổng quan"))
    assertTrue(extracted.contains("Doanh thu tăng trưởng 15%"))
    assertTrue(extracted.contains("Chi phí tối ưu < 10%"))
    assertTrue(extracted.contains("Marketing"))
    assertTrue(extracted.contains("1.500.000đ"))
  }

  @Test
  fun advancedTableOpsSliceFilterDedupeSummarizeAndMapColumns() {
    val sheet = ParsedSheet(
      fileName = "orders.csv",
      sheetName = "CSV",
      headers = listOf("Email", "Nhom", "So_tien"),
      rows = listOf(
        mapOf("Email" to "a@example.com", "Nhom" to "VIP", "So_tien" to "1.500.000đ"),
        mapOf("Email" to "b@example.com", "Nhom" to "Thuong", "So_tien" to "500.000đ"),
        mapOf("Email" to "A@example.com", "Nhom" to "VIP", "So_tien" to "2.000.000đ"),
        mapOf("Email" to "c@example.com", "Nhom" to "VIP", "So_tien" to "1.000.000đ"),
      ),
    )

    val slice = AdvancedTableOps.sliceRows(sheet, offset = 1, limit = 2)
    assertEquals(2, slice.rows.size)
    assertEquals("b@example.com", slice.rows[0]["Email"])
    assertTrue(slice.hasMore)

    val filteredContains = AdvancedTableOps.filterRows(sheet, "Nhom", "contains", "vip").getOrThrow()
    assertEquals(3, filteredContains.size)

    val filteredGt = AdvancedTableOps.filterRows(sheet, "So_tien", "gt", "1200000").getOrThrow()
    assertEquals(2, filteredGt.size)

    val dedupedFirst = AdvancedTableOps.dedupeRows(sheet, "Email", keep = "first").getOrThrow()
    assertEquals(3, dedupedFirst.keptRows.size)
    assertEquals(1, dedupedFirst.removedCount)
    assertEquals("1.500.000đ", dedupedFirst.keptRows[0]["So_tien"])

    val dedupedLast = AdvancedTableOps.dedupeRows(sheet, "Email", keep = "last").getOrThrow()
    assertEquals(3, dedupedLast.keptRows.size)
    assertEquals("2.000.000đ", dedupedLast.keptRows.first { it["Email"]?.equals("a@example.com", ignoreCase = true) == true }["So_tien"])

    val summary = AdvancedTableOps.summarizeTable(sheet, groupByColumn = "Nhom", valueColumn = "So_tien").getOrThrow()
    assertNotNull(summary.numericStats)
    assertEquals(0, summary.numericStats!!.sum.compareTo(BigDecimal("5000000")))
    assertEquals(2, summary.groups.size)
    assertEquals("VIP", summary.groups.first().groupKey)

    val (mappedHeaders, mappedRows) = AdvancedTableOps.applyColumnMapping(sheet, mapOf("So_tien" to "Tong_tien"))
    assertEquals(listOf("Email", "Nhom", "Tong_tien"), mappedHeaders)
    assertEquals("1.500.000đ", mappedRows[0]["Tong_tien"])
  }

  @Test
  fun draftSelfCheckFlagsUnknownRecipientUngroundedFactsAndFalseClaims() {
    val warnings = DraftSelfCheck.checkDraft(
      to = "stranger@unknown.com",
      subject = "Xác nhận thanh toán",
      body = "Tôi đã đính kèm hóa đơn 9.900.000đ hạn 25/12/2026.",
      hasAttachments = false,
      knownEmails = setOf("boss@company.com"),
      sourceContextText = "Hóa đơn tháng 12 tổng 5.000.000đ hạn 20/12/2026.",
    )
    assertTrue(warnings.any { it.contains("đính kèm") })
    assertTrue(warnings.any { it.contains("stranger@unknown.com") })
    assertTrue(warnings.any { it.contains("9.900.000") })
    assertTrue(warnings.any { it.contains("25/12/2026") })

    val falseClaim = DraftSelfCheck.checkCompletionClaims("Tôi đã gửi email cho anh Minh xong.", emptySet())
    assertEquals(1, falseClaim.size)

    val hedged = DraftSelfCheck.checkCompletionClaims("Tôi chưa gửi email, đang chờ bạn xác nhận.", emptySet())
    assertTrue(hedged.isEmpty())

    val backed = DraftSelfCheck.checkCompletionClaims("Tôi đã gửi email cho anh Minh xong.", setOf("send_email"))
    assertTrue(backed.isEmpty())
  }

  @Test
  fun mailSkillRegistryIndexesAndLoadsSkills() {
    val index = MailSkillRegistry.compactIndex()
    assertTrue(index.contains("bulk_mail_merge"))
    assertTrue(index.contains("inbox_cleanup"))

    val loaded = MailSkillRegistry.execute(buildJsonObject { put("name", JsonPrimitive("bulk_mail_merge")) })
    assertFalse(loaded.isError)
    assertTrue(loaded.outputForModel.contains("mail_merge_preview"))

    val missing = MailSkillRegistry.execute(buildJsonObject { put("name", JsonPrimitive("does_not_exist")) })
    assertTrue(missing.isError)

    val listed = MailSkillRegistry.execute(buildJsonObject {})
    assertFalse(listed.isError)
    assertTrue(listed.outputForModel.contains("invoice_summary"))
  }
}

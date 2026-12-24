package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.AgentStep
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import com.nexo.mailai.core.model.StepStatus
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.TodoStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoAndRecoveryTest {

  @Test
  fun todoStoreEnforcesOwnerScope() {
    val store = TodoStore()
    store.beginRun("conv_1")
    store.update("conv_2", listOf(TodoItem("Wrong owner", TodoStatus.PENDING)))
    assertTrue(store.todos.value.isEmpty())

    store.update("conv_1", listOf(TodoItem("Read inbox", TodoStatus.IN_PROGRESS)))
    assertEquals(1, store.todos.value.size)

    store.clearIfOwner("conv_2")
    assertEquals(1, store.todos.value.size)
    store.clearIfOwner("conv_1")
    assertTrue(store.todos.value.isEmpty())
  }

  @Test
  fun todoParserSupportsJsonStringAliasesSingleActiveAndLenientRegex() {
    val args = buildJsonObject {
      put(
        "todos",
        """[{"content":"Step 1","status":"done"},{"content":"Step 2","status":"active"},{"content":"Step 3","status":"doing"}]""",
      )
    }
    val parsed = TodoParser.parse(args).getOrThrow()
    assertEquals(TodoStatus.COMPLETED, parsed[0].status)
    assertEquals(TodoStatus.IN_PROGRESS, parsed[1].status)
    // Only one item can remain IN_PROGRESS; subsequent active aliases normalize to PENDING
    assertEquals(TodoStatus.PENDING, parsed[2].status)

    // Lenient regex fallback for malformed object separation
    val malformed = JsonObject(
      mapOf(
        "todos" to JsonPrimitive("""[{"content":"Alpha","status":"completed"} {"content":"Beta","status":"waiting"}]"""),
      ),
    )
    val recovered = TodoParser.parse(malformed).getOrThrow()
    assertEquals(2, recovered.size)
    assertEquals(TodoStatus.COMPLETED, recovered[0].status)
    assertEquals(TodoStatus.PENDING, recovered[1].status)
  }

  @Test
  fun todoPromptNudgesAfterThreeUnupdatedRoundsWhenIncomplete() {
    val items = listOf(TodoItem("Draft reply", TodoStatus.IN_PROGRESS))
    val noNudge = TodoPrompt.format(items, roundsWithoutUpdate = 2)
    assertTrue(noNudge.contains("[>] Draft reply"))
    assertTrue(!noNudge.contains("Reminder:"))

    val withNudge = TodoPrompt.format(items, roundsWithoutUpdate = 3)
    assertTrue(withNudge.contains("todo_write"))

    val doneNudge = TodoPrompt.format(listOf(TodoItem("Done", TodoStatus.COMPLETED)), roundsWithoutUpdate = 5)
    assertTrue(!doneNudge.contains("Reminder:"))
  }

  @Test
  fun runRecoveryClosesOrphansAndTracksCanonicalMutatingHistory() {
    val orphan = AgentStep(id = "s1", toolName = "read_thread", title = "Read", status = StepStatus.RUNNING, startedAtMs = 10L)
    val closed = RunRecovery.closeOrphanSteps(listOf(orphan))
    assertEquals(StepStatus.TERMINATED, closed.single().status)

    val messages = listOf(
      ChatMessage(id = "u1", conversationId = "c", role = MessageRole.USER, content = "Create draft", createdAtMs = 1L),
      ChatMessage(
        id = "a1",
        conversationId = "c",
        role = MessageRole.ASSISTANT,
        content = "",
        createdAtMs = 2L,
        steps = listOf(
          AgentStep(
            id = "s2",
            toolName = "create_draft",
            title = "Draft",
            inputJson = """{"to":"a@b.com","subject":"Hi","body":"Hello"}""",
            outputPreview = "Draft #d123 created",
            status = StepStatus.SUCCESS,
          ),
          AgentStep(
            id = "s3",
            toolName = "search_threads",
            title = "Search",
            inputJson = """{"query":"Hi"}""",
            outputPreview = "3 threads",
            status = StepStatus.SUCCESS,
          ),
        ),
      ),
    )

    val ledger = RecoveryLedger.fromConversationHistory(messages)
    // Different key ordering still matches canonical fingerprint
    val hit = ledger.findCompleted("create_draft", """{"body":"Hello","subject":"Hi","to":"a@b.com"}""")
    assertEquals("Draft #d123 created", hit)
    // Read-only tools are never deduplicated by RecoveryLedger
    assertNull(ledger.findCompleted("search_threads", """{"query":"Hi"}"""))
  }
}

package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.TodoStatus
import kotlinx.coroutines.delay

internal object TaskPeek {
  const val CREATED_MS = 5_000L
  const val ANNOUNCE_MS = 2_200L
  const val DONE_MS = 3_500L

  fun duration(before: List<TodoItem>, after: List<TodoItem>): Long? =
    if (before.isEmpty() && after.isNotEmpty()) CREATED_MS else null

  fun isUpdate(before: List<TodoItem>, after: List<TodoItem>): Boolean =
    before.isNotEmpty() && after.isNotEmpty() && before != after

  fun finished(before: List<TodoItem>, after: List<TodoItem>): String? =
    if (before.isEmpty()) null else after.indices.lastOrNull { i ->
      after[i].status == TodoStatus.COMPLETED && before.getOrNull(i)?.let {
        it.content == after[i].content && it.status != TodoStatus.COMPLETED
      } == true
    }?.let { after[it].content }

  fun changed(before: List<TodoItem>, after: List<TodoItem>): Set<Int> =
    if (before.isEmpty()) emptySet() else after.indices.filter { before.getOrNull(it) != after[it] }.toSet()
}

private data class PillRelPosition(val xRatio: Float, val yRatio: Float) {
  fun moved(delta: Offset, bounds: IntRect): PillRelPosition {
    val w = bounds.width.coerceAtLeast(1)
    val h = bounds.height.coerceAtLeast(1)
    return PillRelPosition(
      xRatio = (xRatio + delta.x / w).coerceIn(0f, 1f),
      yRatio = (yRatio + delta.y / h).coerceIn(0f, 1f),
    )
  }
}

private class PillPositionStore(context: Context) {
  private val prefs = context.getSharedPreferences("mailai_task_pill", Context.MODE_PRIVATE)
  fun read(): PillRelPosition = PillRelPosition(
    prefs.getFloat("x", 1f).coerceIn(0f, 1f),
    prefs.getFloat("y", 0.85f).coerceIn(0f, 1f),
  )
  fun save(pos: PillRelPosition) {
    prefs.edit().putFloat("x", pos.xRatio).putFloat("y", pos.yRatio).apply()
  }
}

private data class PillPlacement(
  val bounds: IntRect,
  val pillX: Int,
  val pillY: Int,
  val panelAbove: Boolean,
  val maxPanelHeightPx: Int,
  val panelWidthPx: Int,
)

private class PillPositionProvider(
  private val edgePx: Int,
  private val pillSize: IntSize,
  private val topInsetPx: Int,
  private val posProvider: () -> PillRelPosition,
  private val onPlaced: (PillPlacement) -> Unit,
) : PopupPositionProvider {
  override fun calculatePosition(
    anchorBounds: IntRect,
    windowSize: IntSize,
    layoutDirection: LayoutDirection,
    popupContentSize: IntSize,
  ): IntOffset {
    val safeTop = (topInsetPx + edgePx).coerceAtMost(anchorBounds.top.coerceAtLeast(edgePx))
    val safeBottom = (anchorBounds.top - edgePx).coerceAtLeast(safeTop + pillSize.height + 16)
    val bounds = IntRect(
      left = edgePx,
      top = safeTop,
      right = (windowSize.width - edgePx).coerceAtLeast(edgePx + pillSize.width + 16),
      bottom = safeBottom,
    )
    val rel = posProvider()
    val availW = (bounds.width - pillSize.width).coerceAtLeast(0)
    val availH = (bounds.height - pillSize.height).coerceAtLeast(0)
    val pillX = bounds.left + (rel.xRatio * availW).toInt()
    val pillY = bounds.top + (rel.yRatio * availH).toInt()
    val spaceAbove = (pillY - bounds.top).coerceAtLeast(0)
    val spaceBelow = (bounds.bottom - (pillY + pillSize.height)).coerceAtLeast(0)
    val panelAbove = spaceAbove >= spaceBelow || spaceAbove >= 260
    val maxPanelH = (if (panelAbove) spaceAbove else spaceBelow).coerceAtLeast(0)
    val panelWidth = (bounds.width).coerceAtMost((pillSize.width * 2).coerceAtLeast(pillSize.width))
    onPlaced(PillPlacement(bounds, pillX, pillY, panelAbove, maxPanelH, panelWidth))
    return IntOffset(pillX, pillY)
  }
}

private data class TaskAnnouncement(val text: String, val id: Int)

/**
 * Draggable floating task checklist pill above the composer.
 */
@Composable
fun FloatingTaskDock(
  conversationKey: String?,
  todos: List<TodoItem>,
  enabled: Boolean = true,
) {
  if (conversationKey == null || !enabled) return
  var shownTodos by remember(conversationKey) { mutableStateOf(todos) }
  var previous by remember(conversationKey) { mutableStateOf(todos) }
  var changed by remember(conversationKey) { mutableStateOf(emptySet<Int>()) }
  var changeId by remember(conversationKey) { mutableIntStateOf(0) }
  var peekUntil by remember(conversationKey) { mutableLongStateOf(0L) }
  var bump by remember(conversationKey) { mutableIntStateOf(0) }
  var announce by remember(conversationKey) { mutableStateOf<TaskAnnouncement?>(null) }
  var pinned by rememberSaveable(conversationKey) { mutableStateOf(false) }
  var peeking by remember(conversationKey) { mutableStateOf(false) }
  var dragging by remember { mutableStateOf(false) }
  val allDone = todos.isNotEmpty() && todos.all { it.status == TodoStatus.COMPLETED }
  var lingering by remember(conversationKey) { mutableStateOf(false) }
  val now = { android.os.SystemClock.uptimeMillis() }

  LaunchedEffect(todos) {
    if (todos.isNotEmpty()) shownTodos = todos
    TaskPeek.duration(previous, todos)?.let { span -> peekUntil = now() + span }
    if (TaskPeek.isUpdate(previous, todos)) {
      changed = TaskPeek.changed(previous, todos)
      changeId++
      bump++
      TaskPeek.finished(previous, todos)?.let { announce = TaskAnnouncement(it, bump) }
    }
    previous = todos
  }
  LaunchedEffect(announce) {
    if (announce == null) return@LaunchedEffect
    delay(TaskPeek.ANNOUNCE_MS)
    announce = null
  }
  LaunchedEffect(peekUntil) {
    if (peekUntil <= now()) return@LaunchedEffect
    peeking = true
    delay((peekUntil - now()).coerceAtLeast(0L))
    peeking = false
  }
  LaunchedEffect(allDone, peekUntil) {
    if (!allDone) {
      lingering = false
      return@LaunchedEffect
    }
    lingering = true
    delay(maxOf(peekUntil - now(), 0L) + (if (announce != null) TaskPeek.ANNOUNCE_MS else 0L) + TaskPeek.DONE_MS)
    lingering = false
    pinned = false
  }

  val expanded = (pinned || peeking) && !dragging
  var dismissedAt by remember { mutableLongStateOf(0L) }
  fun toggle() {
    if (expanded) {
      pinned = false
      peeking = false
    } else if (now() - dismissedAt > 400) {
      pinned = true
    }
  }

  val visible = todos.isNotEmpty() && (!allDone || lingering || pinned)
  val density = LocalDensity.current
  val keyboardOpen = WindowInsets.ime.getBottom(density) > 0
  LaunchedEffect(keyboardOpen) {
    if (keyboardOpen) {
      pinned = false
      peeking = false
    }
  }
  BackHandler(enabled = expanded) {
    pinned = false
    peeking = false
  }

  val context = LocalContext.current
  val store = remember(context.applicationContext) { PillPositionStore(context.applicationContext) }
  var savedPosition by remember(conversationKey, store) { mutableStateOf(store.read()) }
  var placement by remember(conversationKey) { mutableStateOf<PillPlacement?>(null) }
  var anchorTop by remember { mutableIntStateOf(0) }
  val popupVisibility = remember(conversationKey) { MutableTransitionState(false) }
  popupVisibility.targetState = visible && !keyboardOpen

  val active = shownTodos.firstOrNull { it.status == TodoStatus.IN_PROGRESS }
    ?: shownTodos.firstOrNull { it.status == TodoStatus.PENDING }
  val finishedTask = announce?.text
  val allCompletedLabel = "Hoàn thành tất cả"
  val label = finishedTask ?: if (allDone || active == null) allCompletedLabel else active.content
  val pillSize = rememberTaskPillSize(shownTodos.map { it.content } + allCompletedLabel)
  val edgePx = with(density) { 16.dp.roundToPx() }
  val topInset = maxOf(
    WindowInsets.safeDrawing.getTop(density),
    ViewCompat.getRootWindowInsets(LocalView.current)
      ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0,
  )
  val positionProvider = remember(conversationKey, edgePx, pillSize, topInset) {
    PillPositionProvider(edgePx, pillSize, topInset, { savedPosition }) { placement = it }
  }
  val maxPanelHeight = with(density) { (placement?.maxPanelHeightPx ?: 0).toDp() }.coerceAtLeast(0.dp)

  Box(
    Modifier
      .fillMaxWidth()
      .height(0.dp)
      .onGloballyPositioned { anchorTop = it.positionInWindow().y.toInt() },
  ) {
    if (anchorTop >= with(density) { 64.dp.roundToPx() } &&
      (popupVisibility.currentState || popupVisibility.targetState || !popupVisibility.isIdle)
    ) {
      Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = { pinned = false; peeking = false },
        properties = PopupProperties(
          focusable = false,
          dismissOnBackPress = true,
          dismissOnClickOutside = false,
          clippingEnabled = true,
          usePlatformDefaultWidth = false,
        ),
      ) {
        CompositionLocalProvider(LocalDensity provides density) {
          AnimatedVisibility(
            visibleState = popupVisibility,
            enter = fadeIn(tween(180)) + scaleIn(spring(stiffness = Spring.StiffnessMediumLow), initialScale = 0.65f),
            exit = fadeOut(tween(160)) + scaleOut(tween(160, easing = FastOutLinearInEasing), targetScale = 0.85f),
          ) {
            FloatingTaskPillContent(
              todos = shownTodos,
              label = label,
              expanded = expanded,
              changed = changed,
              changeId = changeId,
              pillSize = pillSize,
              bump = bump,
              finishedTask = finishedTask != null,
              maxPanelHeight = maxPanelHeight,
              panelAbove = placement?.panelAbove ?: true,
              onToggle = { toggle() },
              onTouchList = { pinned = true },
              onDragStart = { dragging = true; pinned = false; peeking = false },
              onDrag = { delta -> placement?.let { savedPosition = savedPosition.moved(delta, it.bounds) } },
              onDragEnd = { store.save(savedPosition); dragging = false },
              showPanel = false,
            )
          }
        }
      }

      if (expanded && popupVisibility.targetState && placement != null && maxPanelHeight >= 80.dp) {
        val currentPlacement = placement!!
        val panelWidthPx = with(density) { 276.dp.roundToPx() }
        val panelProvider = remember(currentPlacement, panelWidthPx) {
          object : PopupPositionProvider {
            override fun calculatePosition(
              anchorBounds: IntRect,
              windowSize: IntSize,
              layoutDirection: LayoutDirection,
              popupContentSize: IntSize,
            ): IntOffset {
              val x = (currentPlacement.bounds.right - popupContentSize.width).coerceAtLeast(currentPlacement.bounds.left)
              val y = if (currentPlacement.panelAbove) {
                (currentPlacement.pillY - popupContentSize.height).coerceAtLeast(currentPlacement.bounds.top)
              } else {
                (currentPlacement.pillY + pillSize.height).coerceAtMost(currentPlacement.bounds.bottom - popupContentSize.height)
              }
              return IntOffset(x, y)
            }
          }
        }
        Popup(
          popupPositionProvider = panelProvider,
          onDismissRequest = {
            if (pinned) {
              dismissedAt = now()
              pinned = false
              peeking = false
            }
          },
          properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = pinned,
            clippingEnabled = true,
            usePlatformDefaultWidth = false,
          ),
        ) {
          CompositionLocalProvider(LocalDensity provides density) {
            FloatingTaskPillContent(
              todos = shownTodos,
              label = label,
              expanded = true,
              changed = changed,
              changeId = changeId,
              pillSize = pillSize,
              bump = bump,
              finishedTask = finishedTask != null,
              maxPanelHeight = maxPanelHeight,
              panelAbove = currentPlacement.panelAbove,
              onToggle = { toggle() },
              onTouchList = { pinned = true },
              onDragStart = {},
              onDrag = {},
              onDragEnd = {},
              showPill = false,
            )
          }
        }
      }
    }
  }
}

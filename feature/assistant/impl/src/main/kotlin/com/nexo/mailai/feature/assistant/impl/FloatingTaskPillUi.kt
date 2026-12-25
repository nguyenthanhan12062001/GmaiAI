package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.Animatable as ComposeColorAnimatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.TodoItem
import com.nexo.mailai.core.model.TodoStatus
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class RingFace { PROGRESS, JUST_FINISHED, ALL_DONE }

private val RING_SIZE = 30.dp

@Composable
internal fun rememberTaskPillSize(labels: List<String>): IntSize {
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
  val widest = remember(labels) {
    labels.maxOfOrNull { measurer.measure(AnnotatedString(it), style = style, maxLines = 1).size.width } ?: 120
  }
  return remember(widest, density) {
    with(density) {
      val textW = widest.coerceIn(72.dp.roundToPx(), 164.dp.roundToPx())
      IntSize(5.dp.roundToPx() + RING_SIZE.roundToPx() + 8.dp.roundToPx() + textW + 14.dp.roundToPx(), 40.dp.roundToPx())
    }
  }
}

@Composable
internal fun FloatingTaskPillContent(
  todos: List<TodoItem>,
  label: String,
  expanded: Boolean,
  changed: Set<Int>,
  changeId: Int,
  pillSize: IntSize,
  bump: Int,
  finishedTask: Boolean,
  maxPanelHeight: Dp,
  panelAbove: Boolean,
  onToggle: () -> Unit,
  onTouchList: () -> Unit,
  onDragStart: () -> Unit,
  onDrag: (Offset) -> Unit,
  onDragEnd: () -> Unit,
  showPanel: Boolean = true,
  showPill: Boolean = true,
) {
  if (todos.isEmpty()) return
  val scheme = MaterialTheme.colorScheme
  val success = MailAiPalette.MintBadge
  val density = LocalDensity.current
  val done = todos.count { it.status == TodoStatus.COMPLETED }
  val allDone = done == todos.size
  val headerSummary = "Tiến độ · $done/${todos.size}"
  val progress by animateFloatAsState(done.toFloat() / todos.size, spring(stiffness = Spring.StiffnessMediumLow), label = "TaskProgress")
  val dragStart by rememberUpdatedState(onDragStart)
  val dragMove by rememberUpdatedState(onDrag)
  val dragEnd by rememberUpdatedState(onDragEnd)
  val touchList by rememberUpdatedState(onTouchList)
  val sizeSpec = spring<IntSize>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

  val panel: @Composable () -> Unit = {
    val origin = TransformOrigin(1f, if (panelAbove) 1f else 0f)
    val anchor = if (panelAbove) Alignment.Bottom else Alignment.Top
    AnimatedVisibility(
      visible = expanded && maxPanelHeight >= 80.dp,
      enter = expandVertically(sizeSpec, expandFrom = anchor) + fadeIn(tween(180)) +
        scaleIn(spring(stiffness = Spring.StiffnessMediumLow), initialScale = 0.88f, transformOrigin = origin),
      exit = shrinkVertically(tween(150), shrinkTowards = anchor) + fadeOut(tween(120)) +
        scaleOut(tween(150), targetScale = 0.92f, transformOrigin = origin),
    ) {
      Column(horizontalAlignment = AbsoluteAlignment.Right) {
        if (!panelAbove) Spacer(Modifier.height(8.dp))
        Surface(
          modifier = Modifier
            .width(276.dp)
            .heightIn(max = maxPanelHeight)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); touchList() } },
          shape = RoundedCornerShape(20.dp),
          color = scheme.surfaceContainerHigh,
          shadowElevation = 9.dp,
        ) {
          Column(
            modifier = Modifier
              .verticalScroll(rememberScrollState())
              .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .padding(start = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = headerSummary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              IconButton(onClick = onToggle, modifier = Modifier.testTag("task_pill_collapse")) {
                Icon(Icons.Default.Remove, contentDescription = "Thu gọn danh sách công việc", modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
              }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              todos.forEachIndexed { index, todo ->
                key(index, todo.content) {
                  TaskRow(todo, first = index == 0, last = index == todos.lastIndex, changed = index in changed, changeId = changeId)
                }
              }
            }
          }
        }
        if (panelAbove) Spacer(Modifier.height(8.dp))
      }
    }
  }

  val pill: @Composable () -> Unit = {
    val toggleLabel = if (expanded) "Thu gọn danh sách" else "Mở danh sách công việc"
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var lifted by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(when { lifted -> 1.08f; pressed -> 0.94f; else -> 1f }, spring(stiffness = Spring.StiffnessMedium), label = "PillScale")
    val corner by animateDpAsState(if (expanded) 14.dp else 20.dp, spring(dampingRatio = Spring.DampingRatioNoBouncy), label = "PillCorner")
    val elevation by animateDpAsState(if (lifted) 10.dp else 3.dp, tween(160), label = "PillElev")
    val edge by animateColorAsState(if (expanded) scheme.primary.copy(alpha = 0.8f) else scheme.outline.copy(alpha = 0.5f), tween(160), label = "PillEdge")
    val shape = RoundedCornerShape(corner)

    Box(
      modifier = Modifier
        .minimumInteractiveComponentSize()
        .size(with(density) { pillSize.width.toDp() }, with(density) { pillSize.height.toDp() })
        .pointerInput(Unit) {
          detectDragGestures(
            onDragStart = { lifted = true; dragStart() },
            onDragEnd = { lifted = false; dragEnd() },
            onDragCancel = { lifted = false; dragEnd() },
            onDrag = { change, delta -> change.consume(); dragMove(delta) },
          )
        }
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onToggle)
        .clearAndSetSemantics {
          contentDescription = "Danh sách công việc"
          stateDescription = "$done/${todos.size}. $label"
          role = Role.Button
          onClick(label = toggleLabel) { onToggle(); true }
        }
        .testTag("floating_task_pill"),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer { scaleX = scale; scaleY = scale }
          .border(1.dp, edge, shape),
        shape = shape,
        color = scheme.surfaceContainerHighest,
        shadowElevation = elevation,
      ) {
        Row(
          modifier = Modifier.padding(start = 5.dp, end = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          TaskRing(progress, done, todos.size, allDone, finishedTask, bump)
          AnimatedContent(
            targetState = label,
            modifier = Modifier.weight(1f),
            label = "TaskPillLabel",
            transitionSpec = {
              (slideInVertically { it } + fadeIn(tween(180))) togetherWith
                (slideOutVertically { -it } + fadeOut(tween(100))) using SizeTransform(clip = true) { _, _ -> sizeSpec }
            },
          ) { text ->
            Text(
              text = text,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Medium,
              color = if (allDone || finishedTask) success else scheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }

  Layout(content = { Box { if (showPanel) panel() }; Box { if (showPill) pill() } }) { measurables, constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val panelPlaceable = measurables[0].measure(loose)
    val pillPlaceable = measurables[1].measure(loose)
    val w = constraints.constrainWidth(maxOf(panelPlaceable.width, pillPlaceable.width))
    val h = constraints.constrainHeight(panelPlaceable.height + pillPlaceable.height)
    layout(w, h) {
      panelPlaceable.place(w - panelPlaceable.width, if (panelAbove) 0 else pillPlaceable.height)
      pillPlaceable.place((w - pillPlaceable.width).coerceAtLeast(0), if (panelAbove) panelPlaceable.height else 0)
    }
  }
}

@Composable
private fun TaskRing(progress: Float, done: Int, total: Int, allDone: Boolean, justFinished: Boolean, bump: Int) {
  val scheme = MaterialTheme.colorScheme
  val success = MailAiPalette.MintBadge
  val bounce = remember { Animatable(1f) }
  val burst = remember { Animatable(1f) }
  LaunchedEffect(bump) {
    if (bump == 0) return@LaunchedEffect
    coroutineScope {
      launch {
        bounce.animateTo(1.22f, spring(dampingRatio = 1f, stiffness = Spring.StiffnessHigh))
        bounce.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMediumLow))
      }
      launch {
        burst.snapTo(0f)
        burst.animateTo(1f, tween(600, easing = LinearOutSlowInEasing))
      }
    }
  }
  val face = when {
    allDone && !justFinished -> RingFace.ALL_DONE
    justFinished -> RingFace.JUST_FINISHED
    else -> RingFace.PROGRESS
  }
  val accent = if (justFinished || allDone) success else scheme.primary

  Box(Modifier.size(RING_SIZE), contentAlignment = Alignment.Center) {
    Box(
      Modifier
        .size(RING_SIZE)
        .graphicsLayer {
          val p = burst.value
          val grow = 1f + 0.5f * p
          scaleX = grow; scaleY = grow
          alpha = if (p >= 1f) 0f else (1f - p) * 0.6f
        }
        .border(2.dp, accent, CircleShape),
    )
    Box(
      Modifier
        .size(RING_SIZE)
        .graphicsLayer { scaleX = bounce.value; scaleY = bounce.value },
      contentAlignment = Alignment.Center,
    ) {
      when (face) {
        RingFace.ALL_DONE -> Box(
          Modifier.size(RING_SIZE).background(success, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = MailAiPalette.MintBadgeText)
        }
        RingFace.JUST_FINISHED -> Box(Modifier.size(RING_SIZE), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxSize(),
            color = success,
            trackColor = scheme.surfaceContainerLow,
            strokeWidth = 2.5.dp,
          )
          Box(Modifier.size(20.dp).background(success, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(12.dp), tint = MailAiPalette.MintBadgeText)
          }
        }
        RingFace.PROGRESS -> Box(Modifier.size(RING_SIZE), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxSize(),
            color = scheme.primary,
            trackColor = scheme.surfaceContainerLow,
            strokeWidth = 2.5.dp,
          )
          Text(
            text = "$done/$total",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun TaskRow(todo: TodoItem, first: Boolean, last: Boolean, changed: Boolean, changeId: Int) {
  val scheme = MaterialTheme.colorScheme
  val success = MailAiPalette.MintBadge
  val base = if (todo.status == TodoStatus.IN_PROGRESS) scheme.secondaryContainer else scheme.surfaceContainerLowest
  val glow = remember { ComposeColorAnimatable(base) }
  LaunchedEffect(changeId, changed) {
    if (changed) glow.snapTo(scheme.primaryContainer)
    glow.animateTo(base, tween(900))
  }
  LaunchedEffect(base) { glow.animateTo(base, tween(250)) }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clip(
        RoundedCornerShape(
          topStart = if (first) 14.dp else 6.dp,
          topEnd = if (first) 14.dp else 6.dp,
          bottomStart = if (last) 14.dp else 6.dp,
          bottomEnd = if (last) 14.dp else 6.dp,
        ),
      )
      .background(glow.value)
      .padding(horizontal = 10.dp, vertical = 7.dp),
  ) {
    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
      when (todo.status) {
        TodoStatus.COMPLETED -> Box(
          Modifier.size(18.dp).background(success, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(12.dp), tint = MailAiPalette.MintBadgeText)
        }
        TodoStatus.IN_PROGRESS -> Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.primary)
        TodoStatus.PENDING -> Box(Modifier.size(16.dp).border(1.5.dp, scheme.outlineVariant, CircleShape))
      }
    }
    Text(
      text = todo.content,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = if (todo.status == TodoStatus.IN_PROGRESS) FontWeight.Medium else FontWeight.Normal,
      textDecoration = if (todo.status == TodoStatus.COMPLETED) TextDecoration.LineThrough else null,
      color = when (todo.status) {
        TodoStatus.COMPLETED -> scheme.onSurfaceVariant
        TodoStatus.IN_PROGRESS -> scheme.onSecondaryContainer
        TodoStatus.PENDING -> scheme.onSurface
      },
      modifier = Modifier.weight(1f),
    )
  }
}

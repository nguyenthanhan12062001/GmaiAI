package com.nexo.mailai.feature.settings.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Sticky pill-shaped quick search bar rendered beneath the Settings TopAppBar.
 */
@Composable
internal fun SettingsSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val focusManager = LocalFocusManager.current
  OutlinedTextField(
    value = query,
    onValueChange = onQueryChange,
    placeholder = {
      Text(
        text = "Tìm cài đặt (chữ ký, kilo, thông báo, trí nhớ…)",
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium,
      )
    },
    leadingIcon = {
      Icon(
        imageVector = Icons.Rounded.Search,
        contentDescription = null,
        tint = if (query.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    },
    trailingIcon = {
      if (query.isNotEmpty()) {
        IconButton(
          onClick = {
            onQueryChange("")
            focusManager.clearFocus()
          },
          modifier = Modifier.testTag("settings_search_clear"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Xóa tìm kiếm",
            modifier = Modifier.size(18.dp),
          )
        }
      }
    },
    singleLine = true,
    shape = RoundedCornerShape(28.dp),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    colors = OutlinedTextFieldDefaults.colors(
      focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
      focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
      unfocusedBorderColor = Color.Transparent,
    ),
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 52.dp)
      .testTag("settings_search_input"),
  )
}

/**
 * Reusable Accordion group card with leading icon badge, status subtitle,
 * optional search match count pill, animated chevron, and smooth expand/collapse body.
 */
@Composable
internal fun SettingsAccordionGroup(
  title: String,
  summary: String,
  icon: ImageVector,
  expanded: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
  matchCount: Int = 0,
  testTag: String = "",
  accentColor: Color = MaterialTheme.colorScheme.primary,
  content: @Composable ColumnScope.() -> Unit,
) {
  val chevronRotation by animateFloatAsState(
    targetValue = if (expanded) 180f else 0f,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "accordion_chevron",
  )
  val borderColor by animateColorAsState(
    targetValue = when {
      matchCount > 0 -> accentColor.copy(alpha = 0.55f)
      expanded -> MaterialTheme.colorScheme.outlineVariant
      else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    },
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "accordion_border",
  )
  val headerIconBg by animateColorAsState(
    targetValue = if (expanded || matchCount > 0) {
      accentColor.copy(alpha = 0.16f)
    } else {
      MaterialTheme.colorScheme.surfaceContainerHighest
    },
    label = "accordion_icon_bg",
  )

  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(20.dp),
    border = BorderStroke(if (matchCount > 0) 1.25.dp else 0.75.dp, borderColor),
    tonalElevation = if (expanded) 2.dp else 0.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 72.dp)
          .clip(RoundedCornerShape(20.dp))
          .clickable(onClick = onToggle)
          .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
          .padding(horizontal = 16.dp, vertical = 14.dp),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(headerIconBg),
        ) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (expanded || matchCount > 0) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp),
          )
        }
        Spacer(Modifier.width(14.dp))
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = if (expanded) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (matchCount > 0) {
          Spacer(Modifier.width(8.dp))
          Surface(
            color = accentColor.copy(alpha = 0.16f),
            shape = CircleShape,
          ) {
            Text(
              text = "$matchCount khớp",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = accentColor,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
        Spacer(Modifier.width(4.dp))
        Icon(
          imageVector = Icons.Rounded.ExpandMore,
          contentDescription = if (expanded) "Thu gọn $title" else "Mở rộng $title",
          tint = if (expanded) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier
            .size(24.dp)
            .rotate(chevronRotation),
        )
      }

      AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(
          animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
          ),
        ) + fadeIn(),
        exit = shrinkVertically(
          animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
          ),
        ) + fadeOut(),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            modifier = Modifier.padding(horizontal = 16.dp),
          )
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
          )
        }
      }
    }
  }
}

/**
 * Inner block container inside an expanded accordion group.
 * Automatically highlights with a tinted background & primary border when matched by quick search.
 */
@Composable
internal fun SettingsItemBlock(
  highlighted: Boolean,
  modifier: Modifier = Modifier,
  title: String? = null,
  subtitle: String? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  val containerColor by animateColorAsState(
    targetValue = if (highlighted) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
    } else {
      MaterialTheme.colorScheme.surfaceContainerLow
    },
    label = "item_highlight_bg",
  )
  val borderColor by animateColorAsState(
    targetValue = if (highlighted) {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
    } else {
      MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    },
    label = "item_highlight_border",
  )

  Surface(
    color = containerColor,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(if (highlighted) 1.5.dp else 0.75.dp, borderColor),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (!title.isNullOrBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
          )
          if (!subtitle.isNullOrBlank()) {
            Text(
              text = subtitle,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      content()
    }
  }
}

/**
 * Compact summary card + action button that opens a dedicated ModalBottomSheet
 * for long collections (Memory, Templates, Rules, Usage Stats).
 */
@Composable
internal fun SettingsSummarySheetAction(
  buttonLabel: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  testTag: String = "",
) {
  FilledTonalButton(
    onClick = onClick,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
  ) {
    if (icon != null) {
      Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
    }
    Text(
      text = buttonLabel,
      style = MaterialTheme.typography.labelLarge,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp))
  }
}

@Composable
internal fun SettingsSwitchRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  description: String? = null,
  switchTestTag: String = "",
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .clip(RoundedCornerShape(10.dp))
      .clickable { onCheckedChange(!checked) }
      .padding(vertical = 2.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      if (!description.isNullOrBlank()) {
        Text(
          text = description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Spacer(Modifier.width(12.dp))
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = if (switchTestTag.isNotEmpty()) Modifier.testTag(switchTestTag) else Modifier,
    )
  }
}

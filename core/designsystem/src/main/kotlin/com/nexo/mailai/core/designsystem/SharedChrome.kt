package com.nexo.mailai.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nexo.mailai.core.model.MailAccount
import kotlin.math.abs

/** Top rounded pill bar shared between Tab Hộp thư and Tab Chat (matches Gmail screenshot). */
@Composable
fun MailAiTopPillBar(
  query: String,
  placeholder: String,
  activeAccount: MailAccount?,
  onQueryChange: (String) -> Unit,
  onMenuClick: () -> Unit,
  onAvatarClick: () -> Unit,
  modifier: Modifier = Modifier,
  readOnlyHint: Boolean = false,
  onBarClick: (() -> Unit)? = null,
) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(horizontal = 16.dp, vertical = 10.dp),
  ) {
    Surface(
      color = MaterialTheme.colorScheme.surfaceVariant,
      shape = RoundedCornerShape(28.dp),
      tonalElevation = 2.dp,
      modifier = Modifier
        .fillMaxWidth()
        .height(52.dp)
        .then(if (onBarClick != null && readOnlyHint) Modifier.clickable(onClick = onBarClick) else Modifier),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 4.dp),
      ) {
        IconButton(
          onClick = onMenuClick,
          modifier = Modifier.testTag("top_bar_menu_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Menu,
            contentDescription = "Mở menu",
            tint = MaterialTheme.colorScheme.onSurface,
          )
        }
        Box(
          modifier = Modifier.weight(1f),
          contentAlignment = Alignment.CenterStart,
        ) {
          if (readOnlyHint) {
            Text(
              text = placeholder,
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          } else {
            BasicTextField(
              value = query,
              onValueChange = onQueryChange,
              singleLine = true,
              textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
              ),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                  if (query.isEmpty()) {
                    Text(
                      text = placeholder,
                      style = MaterialTheme.typography.bodyLarge,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  inner()
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("top_bar_search_input"),
            )
          }
        }
        if (query.isNotEmpty() && !readOnlyHint) {
          IconButton(
            onClick = { onQueryChange("") },
            modifier = Modifier.testTag("top_bar_clear_search"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = "Xóa tìm kiếm",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
            )
          }
        }
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onAvatarClick)
            .padding(end = 6.dp)
            .testTag("top_bar_avatar_button")
            .semantics { contentDescription = "Chuyển tài khoản Gmail" },
        ) {
          AccountAvatar(account = activeAccount, size = 34.dp)
        }
      }
    }
  }
}

/** Circular account avatar with Coil image fallback to pastel initial circle. */
@Composable
fun AccountAvatar(
  account: MailAccount?,
  size: Dp = 36.dp,
  modifier: Modifier = Modifier,
) {
  val label = account?.displayName?.ifBlank { account.email } ?: "M"
  if (!account?.avatarUrl.isNullOrBlank()) {
    AsyncImage(
      model = account.avatarUrl,
      contentDescription = label,
      contentScale = ContentScale.Crop,
      modifier = modifier
        .size(size)
        .clip(CircleShape),
    )
  } else {
    SenderAvatar(name = label, colorIndex = abs(label.hashCode()), size = size, modifier = modifier)
  }
}

/** Pastel circular sender avatar matching Gmail reference screenshot 1. */
@Composable
fun SenderAvatar(
  name: String,
  colorIndex: Int,
  size: Dp = 40.dp,
  modifier: Modifier = Modifier,
) {
  val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
  val bg = MailAiPalette.AvatarPastels[abs(colorIndex) % MailAiPalette.AvatarPastels.size]
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .size(size)
      .clip(CircleShape)
      .background(bg),
  ) {
    Text(
      text = letter,
      style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
      color = MailAiPalette.AvatarTextDark,
    )
  }
}

/** Mint-green pill badge matching "4 mới" / "4 mục mới" in screenshots. */
@Composable
fun MintBadge(text: String, modifier: Modifier = Modifier) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .clip(RoundedCornerShape(50))
      .background(MailAiPalette.MintBadge)
      .padding(horizontal = 10.dp, vertical = 3.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = MailAiPalette.MintBadgeText,
      maxLines = 1,
    )
  }
}

/** Right-rounded slate-indigo drawer pill matching Gmail Drawer screenshots 2 & 3. */
@Composable
fun MailAiDrawerPillItem(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  badgeText: String? = null,
  countText: String? = null,
  testTag: String? = null,
) {
  val pillShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)
  val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
  val contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier
      .fillMaxWidth()
      .padding(end = 12.dp)
      .height(48.dp)
      .clip(pillShape)
      .background(bgColor)
      .clickable(onClick = onClick)
      .padding(start = 20.dp, end = 16.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = contentColor,
      modifier = Modifier.size(22.dp),
    )
    Spacer(Modifier.width(18.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      ),
      color = contentColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!badgeText.isNullOrBlank()) {
      Spacer(Modifier.width(8.dp))
      MintBadge(text = badgeText)
    } else if (!countText.isNullOrBlank()) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = countText,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

enum class MainTab(val titleVi: String) {
  INBOX("Hộp thư"),
  CHAT("Chat"),
}

/** Minimal 2-tab bottom bar matching screenshot 1 (Mail icon & Chat AI icon, slate-indigo pill). */
@Composable
fun MailAiBottomBar(
  selectedTab: MainTab,
  onSelectTab: (MainTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = if (MaterialTheme.colorScheme.background == MailAiPalette.DarkCanvas) {
      MailAiPalette.DarkBottomBar
    } else {
      MaterialTheme.colorScheme.surfaceContainer
    },
    tonalElevation = 3.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    Row(
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .height(64.dp),
    ) {
      MainTab.entries.forEach { tab ->
        val selected = tab == selectedTab
        val icon = when (tab) {
          MainTab.INBOX -> if (selected) Icons.Filled.Mail else Icons.Outlined.MailOutline
          MainTab.CHAT -> if (selected) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome
        }
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .weight(1f)
            .clickable { onSelectTab(tab) }
            .padding(vertical = 8.dp)
            .testTag("bottom_tab_${tab.name.lowercase()}")
            .semantics { contentDescription = tab.titleVi },
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .width(64.dp)
              .height(34.dp)
              .clip(RoundedCornerShape(17.dp))
              .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
          ) {
            Icon(
              imageVector = icon,
              contentDescription = tab.titleVi,
              tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(22.dp),
            )
          }
        }
      }
    }
  }
}

/** Adaptive NavigationRail used on Expanded tablets/foldables. */
@Composable
fun MailAiNavRail(
  selectedTab: MainTab,
  onSelectTab: (MainTab) -> Unit,
  onMenuClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  NavigationRail(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    header = {
      IconButton(
        onClick = onMenuClick,
        modifier = Modifier
          .statusBarsPadding()
          .testTag("rail_menu_button"),
      ) {
        Icon(Icons.Filled.Menu, contentDescription = "Mở menu")
      }
    },
    modifier = modifier,
  ) {
    Spacer(Modifier.height(12.dp))
    MainTab.entries.forEach { tab ->
      val selected = tab == selectedTab
      val icon = when (tab) {
        MainTab.INBOX -> if (selected) Icons.Filled.Mail else Icons.Outlined.MailOutline
        MainTab.CHAT -> if (selected) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome
      }
      NavigationRailItem(
        selected = selected,
        onClick = { onSelectTab(tab) },
        icon = { Icon(icon, contentDescription = tab.titleVi) },
        label = { Text(tab.titleVi, maxLines = 1) },
        colors = NavigationRailItemDefaults.colors(
          indicatorColor = MaterialTheme.colorScheme.primaryContainer,
          selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
      )
    }
  }
}

@Composable
fun EmptyStateView(
  icon: ImageVector,
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  action: (@Composable () -> Unit)? = null,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier = modifier
      .fillMaxSize()
      .padding(32.dp),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .size(72.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(34.dp),
      )
    }
    Spacer(Modifier.height(16.dp))
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    if (action != null) {
      Spacer(Modifier.height(20.dp))
      action()
    }
  }
}

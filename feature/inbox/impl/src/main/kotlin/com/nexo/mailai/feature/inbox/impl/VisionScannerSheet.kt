package com.nexo.mailai.feature.inbox.impl

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

private fun createVisionCameraUri(context: Context): Uri {
  val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
  val file = File(dir, "vision_${System.currentTimeMillis()}.jpg")
  return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun readCompressedImageBytes(context: Context, uri: Uri): Pair<ByteArray, String>? = runCatching {
  val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
  val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
  bytes to mime
}.getOrNull()

/** Feature 4: Multimodal Gemini Vision scanner (receipt -> expense, document -> summary, snap -> email draft). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VisionScannerSheet(
  state: InboxAiHubState,
  onEvent: (InboxAiHubEvent) -> Unit,
) {
  val context = LocalContext.current
  var pendingUri by remember { mutableStateOf<Uri?>(null) }

  val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
    val uri = pendingUri
    if (ok && uri != null) {
      readCompressedImageBytes(context, uri)?.let { (bytes, mime) ->
        onEvent(InboxAiHubEvent.SetVisionImage(bytes, mime))
      }
    }
  }
  val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) {
      val uri = createVisionCameraUri(context)
      pendingUri = uri
      takePhotoLauncher.launch(uri)
    } else {
      Toast.makeText(context, "Cần quyền Camera để chụp ảnh quét bằng Gemini Vision.", Toast.LENGTH_SHORT).show()
    }
  }
  val pickImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri != null) {
      readCompressedImageBytes(context, uri)?.let { (bytes, mime) ->
        onEvent(InboxAiHubEvent.SetVisionImage(bytes, mime))
      }
    }
  }

  val previewBitmap = remember(state.visionImagePreviewBytes) {
    state.visionImagePreviewBytes?.let { bytes ->
      runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
    }
  }

  ModalBottomSheet(
    onDismissRequest = { onEvent(InboxAiHubEvent.CloseSheet) },
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 620.dp)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Quét ảnh Gemini Vision", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = { onEvent(InboxAiHubEvent.CloseSheet) }) {
          Icon(Icons.Outlined.Close, contentDescription = "Đóng")
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        listOf("receipt" to "Hóa đơn → Chi tiêu", "document" to "Tài liệu → Tóm tắt", "draft" to "Ảnh → Soạn Email").forEach { (id, label) ->
          FilterChip(
            selected = state.visionMode == id,
            onClick = { onEvent(InboxAiHubEvent.SetVisionMode(id)) },
            label = { Text(label) },
            modifier = Modifier.testTag("vision_mode_$id"),
          )
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
          onClick = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (granted) {
              val uri = createVisionCameraUri(context)
              pendingUri = uri
              takePhotoLauncher.launch(uri)
            } else {
              permLauncher.launch(Manifest.permission.CAMERA)
            }
          },
          modifier = Modifier.weight(1f).testTag("vision_camera_button"),
        ) {
          Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Chụp ảnh")
        }
        OutlinedButton(
          onClick = { pickImageLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
          modifier = Modifier.weight(1f).testTag("vision_gallery_button"),
        ) {
          Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Chọn ảnh")
        }
      }

      if (previewBitmap != null) {
        Image(
          bitmap = previewBitmap,
          contentDescription = "Ảnh xem trước cần phân tích",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(14.dp)),
        )
      }

      OutlinedTextField(
        value = state.visionPrompt,
        onValueChange = { onEvent(InboxAiHubEvent.UpdateVisionPrompt(it)) },
        label = { Text("Ghi chú thêm (tùy chọn)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )

      Button(
        onClick = { onEvent(InboxAiHubEvent.AnalyzeVisionImage) },
        enabled = state.visionImagePreviewBytes != null && !state.isAnalyzingVision,
        modifier = Modifier.fillMaxWidth().testTag("vision_analyze_button"),
      ) {
        if (state.isAnalyzingVision) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        else Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (state.isAnalyzingVision) "Đang đọc ảnh…" else "Phân tích bằng Gemini")
      }

      state.visionError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }

      state.visionResult?.let { res ->
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(res.title, style = MaterialTheme.typography.titleSmall)
            if (res.merchantOrSender.isNotBlank()) Text("Nơi phát hành: ${res.merchantOrSender}", style = MaterialTheme.typography.labelSmall)
            if (res.amount.isNotBlank()) Text("Số tiền: ${res.amount} ${res.currency}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (res.summary.isNotBlank()) Text(res.summary, style = MaterialTheme.typography.bodySmall)
            if (res.suggestedEmailBody.isNotBlank()) {
              Text("Bản nháp gợi ý:\n${res.suggestedEmailBody}", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
              if (res.mode == "receipt" || res.amount.isNotBlank()) {
                Button(onClick = { onEvent(InboxAiHubEvent.SaveVisionReceiptToExpenses) }, modifier = Modifier.weight(1f)) {
                  Text("Lưu chi tiêu")
                }
              }
              OutlinedButton(onClick = { onEvent(InboxAiHubEvent.OpenVisionDraftInCompose) }, modifier = Modifier.weight(1f)) {
                Text("Soạn Email")
              }
              OutlinedButton(onClick = { onEvent(InboxAiHubEvent.SendVisionSummaryToChat) }, modifier = Modifier.weight(1f)) {
                Text("Hỏi AI")
              }
            }
          }
        }
      }
      Spacer(Modifier.height(14.dp))
    }
  }
}

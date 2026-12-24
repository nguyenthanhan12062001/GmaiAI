package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nexo.mailai.core.common.MailSafetyRules
import java.util.Locale

/**
 * Vietnamese Speech-to-Text (`SpeechRecognizer`) + Text-to-Speech (`TextToSpeech`) controller (2.5).
 */
class VoiceAndTtsState(
  private val context: Context,
  private val onVoiceError: (String) -> Unit,
) {
  var isListening by mutableStateOf(false)
    private set
  var speakingMessageId by mutableStateOf<String?>(null)
    private set

  private var recognizer: SpeechRecognizer? = null
  private var tts: TextToSpeech? = null
  private var ttsReady = false
  private val mainHandler = Handler(Looper.getMainLooper())
  private var onSpeakComplete: ((String) -> Unit)? = null

  fun startListening(onResult: (String) -> Unit) {
    if (!SpeechRecognizer.isRecognitionAvailable(context)) {
      onVoiceError("Thiết bị không hỗ trợ nhận dạng giọng nói.")
      return
    }
    stopListening()
    val sr = SpeechRecognizer.createSpeechRecognizer(context)
    recognizer = sr
    sr.setRecognitionListener(object : RecognitionListener {
      override fun onReadyForSpeech(params: Bundle?) { isListening = true }
      override fun onBeginningOfSpeech() {}
      override fun onRmsChanged(rmsdB: Float) {}
      override fun onBufferReceived(buffer: ByteArray?) {}
      override fun onEndOfSpeech() { isListening = false }
      override fun onError(error: Int) {
        isListening = false
        onVoiceError("Không nhận diện được giọng nói (mã $error).")
      }
      override fun onResults(results: Bundle?) {
        isListening = false
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (text.isNotBlank()) onResult(text)
      }
      override fun onPartialResults(partialResults: Bundle?) {}
      override fun onEvent(eventType: Int, params: Bundle?) {}
    })
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
      putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói câu hỏi cho MailAI…")
    }
    isListening = true
    sr.startListening(intent)
  }

  fun stopListening() {
    runCatching { recognizer?.stopListening() }
    runCatching { recognizer?.destroy() }
    recognizer = null
    isListening = false
  }

  fun toggleSpeak(messageId: String, rawText: String, onDone: (() -> Unit)? = null) {
    if (speakingMessageId == messageId && onDone == null) {
      stopSpeaking()
      return
    }
    val cleanText = MailSafetyRules.stripMarkdownForPlainText(
      rawText.replace(Regex("```[\\s\\S]*?```"), " [đoạn mã] "),
    ).take(3_000)
    if (cleanText.isBlank()) {
      onDone?.invoke()
      return
    }

    onSpeakComplete = onDone?.let { cb -> { id -> if (id == messageId) cb() } }
    speakingMessageId = messageId
    if (tts == null) {
      tts = TextToSpeech(context) { status ->
        if (status == TextToSpeech.SUCCESS) {
          ttsReady = true
          val viRes = tts?.setLanguage(Locale.forLanguageTag("vi-VN"))
          if (viRes == TextToSpeech.LANG_MISSING_DATA || viRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.language = Locale.getDefault()
          }
          tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
              mainHandler.post {
                val cb = onSpeakComplete
                onSpeakComplete = null
                if (speakingMessageId == utteranceId) speakingMessageId = null
                if (utteranceId != null) cb?.invoke(utteranceId)
              }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
              mainHandler.post {
                val cb = onSpeakComplete
                onSpeakComplete = null
                if (speakingMessageId == utteranceId) speakingMessageId = null
                if (utteranceId != null) cb?.invoke(utteranceId)
              }
            }
          })
          tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, messageId)
        } else {
          mainHandler.post {
            speakingMessageId = null
            onSpeakComplete = null
            onVoiceError("Không khởi tạo được bộ đọc giọng nói.")
          }
        }
      }
    } else if (ttsReady) {
      tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }
  }

  fun stopSpeaking() {
    onSpeakComplete = null
    runCatching { tts?.stop() }
    speakingMessageId = null
  }

  fun release() {
    stopListening()
    stopSpeaking()
    runCatching { tts?.shutdown() }
    tts = null
  }
}

@Composable
fun rememberVoiceAndTtsState(
  context: Context,
  onVoiceError: (String) -> Unit,
): VoiceAndTtsState {
  val controller = remember(context) { VoiceAndTtsState(context, onVoiceError) }
  DisposableEffect(controller) {
    onDispose { controller.release() }
  }
  return controller
}

package com.example.data.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/**
 * Shared Firebase AI Logic helper implementing:
 * - Current supported free-tier Gemini models (`gemini-4-hydrogen` primary + `gemini-3.5-flash-lite` failover)
 * - Model-safe ThinkingLevel configuration (`LOW` on gemini-4-hydrogen, `MINIMAL` on gemini-3.5-flash-lite)
 * - Split-timeout transient failover (25s primary -> 35s fallback) on timeouts, 429, or 503/504
 * - Streaming text collection via generateContentStream()
 */
object FirebaseAiClient {
  const val PRIMARY_MODEL = "gemini-4-hydrogen"
  const val FAST_MODEL = "gemini-3.5-flash-lite"

  const val PRIMARY_TIMEOUT_MS = 25_000L
  const val FALLBACK_TIMEOUT_MS = 35_000L

  private const val TAG = "FirebaseAiClient"
  private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
  private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
  private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
  )

  fun defaultThinkingLevel(modelName: String): ThinkingLevel = when (modelName) {
    FAST_MODEL -> ThinkingLevel.MINIMAL
    else -> ThinkingLevel.LOW
  }

  fun createTextModel(
    modelName: String,
    temperature: Float = 0.25f,
    topP: Float? = null,
    maxOutputTokens: Int? = null,
    systemInstruction: Content? = null
  ): GenerativeModel {
    val level = defaultThinkingLevel(modelName)
    return Firebase.ai.generativeModel(
      modelName = modelName,
      generationConfig = generationConfig {
        this.temperature = temperature
        if (topP != null) this.topP = topP
        if (maxOutputTokens != null) this.maxOutputTokens = maxOutputTokens
        this.thinkingConfig = thinkingConfig {
          thinkingLevel = level
        }
      },
      systemInstruction = systemInstruction
    )
  }

  fun createJsonModel(
    modelName: String,
    schema: Schema,
    temperature: Float = 0.1f,
    maxOutputTokens: Int = 4096,
    systemInstruction: Content? = null
  ): GenerativeModel {
    val level = defaultThinkingLevel(modelName)
    return Firebase.ai.generativeModel(
      modelName = modelName,
      generationConfig = generationConfig {
        this.temperature = temperature
        this.responseMimeType = "application/json"
        this.responseSchema = schema
        this.maxOutputTokens = maxOutputTokens
        this.thinkingConfig = thinkingConfig {
          thinkingLevel = level
        }
      },
      systemInstruction = systemInstruction
    )
  }

  fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) {
      return true
    }
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
  }

  suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    block: suspend (GenerativeModel) -> T
  ): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FAST_MODEL", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) {
        throw e
      }
      Log.w(TAG, "Primary model hit transient error; falling back to $FAST_MODEL", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
  }

  suspend fun collectStreamText(model: GenerativeModel, prompt: String): String {
    val buffer = StringBuilder()
    model.generateContentStream(prompt).collect { chunk ->
      val delta = chunk.text
      if (!delta.isNullOrEmpty()) {
        buffer.append(delta)
      }
    }
    return buffer.toString().trim()
  }

  suspend fun collectStreamText(model: GenerativeModel, content: Content): String {
    val buffer = StringBuilder()
    model.generateContentStream(content).collect { chunk ->
      val delta = chunk.text
      if (!delta.isNullOrEmpty()) {
        buffer.append(delta)
      }
    }
    return buffer.toString().trim()
  }
}

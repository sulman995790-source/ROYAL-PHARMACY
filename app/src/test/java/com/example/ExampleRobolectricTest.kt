package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.FirebaseAiClient
import com.example.data.ai.mapGeminiFreeTierError
import com.example.service.StockAlertBackgroundService
import com.google.firebase.ai.type.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("ROYAL PHARMACY", appName)
  }

  @Test
  fun `salt word boundary avoids spironolactone matching iron`() {
    val service = com.example.data.clinical.DrugInteractionService()
    assertFalse(service.matchesSaltToken("spironolactone 50mg", "iron"))
    assertTrue(service.matchesSaltToken("ferrous ascorbate (iron) 100mg", "iron"))
    assertTrue(service.matchesSaltToken("warfarin sodium 5mg", "warfarin"))
  }

  @Test
  fun `expiry date parser supports MM-YY, YYYY-MM, and YYYY-MM-DD formats`() {
    val pastDays = StockAlertBackgroundService.calculateDaysToExpiry("10/20")
    assertTrue("Past MM/YY should be negative, got $pastDays", pastDays < 0)

    val pastIso = StockAlertBackgroundService.calculateDaysToExpiry("2020-02-28")
    assertTrue("Past YYYY-MM-DD should be negative, got $pastIso", pastIso < 0)

    val futureYm = StockAlertBackgroundService.calculateDaysToExpiry("2035-02")
    assertTrue("Future YYYY-MM should be > 1000 days, got $futureYm", futureYm > 1000)

    val futureIso = StockAlertBackgroundService.calculateDaysToExpiry("2035-12-31")
    assertTrue("Future YYYY-MM-DD should be > 1000 days, got $futureIso", futureIso > 1000)

    val blankDefault = StockAlertBackgroundService.calculateDaysToExpiry("")
    assertEquals(999, blankDefault)
  }

  @Test
  fun `firebase ai client uses supported models and safe thinking levels`() {
    assertEquals("gemini-4-hydrogen", FirebaseAiClient.PRIMARY_MODEL)
    assertEquals("gemini-3.5-flash-lite", FirebaseAiClient.FAST_MODEL)
    assertEquals(ThinkingLevel.LOW, FirebaseAiClient.defaultThinkingLevel(FirebaseAiClient.PRIMARY_MODEL))
    assertEquals(ThinkingLevel.MINIMAL, FirebaseAiClient.defaultThinkingLevel(FirebaseAiClient.FAST_MODEL))

    val rateLimitMsg = mapGeminiFreeTierError(RuntimeException("HTTP 429 RESOURCE_EXHAUSTED"))
    assertTrue(rateLimitMsg.contains("rate limit", ignoreCase = true))
  }
}

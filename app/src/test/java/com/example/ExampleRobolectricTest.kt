package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
    org.junit.Assert.assertFalse(
      service.matchesSaltToken("spironolactone 50mg", "iron")
    )
    org.junit.Assert.assertTrue(
      service.matchesSaltToken("ferrous ascorbate (iron) 100mg", "iron")
    )
    org.junit.Assert.assertTrue(
      service.matchesSaltToken("warfarin sodium 5mg", "warfarin")
    )
  }
}

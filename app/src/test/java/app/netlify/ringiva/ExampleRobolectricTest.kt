package app.netlify.ringiva

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.netlify.ringiva.data.preferences.CountryDialingHelper
import app.netlify.ringiva.data.preferences.RingivaPreferences
import app.netlify.ringiva.sip.SipDigestAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    assertEquals("Ringiva", appName)
  }

  @Test
  fun `verify DeveloperConfig values`() {
    assertEquals("Ringiva", DeveloperConfig.APP_NAME)
    assertEquals("Samim Mandal", DeveloperConfig.DEVELOPER_NAME)
    assertEquals("@thesamimmandal", DeveloperConfig.DEVELOPER_HANDLE)
    assertEquals("hello.ringiva@gmail.com", DeveloperConfig.DEVELOPER_EMAIL)
  }

  @Test
  fun `verify SipDigestAuth computation`() {
    val response = SipDigestAuth.calculateDigestResponse(
      username = "1001",
      realm = "sip.voiphone.org",
      password = "secretpassword",
      method = "REGISTER",
      uri = "sip:sip.voiphone.org",
      nonce = "4f28a9b1c0"
    )
    assertNotNull(response)
    assertEquals(32, response.length) // Valid MD5 hex length
  }

  @Test
  fun `verify default country is India on fresh install`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = RingivaPreferences(context)
    val country = prefs.selectedCountry.value

    assertEquals("IN", country.isoCode)
    assertEquals("India", country.countryName)
    assertEquals("+91", country.dialCode)
    assertEquals("🇮🇳", country.flagEmoji)
  }

  @Test
  fun `verify number normalization with India selected`() {
    val india = CountryDialingHelper.DEFAULT_COUNTRY

    // 1. National Indian number: 9876543210 -> +919876543210
    assertEquals("+919876543210", CountryDialingHelper.normalizeOutgoingNumber("9876543210", india))

    // 2. Trunk prefix: 09876543210 -> +919876543210
    assertEquals("+919876543210", CountryDialingHelper.normalizeOutgoingNumber("09876543210", india))

    // 3. User typed 919876543210 -> must NOT duplicate (+91919876543210)
    assertEquals("+919876543210", CountryDialingHelper.normalizeOutgoingNumber("919876543210", india))

    // 4. International number with '+' -> untouched
    assertEquals("+8801712345678", CountryDialingHelper.normalizeOutgoingNumber("+8801712345678", india))

    // 5. SIP URI -> untouched
    assertEquals("sip:user@example.com", CountryDialingHelper.normalizeOutgoingNumber("sip:user@example.com", india))

    // 6. PBX extension or feature code -> untouched
    assertEquals("*43", CountryDialingHelper.normalizeOutgoingNumber("*43", india))
    assertEquals("1001", CountryDialingHelper.normalizeOutgoingNumber("1001", india))
  }

  @Test
  fun `verify country change and reset to India`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = RingivaPreferences(context)

    // User selects Bangladesh
    val bangladesh = CountryDialingHelper.findByIso("BD")
    prefs.updateSelectedCountry(bangladesh)
    assertEquals("BD", prefs.selectedCountry.value.isoCode)
    assertEquals("+880", prefs.selectedCountry.value.dialCode)

    // Reset to India
    prefs.resetToDefaultCountry()
    assertEquals("IN", prefs.selectedCountry.value.isoCode)
    assertEquals("+91", prefs.selectedCountry.value.dialCode)
  }
}

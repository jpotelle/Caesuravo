package com.kt.caesuravo.core.common

import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class EnglishAppContextTest {

    @Test
    fun wrapsNonEnglishSystemContextInEnglish() {
        val application = RuntimeEnvironment.getApplication() as Context
        val spanishConfiguration = Configuration(application.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es"))
        }
        val spanishContext = application.createConfigurationContext(spanishConfiguration)
        spanishContext.getSharedPreferences("app_language", Context.MODE_PRIVATE)
            .edit()
            .putString("language_tag", "ta")
            .commit()

        val wrapped = EnglishAppContext.wrap(spanishContext)

        assertEquals("en", wrapped.resources.configuration.locale.language)
    }
}

package com.kt.caesuravo.core.common

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** Provides an English application UI without changing the language of book content or processing. */
object EnglishAppContext {
    fun wrap(base: Context): Context {
        val configuration = Configuration(base.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setLocales(LocaleList(Locale.ENGLISH))
            }
        }
        return base.createConfigurationContext(configuration)
    }
}

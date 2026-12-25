package dev.mjwatch.core

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes

class WatchApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.initialize(this)
    }
}

object AppLanguage {
    @Volatile private var application: Application? = null
    private var localizedResources: Resources? = null
    private var resourceConfiguration: Configuration? = null
    private var resourceLanguage: String? = null

    val locale: java.util.Locale
        get() = resources()?.configuration?.locales?.get(0) ?: java.util.Locale.getDefault()

    internal fun initialize(app: Application) {
        application = app
    }

    fun preference(context: Context): String {
        return if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales[0]?.language.orEmpty()
        } else {
            context.getSharedPreferences("app-language", Context.MODE_PRIVATE).getString("language", "").orEmpty()
        }
    }

    fun set(activity: Activity, language: String) {
        require(language.isEmpty() || language == "en" || language == "ru")
        if (preference(activity) == language) return
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language)
        } else {
            activity.getSharedPreferences("app-language", Context.MODE_PRIVATE).edit().putString("language", language).apply()
            activity.recreate()
        }
    }

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val language = preference(context)
        if (language.isEmpty()) return context
        return context.createConfigurationContext(Configuration().apply {
            setLocales(LocaleList.forLanguageTags(language))
        })
    }

    @Synchronized internal fun resources(): Resources? {
        val context = application ?: return null
        val configuration = context.resources.configuration
        val override = if (Build.VERSION.SDK_INT < 33) preference(context) else ""
        if (resourceConfiguration != configuration || resourceLanguage != override) {
            // Android can update this Configuration in place while a background
            // request creates resources. Use the same snapshot for the cache key.
            val snapshot = Configuration(configuration)
            val configuredLocales = snapshot.locales
            val supported = (0 until configuredLocales.size()).map { configuredLocales[it] }
                .firstOrNull { it.language == "ru" || it.language == "en" }
            val locales = when {
                override.isNotEmpty() -> LocaleList.forLanguageTags(override)
                supported != null -> LocaleList(supported)
                else -> LocaleList.forLanguageTags("en")
            }
            localizedResources = context.createConfigurationContext(Configuration().apply { setLocales(locales) }).resources
            resourceConfiguration = snapshot
            resourceLanguage = override
        }
        return localizedResources
    }
}

fun appText(@StringRes id: Int, vararg args: Any?): String =
    checkNotNull(AppLanguage.resources()).let { if (args.isEmpty()) it.getString(id) else it.getString(id, *args) }

fun appTextOr(@StringRes id: Int, fallback: String, vararg args: Any?): String =
    AppLanguage.resources()?.let { if (args.isEmpty()) it.getString(id) else it.getString(id, *args) } ?: fallback

fun appQuantityText(id: Int, count: Int, vararg args: Any?): String =
    checkNotNull(AppLanguage.resources()).getQuantityString(id, count, *args)

package app.morningroutine

import android.app.Application
import android.app.LocaleManager
import android.os.LocaleList
import app.morningroutine.alarm.Alarms
import app.morningroutine.data.Store
import app.morningroutine.web.WebServer

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Alarms.ensureChannel(this)
        val store = Store.get(this)
        var lastUi = store.settings.value.uiLanguage
        store.onSettingsChanged { s ->
            Alarms.scheduleNext(this)
            WebServer.apply(this, s)
            if (s.uiLanguage != lastUi) {
                lastUi = s.uiLanguage
                applyUiLanguage(s.uiLanguage)
            }
        }
        Alarms.scheduleNext(this)
        WebServer.apply(this, store.settings.value)
    }

    fun applyUiLanguage(tag: String) {
        getSystemService(LocaleManager::class.java).applicationLocales =
            if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }
}

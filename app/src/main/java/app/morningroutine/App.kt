package app.morningroutine

import android.app.Application
import android.app.LocaleManager
import android.os.LocaleList
import app.morningroutine.alarm.Alarms
import app.morningroutine.data.Store
import app.morningroutine.sound.VolumeMemory
import app.morningroutine.web.WebServer

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Alarms.ensureChannel(this)
        // A routine that was killed half-way could not put the volume back: do it now.
        VolumeMemory.restoreLeftovers(this)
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
        ServerSync.scheduleTick(this)
        ServerSync.get(this).syncSoon()
    }

    fun applyUiLanguage(tag: String) {
        getSystemService(LocaleManager::class.java).applicationLocales =
            if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }
}

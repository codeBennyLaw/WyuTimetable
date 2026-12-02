package cn.wyu.timetable.ui

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActivitySyncLifecycleTest {
    @Test fun recreationReplacesTheHandlersAndClosingReleasesTheNewOwnersHandlers() {
        var releasedSync: ((String) -> Unit)? = null
        var releasedLogin: ((String) -> Unit)? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var initialSync: (String) -> Unit
            lateinit var initialLogin: (String) -> Unit
            scenario.onActivity {
                initialSync = checkNotNull(AppCore.syncEngine.afterSync)
                initialLogin = checkNotNull(AppCore.session.onReLoginNeeded)
            }
            scenario.recreate()
            scenario.onActivity {
                releasedSync = checkNotNull(AppCore.syncEngine.afterSync)
                releasedLogin = checkNotNull(AppCore.session.onReLoginNeeded)
                assertNotSame(initialSync, releasedSync)
                assertNotSame(initialLogin, releasedLogin)
            }
        }
        assertNotSame(releasedSync, AppCore.syncEngine.afterSync)
        assertNotSame(releasedLogin, AppCore.session.onReLoginNeeded)
    }
}

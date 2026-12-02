package cn.wyu.timetable

import android.content.Intent
import android.os.Bundle
import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
class MainThreadIoTest {
    @Test fun bootReceiverDispatchDoesNotReadOrWriteDiskOnMain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val violations = mutableListOf<String>()
        instrumentation.runOnMainSync {
            val previous = StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder()
                .detectDiskReads().detectDiskWrites()
                .penaltyListener({ it.run() }) { violations += it.javaClass.simpleName }.build())
            try {
                ReminderRebootReceiver().onReceive(instrumentation.targetContext, Intent(Intent.ACTION_BOOT_COMPLETED))
            } finally { StrictMode.setThreadPolicy(previous) }
        }
        instrumentation.sendStatus(2, Bundle().apply { putInt("bootReceiverMainIo", violations.size) })
        assertTrue(violations.joinToString(), violations.isEmpty())
    }
}

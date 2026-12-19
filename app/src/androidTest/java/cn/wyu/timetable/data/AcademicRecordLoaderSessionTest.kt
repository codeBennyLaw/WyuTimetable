package cn.wyu.timetable.data

import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

class AcademicRecordLoaderSessionTest {
    @Test fun examAndGradeRequestsShareTheBatchSessionAndCachedReadsDoNotProbe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AppCore.init(context)
        assertNull("仅在无真实账号的独立模拟器运行", AppCore.account.get())
        val owner = "record-loader-fixture"
        val semester = "209901"
        val sessions = AtomicInteger()
        val paths = mutableListOf<String>()
        val engine = HttpEngine(CookieJar()) { url ->
            paths += url.path
            val body = if (url.path.endsWith("kccjDatas")) {
                """{"total":1,"rows":[{"kcmc":"样例成绩","xnxqdm":"209901","zcj":80,"xf":2}]}"""
            } else if (url.path.endsWith("paginateXsksrw")) """{"total":0,"rows":[]}""" else "<html></html>"
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = 200
                override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
                override fun getOutputStream() = ByteArrayOutputStream()
                override fun getHeaderFields() = emptyMap<String, List<String>>()
            }
        }
        try {
            AppCore.account.save(owner, "样例", null, null)
            val snapshot = AcademicRecordLoader(owner, true, { true }) {
                assertEquals(owner, it)
                sessions.incrementAndGet()
                engine
            }.exams(semester)
            assertNull(snapshot.error)
            assertTrue(paths.any { it.endsWith("paginateXsksrw") })
            assertTrue(paths.any { it.endsWith("kccjDatas") })
            assertEquals(1, sessions.get())
            assertEquals("样例成绩", snapshot.rows.single { it.grade != null }.title)
            val requestCount = paths.size
            val cached = AcademicRecordLoader(owner, false, { true }) { fail("本地快照不应校验登录"); engine }.exams(semester)
            assertEquals(snapshot.rows, cached.rows)
            assertEquals(requestCount, paths.size)
            var failedSessions = 0
            val offline = AcademicRecordLoader(owner, true, { true }) {
                failedSessions++
                throw HttpEngine.ConnectionUnavailable()
            }.exams(semester)
            assertEquals("同一刷新中认证失败也不能重复重登", 1, failedSessions)
            assertEquals(snapshot.rows, offline.rows)
            assertNotNull(offline.error)
            assertFalse(offline.needsLogin)
        } finally {
            AppCore.courses.deleteSemesters(listOf(semester))
            AppCore.session.logout()
            AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(owner))
            AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf(owner))
        }
    }
}

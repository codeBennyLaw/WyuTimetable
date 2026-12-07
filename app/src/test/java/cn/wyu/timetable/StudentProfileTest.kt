package cn.wyu.timetable

import cn.wyu.timetable.net.StudentProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StudentProfileTest {
    @Test fun readsTheFiveLabelValuesFromThePortalTable() {
        val html = """
            <table>
                <tr><td>学 号：</td><td><label>000123</label></td><td>姓名：</td><td><label>样例姓名</label></td></tr>
                <tr><td>＊ 院系名称：</td><td><label>样例学院</label></td><td>专业：</td><td><label>软件工程（工业软件） - </label></td></tr>
                <tr><td>班级：</td><td><label>240001</label></td><td>证件号码：</td><td><input value="fixture"></td></tr>
            </table>
        """.trimIndent()
        assertEquals(StudentProfile("000123", "样例姓名", "样例学院", "软件工程（工业软件）", "240001"),
            StudentProfile.parse(html))
    }

    @Test fun leavesMissingDetailsEmptyAndRejectsAnUnrelatedPage() {
        assertEquals(StudentProfile("", "样例姓名", "", "", ""),
            StudentProfile.parse("<table><tr><th>姓名</th><td>样例姓名</td><th>院系</th><td>无</td></tr></table>"))
        assertNull(StudentProfile.parse("<form id='login-form'><input name='username'></form>"))
    }
}

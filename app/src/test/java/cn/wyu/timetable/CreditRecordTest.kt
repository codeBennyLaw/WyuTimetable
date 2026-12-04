package cn.wyu.timetable

import cn.wyu.timetable.net.AcademicReadClient

import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.sync.AcademicReadChanges
import org.junit.Assert.*
import org.junit.Test

class CreditRecordTest {
    private val empty = """{"total":0,"rows":[]}"""
    private fun record(recognized: String = "0.75", status: String = "审核通过", name: String = "志愿服务") =
        """{"sbxfdm":"fixture-credit","xmmc":"$name","xmflmc":"社会实践","xmlxmc":"其他拓展训练",
            "sqxf":1.5,"rdxf":$recognized,"shztmc":"$status","cjsj":"2031-05-06 11:22:33"}"""
    private fun body(row: String = record()) = """{"total":1,"rows":[$row]}"""

    @Test fun decodesConfirmedCreditsAndUsesCategoryForAnUnnamedProject() {
        val item = AcademicContent.credits(body(record(name = ""))).single()
        assertEquals("社会实践", item.title)
        assertEquals("0.75", item.recognized)
        assertEquals("审核通过", item.status); assertEquals("2031-05-06", item.createdDate)
    }

    @Test fun missingRecognitionDoesNotBorrowRequestedCreditAndZeroIsNotMissing() {
        assertEquals("", AcademicContent.credits(body(record(recognized = "null", status = "审核中"))).single().recognized)
        assertEquals("0", AcademicContent.credits(body(record(recognized = "0.00", status = "未通过"))).single().recognized)
    }

    @Test fun rejectsErrorsPartialPagesAndUnrecognizedRowsWithoutTurningThemIntoEmptyResults() {
        listOf("""{"code":500,"total":0,"rows":[]}""", """{"total":2,"rows":[${record()}]}""",
            """{"total":1,"rows":[{}]}""", body(record("-1")), body(record("\"invalid\""))).forEach {
            assertTrue(runCatching { AcademicContent.credits(it) }.isFailure)
        }
        assertTrue(AcademicContent.credits(empty).isEmpty())
    }

    @Test fun creditAdditionRemovalAmountAndApprovalChangesAreDetected() {
        assertTrue(AcademicReadChanges.between("CREDITS", empty, body()).single().startsWith("新增："))
        assertTrue(AcademicReadChanges.between("CREDITS", body(), empty).single().startsWith("移除："))
        val amount = AcademicReadChanges.between("CREDITS", body(), body(record("1.25"))).single()
        assertTrue(amount.startsWith("变更：")); assertTrue(amount.contains("认定 1.25 学分"))
        assertTrue(AcademicReadChanges.between("CREDITS", body(record(status = "审核中")), body()).single().contains("审核通过"))
    }

    @Test fun hiddenRequestedCreditChangesDoNotPromptButRecognitionAndApprovalStillDo() {
        for (value in listOf("2.5", "\"待录入\"", "-1", "null")) {
            val changedRequest = body().replace("\"sqxf\":1.5", "\"sqxf\":$value")
            assertEquals(AcademicContent.credits(body()), AcademicContent.credits(changedRequest))
            assertTrue(AcademicReadChanges.between("CREDITS", body(), changedRequest).isEmpty())
            assertEquals(AcademicReadChanges.fingerprint("CREDITS", body()), AcademicReadChanges.fingerprint("CREDITS", changedRequest))
        }
        assertTrue(AcademicContent.credits(body()).single().isApproved)
        assertFalse(AcademicContent.credits(body(record(status = "审核不通过"))).single().isApproved)
    }

    @Test fun totalUsesExactDecimalsAndExcludesPendingRejectedAndMissingRecognition() {
        val rows = listOf(record("0.1"), record("0.20"), record("8.5", "审核中"),
            record("9.9", "审核不通过"), record("null"))
        val decoded = AcademicContent.credits("""{"total":${rows.size},"rows":[${rows.joinToString(",")}]}""")
        assertEquals("0.3", CreditRecord.total(decoded))
        assertEquals("0", CreditRecord.total(emptyList()))
        assertEquals("0", CreditRecord.total(AcademicContent.credits(body(record("0")))))
        assertEquals("0", CreditRecord.total(AcademicContent.credits(body(record("3.5", "尚未审核通过")))))
    }

    @Test fun hiddenProvisionalAmountsDoNotPromptBeforeApproval() {
        val pending = body(record("1.5", "审核中"))
        val changed = body(record("2.5", "审核中"))
        assertTrue(AcademicReadChanges.between("CREDITS", pending, changed).isEmpty())
        assertTrue(AcademicReadChanges.between("CREDITS", changed, body(record("2.5"))).single().contains("认定 2.5 学分"))
    }

    @Test fun numericFormattingPaginationOrderAndIdentityFieldsDoNotPrompt() {
        val a = record("0.7500")
        val b = record("0.75").replace("fixture-credit", "fixture-other").replace("志愿服务", "专业竞赛")
        val first = """{"total":2,"rows":[$a,$b]}"""
        val second = """{"total":2,"rows":[$b,${record().dropLast(1)},"xsxm":"不可展示的姓名","lastshr":"不可展示的审核人"}]}"""
        assertTrue(AcademicReadChanges.between("CREDITS", first, second).isEmpty())
        assertEquals(AcademicReadChanges.fingerprint("CREDITS", first), AcademicReadChanges.fingerprint("CREDITS", second))
    }

    @Test fun completePagingKeepsAllRecordsAcrossTerms() {
        val client = AcademicReadClient(HttpEngine(CookieJar()))
        val merged = client.pages { n -> """{"total":2,"rows":[${record().dropLast(1)},"xnxqmc":"${if (n == 1) "2030-2031-1" else "2030-2031-2"}"}]}""" }
        assertEquals(2, AcademicContent.credits(merged).size)
    }
}

package dev.musaed.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.musaed.app.data.ApiKey
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A report the model writes as a Word document and as a PDF, on the phone, in Arabic.
 *
 * The turn asks for both formats from one body: headings, Arabic prose with figures and dates
 * inside it, bullets, and a table. What is asserted here is the flow the user sees - the file card,
 * the card opening the report inside the app, and the separate button that hands it out - and the
 * files themselves are copied into the run's exports folder, so the pictures and the documents can
 * be opened by a person instead of taken on trust.
 */
class ReportExportTest : AppUiTest() {

    private val provider = MockWebServer()
    private val request = AtomicInteger(0)

    private fun sse(payload: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: $payload\n\ndata: [DONE]\n\n")

    private fun toolCall(id: String, name: String, format: String, body: String): MockResponse {
        val arguments = JsonPrimitive(
            """{"name":${JsonPrimitive(name)},"format":${JsonPrimitive(format)},"content":${JsonPrimitive(body)}}"""
        )
        val call = """{"tool_calls":[{"index":0,"id":${JsonPrimitive(id)},"function":{"name":"musaed__write_file","arguments":$arguments}}]}"""
        return sse("""{"choices":[{"delta":$call}]}""")
    }

    @After
    fun stopProvider() {
        runCatching { provider.shutdown() }
    }

    private fun seed(baseUrl: String) {
        Graph.settings.update { it.copy(onboardingDone = true) }
        Graph.settings.upsertKey(
            ApiKey(
                label = "test",
                baseUrl = baseUrl,
                model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
                apiKey = "nvapi-report-test"
            )
        )
        scenario.close()
        scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        runCatching { Graph.chat.newChat() }
        compose.waitForIdle()
    }

    /** The report the model asks for: a real mix of what a company report holds. */
    private val report = """
        # تقرير التسوية البنكية
        @ العميل: شركة النور للتجارة
        @ الفترة: من 2026-12-01 إلى 2026-12-31

        ## الملخص التنفيذي
        إجمالي الإيرادات 1,234,567.89 ريال، والمصروفات 987,654.32 ريال، والصافي 246,913.57 ريال.
        وقد تمت مطابقة 98% من الحركات مع كشف البنك، وبلغ عدد الحركات المطابقة 1,204 من أصل 1,229 حركة.

        - رصيد البنك 1,234,567.89 ريال
        - رصيد الدفتر 1,234,567.89 ريال
        - الفرق 0.00 ريال

        ## تفاصيل الحركات
        | البند | المبلغ (ريال) | النسبة |
        | --- | --- | --- |
        | إيرادات المبيعات | 1,234,567.89 | 78% |
        | مصروفات التشغيل | 987,654.32 | 62% |
        | صافي الربح | 246,913.57 | 16% |

        ### ملاحظات المراجعة
        تمت مراجعة الحسابات في 2026-12-15 الساعة 14:30، وتم اعتماد القيود فوق 50,000 ريال
        من المدير المالي. الأرقام بالريال السعودي (SAR) وتشمل ضريبة القيمة المضافة 15%.
    """.trimIndent()

    private fun exportsDir(): File = File(app.filesDir, "exports").apply { mkdirs() }

    @Test
    fun aReportIsWrittenAsWordAndPdfAndOpensInsideTheApp() {
        provider.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.path.orEmpty().endsWith("/chat/completions")) {
                    return MockResponse().setResponseCode(404)
                }
                return when (this@ReportExportTest.request.incrementAndGet()) {
                    1 -> toolCall("report-docx", "تقرير-التسوية.docx", "docx", report)
                    2 -> toolCall("report-pdf", "تقرير-التسوية.pdf", "pdf", report)
                    else -> sse("""{"choices":[{"delta":{"content":"جاهز، الملفين تحت"}}]}""")
                }
            }
        }
        provider.start()
        seed(provider.url("").toString())

        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "اعمل تقرير التسوية وورد و PDF")
        tapDesc("إرسال")
        waitForText("جاهز، الملفين تحت", 120_000)

        val artifacts = Graph.artifacts.artifacts.value
        val docx = artifacts.lastOrNull { it.callId == "report-docx" }
        val pdf = artifacts.lastOrNull { it.callId == "report-pdf" }
        assertTrue("the Word report was not written for the call", docx != null)
        assertTrue("the PDF report was not written for the call", pdf != null)
        assertEquals("the Word file has its own extension", "docx", docx!!.name.substringAfterLast('.'))
        assertEquals("the PDF has its own extension", "pdf", pdf!!.name.substringAfterLast('.'))
        assertTrue("a report is more than a header: ${docx.sizeBytes} bytes", docx.sizeBytes > 3_000)
        assertTrue("a report with an embedded font is not tiny: ${pdf.sizeBytes} bytes", pdf.sizeBytes > 100_000)

        // The files themselves, out of the app and into the run's exports folder: a claim about a
        // document is only worth something if the document can be opened.
        val folder = exportsDir()
        for (artifact in listOf(docx, pdf)) {
            val source = File(Graph.artifacts.pathOf(artifact))
            val target = File(folder, artifact.name)
            source.copyTo(target, overwrite = true)
            assertTrue("the exported copy is the file itself", target.length() == source.length())
        }
        File(folder, "report-export.txt").writeText(
            listOf(docx, pdf).joinToString("\n") { "${it.name} ${it.sizeBytes} bytes" }
        )

        // The card, in the turn that wrote it.
        assertTrue("the Word card never appeared", scrollToText(docx.name))
        shoot("report-01-card-docx")

        // Tapping the card opens the report inside the app, not in another one.
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val card = device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(docx.name)), 10_000)
        assertTrue("the Word card was not on screen", card != null)
        card!!.click()
        awaitTrue(30_000) { hasText("التسوية") }
        assertTrue(
            "the Word report did not open inside the app",
            hasText("التسوية") && device.currentPackageName == app.packageName
        )
        shoot("report-02-preview-docx")
        device.pressBack()
        awaitTrue(20_000) { hasText(docx.name) }

        // And the PDF, which is the one that has to have been shaped and laid out here.
        val pdfCard = device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(pdf.name)), 10_000)
        assertTrue("the PDF card was not on screen", pdfCard != null)
        pdfCard!!.click()
        // The preview of a PDF is the page drawn from the file, so what is asserted is the page's
        // own caption: the report is on screen, not the app's reading of it.
        awaitTrue(30_000) { hasText("صفحة 1 من 1") }
        assertTrue(
            "the PDF did not open inside the app",
            hasText("صفحة 1 من 1") && device.currentPackageName == app.packageName
        )
        shoot("report-03-preview-pdf")
        device.pressBack()
        awaitTrue(20_000) { hasText(pdf.name) }

        // The separate control that hands the file to another app is still there, beside the card.
        assertTrue("the open-with control is gone", hasText("فتح باستخدام"))
        shoot("report-04-card-and-open-with")
    }
}

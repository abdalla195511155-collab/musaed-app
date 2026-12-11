package dev.musaed.app

import org.junit.Test

/** Every row in the drawer, and every row in the account sheet. */
class DrawerNavTest : AppUiTest() {

    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun everyDrawerDestinationOpens() {
        waitForText("إيه اللي في دماغك")

        drawer("المشاريع")
        waitForText("مفيش مشاريع لسه")
        back()

        drawer("المخرجات")
        waitForText("الكل")
        back()

        drawer("استكشف (بيتا)")
        waitForText("ضيف إضافة من GitHub")
        tap("ضيف إضافة من GitHub")
        waitForText("بحث في الإضافات")
        back()
        tap("ضيف كونكتور MCP")
        waitForText("ضيف كونكتور")
        back()
        tap("اتفرج على ريبو GitHub")
        waitForText("owner/repo")
        back()
        back()

        drawer("الإضافات")
        waitForText("بحث في الإضافات")
        back()

        drawer("المهارات")
        waitForDesc("ضيف مهارة")
        back()

        drawer("محادثة جديدة")
        waitForText("إيه اللي في دماغك")
    }

    @Test
    fun accountSheetRowsAllRespond() {
        openDrawer()
        tap("على الجهاز")
        waitForText("عبدالله أحمد")

        // Each row is tapped; the ones that only post a snackbar keep the sheet open, which is
        // what the next tap needs. Snackbar text is transient, so it is not what is asserted.
        tap("اللغة")
        tap("مساعدة")
        tap("ترقية الخطة")
        tap("تسجيل الخروج")

        tap("التطبيقات والإضافات")
        waitForText("بحث في الإضافات")
        back()

        openDrawer()
        tap("على الجهاز")
        tap("الإعدادات")
        waitForText("المفاتيح والموديل")
    }
}

package dev.musaed.app

import org.junit.Test

/** Every row in the drawer, and every row in the account sheet. */
class DrawerNavTest : AppUiTest() {

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun everyDrawerDestinationOpens() {
        waitForText("إيه اللي في دماغك")

        drawer("المشاريع")
        waitForText("مشروع جديد")
        back()

        drawer("المخرجات")
        waitForText("الكل")
        back()

        drawer("استكشف (بيتا)")
        waitForText("استكشف (بيتا)")
        back()

        drawer("الإضافات")
        waitForText("إضافات")
        back()

        drawer("المهارات")
        waitForText("المهارات")
        back()

        drawer("محادثة جديدة")
        waitForText("إيه اللي في دماغك")
    }

    @Test
    fun accountSheetRowsAllRespond() {
        openDrawer()
        tap("على الجهاز")
        waitForText("عبدالله أحمد")

        tap("اللغة")
        waitForText("v2")
        tap("مساعدة")
        waitForText("مركز المساعدة")
        tap("ترقية الخطة")
        waitForText("بتدفع للمزوّد مباشرة")
        tap("تسجيل الخروج")
        waitForText("مفيش حساب متوصل")

        tap("التطبيقات والإضافات")
        waitForText("إضافات")
        back()

        openDrawer()
        tap("على الجهاز")
        tap("الإعدادات")
        waitForText("المفاتيح والموديل")
    }
}

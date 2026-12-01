package com.apingu.purchasesales.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.apingu.purchasesales.BuildConfig
import com.apingu.purchasesales.MainActivity
import com.apingu.purchasesales.PurchaseSalesApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real application screens, populated with disposable synthetic legacy records. */
@RunWith(AndroidJUnit4::class)
class ResponsiveLayoutTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun screenTitle(expected:String) {
        rule.waitForIdle()
        rule.onNodeWithTag("page-title").assertIsDisplayed().assertTextEquals(expected)
    }

    private fun snapshot(name:String) {
        val app=rule.activity.application as PurchaseSalesApplication
        val prefix=InstrumentationRegistry.getArguments().getString("layoutProfile","layout")
            .replace(Regex("[^a-zA-Z0-9_-]"),"_")
        val folder=requireNotNull(app.getExternalFilesDir("layout-checks"))
        folder.mkdirs()
        val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        if(image!=null){
            File(folder,"$prefix-$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
            image.recycle()
        }
    }

    private fun checkFrame(){
        val frame=rule.onNodeWithTag("app-safe-content",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val selector=rule.onNodeWithTag("business-selector",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val title=rule.onNodeWithTag("page-title",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val nav=rule.onNodeWithTag("main-navigation",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val density=rule.activity.resources.displayMetrics.density
        assertTrue("Business selector is outside the safe area",selector.top >= frame.top-2 && selector.bottom <= frame.bottom+2)
        assertTrue("Navigation is outside the safe area",nav.top >= frame.top-2 && nav.bottom <= frame.bottom+2)
        assertTrue("Page title has been pushed below the business selector",title.top-selector.bottom <= 40*density)
        assertTrue("Page title overlaps selector",title.top >= selector.bottom-2)
        assertTrue("Title must have positive size",title.width>0 && title.height>0)
    }

    private fun go(route:String,title:String) {
        val item=rule.onNodeWithTag("nav-$route")
        if(!item.isDisplayed())item.performScrollTo()
        item.assertIsDisplayed().performClick()
        screenTitle(title)
        checkFrame()
        snapshot(route)
    }

    @Test fun allMainPagesRemainReachableAndScroll() {
        assertFalse("UI test must not contact real cloud accounts",BuildConfig.CLOUD_BACKUP_ENABLED)
        val app=rule.activity.application as PurchaseSalesApplication
        runBlocking {
            val periods=app.database.dao().getAccountingPeriods()
            val period=periods.first{20500L in it.startEpochDay..it.endEpochDay}
            app.repository.selectAccountingPeriod(period.id)
        }
        rule.waitForIdle()
        val notice=rule.onAllNodesWithText("Got it")
        if(notice.fetchSemanticsNodes().isNotEmpty())notice[0].performClick()
        rule.waitForIdle()
        val configuration=rule.activity.resources.configuration
        println("UI PROFILE widthDp=${configuration.screenWidthDp} heightDp=${configuration.screenHeightDp} fontScale=${configuration.fontScale}")
        screenTitle("Overview")
        checkFrame()
        snapshot("overview")
        go("purchases","Purchases")
        rule.onNodeWithTag("purchases-list").assertIsDisplayed()
        go("inventory","Inventory")
        go("sales","Sales")
        rule.onNodeWithTag("sales-list").performScrollToNode(hasText("LEG-CI-001"))
        rule.onNodeWithText("LEG-CI-001").assertIsDisplayed()
        if(configuration.screenHeightDp>=640 && configuration.fontScale<=1.15f){
            rule.onNodeWithTag("sales-list").performScrollToNode(hasContentDescription("Invoice actions"))
            rule.onNodeWithContentDescription("Invoice actions").performScrollTo().performClick()
            rule.onNodeWithText("Download PDF").assertIsDisplayed()
            rule.onNodeWithText("Issue credit note").assertIsDisplayed()
            rule.onNodeWithText("Delete invoice").assertIsDisplayed()
            rule.activityRule.scenario.onActivity{it.onBackPressedDispatcher.onBackPressed()}
            rule.waitForIdle()
        }
        snapshot("sales-record")
        go("expenses","Expenses")
        rule.onNodeWithTag("expenses-list").performScrollToNode(hasText("Synthetic expense"))
        rule.onNodeWithText("Synthetic expense").assertIsDisplayed()
        snapshot("expense-record")
        go("more","More")
        // LazyColumn only composes visible items. Scroll the list before looking up its child.
        rule.onNodeWithTag("more-list").performScrollToNode(hasText("Invoice Finder"))
        rule.onNodeWithText("Invoice Finder").assertIsDisplayed().performClick()
        screenTitle("Invoice Finder")
        rule.onNodeWithTag("finder-list").assertIsDisplayed()
        snapshot("invoice-finder")
    }
}

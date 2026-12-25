package com.dshwatch.ui.m3e

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * 守 Wear OS Material 3 Expressive (M3E) 全新架构与页面的结构规范。
 *
 * 确认所有 M3E 页面彻底告别旧版固定手机顶栏与旧布局，
 * 完整使用官方 `AppScaffold` + `HorizontalPagerScaffold` + `SwipeToDismissBox`
 * + `ScreenScaffold` + `TransformingLazyColumn` + `EdgeButton` + `SwipeToReveal`。
 */
class M3ePageStructureTest {

    private fun src(path: String): String {
        val f = File("src/main/java/com/dshwatch/ui/m3e/$path")
        assertThat(f.isFile).isTrue()
        return f.readText()
    }

    private fun code(text: String): String = text
        .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
        .replace(Regex("//[^\\n]*"), "")

    @Test
    fun `所有 M3E 列表页面都用原生 M3eScreenScaffold 与 M3eList`() {
        val pages = listOf(
            "screens/M3eChatScreen.kt",
            "screens/M3eHubPage.kt",
            "screens/M3eSessionsScreen.kt",
            "screens/M3eSettingsScreen.kt",
            "screens/M3eUsageScreen.kt",
            "screens/M3eSceneScreens.kt",
        )
        for (p in pages) {
            val body = code(src(p))
            assertThat(body).contains("M3eScreenScaffold(")
            assertThat(body).contains("M3eList(")
            // 不再使用旧版固定顶栏兼容壳
            assertThat(body).doesNotContain("M3eScaffold(")
        }
    }

    @Test
    fun `M3E 页面不引用任何经典骨架或旧气泡`() {
        val pages = listOf(
            "M3eAppRoot.kt",
            "screens/M3eChatScreen.kt",
            "screens/M3eInputScreen.kt",
            "screens/M3eHubPage.kt",
            "screens/M3eSessionsScreen.kt",
            "screens/M3eSettingsScreen.kt",
            "screens/M3eUsageScreen.kt",
            "screens/M3eSceneScreens.kt",
        )
        for (p in pages) {
            val body = code(src(p))
            assertThat(body).doesNotContain("WatchScaffold")
            assertThat(body).doesNotContain("WearList")
            assertThat(body).doesNotContain("CircleScaffold")
            assertThat(body).doesNotContain("glassSurface")
            assertThat(body).doesNotContain("M3eBubble")
            assertThat(body).doesNotContain("BubbleScaffold")
            assertThat(body).doesNotContain("M3eFab(")
        }
    }

    @Test
    fun `M3E 根宿主实现全局唯一 AppScaffold、三屏横向分页与次级页右滑返回`() {
        val root = code(src("M3eAppRoot.kt"))
        assertThat(root).contains("M3eAppFrame")
        assertThat(root).contains("HorizontalPagerScaffold(")
        assertThat(root).contains("HorizontalPager(")
        assertThat(root).contains("HorizontalPageIndicator(")
        assertThat(root).doesNotContain("AnimatedPage(")
        assertThat(root).contains("SwipeToDismissBox(")
        assertThat(root).contains("M3eHubPage(")
        assertThat(root).contains("M3eSettingsScreen(")

        val appRoot = code(File("src/main/java/com/dshwatch/ui/AppRoot.kt").readText())
        assertThat(appRoot).contains("M3eAppRoot(")
    }

    @Test
    fun `分派层覆盖对话、输入、会话、设置、用量与场景页`() {
        val body = code(src("M3ePage.kt"))
        assertThat(body).contains("M3eChatScreen(")
        assertThat(body).contains("M3eInputScreen(")
        assertThat(body).contains("M3eSessionsScreen(")
        assertThat(body).contains("M3eSettingsScreen(")
        assertThat(body).contains("M3eUsageScreen(")
        assertThat(body).contains("M3eTavernScreen(")
        assertThat(body).contains("M3eWritingScreen(")
        assertThat(body).contains("M3eRoleplayChatScreen(")
        assertThat(body).contains("Scenes.CODING")
    }

    @Test
    fun `对话页采用全宽容器色卡片、EdgeButton 与全屏操作表`() {
        val body = code(src("screens/M3eChatScreen.kt"))
        assertThat(body).contains("primaryContainer")
        assertThat(body).contains("M3eEdgeButton(")
        assertThat(body).contains("M3eActionSheetDialog(")
        assertThat(body).contains("M3eReportTimeStatus(")
    }

    @Test
    fun `对话列表禁用鱼眼变换且仅更多按钮打开操作表`() {
        val chat = code(src("screens/M3eChatScreen.kt"))
        val scene = code(src("screens/M3eSceneScreens.kt"))
        for (body in listOf(chat, scene)) {
            assertThat(body).contains("transform = false")
        }
        val card = chat.substringAfter("fun M3eMessageCard(").substringBefore("\n}")
        assertThat(card).doesNotContain(".clickable")
        assertThat(card).contains("M3eMessageMenuButton(tint = metaColor, onClick = onMore)")
        val messages = scene.substringAfter("items(messages.size").substringBefore("__rp_tail__")
        assertThat(messages).doesNotContain(".clickable")
        assertThat(messages).contains("M3eMessageMenuButton(")
    }

    @Test
    fun `酒馆与写作详情只由外层列表滚动且不再提供旧设置入口`() {
        val scene = code(src("screens/M3eSceneScreens.kt"))
        assertThat(scene).doesNotContain("Screen.Settings")
        assertThat(scene).doesNotContain("CardDetailSheet(")
        assertThat(scene).contains("CardDetailContent(")
        assertThat(scene).contains("showContext = true")
        val tavern = code(File("src/main/java/com/dshwatch/ui/screens/tavern/TavernScreen.kt").readText())
        val detail = tavern.substringAfter("fun CardDetailContent(").substringBefore("\n}")
        assertThat(detail).contains("card.fields")
        assertThat(detail).doesNotContain("wearVerticalScroll(")
        assertThat(detail).doesNotContain("verticalScroll(")
    }

    @Test
    fun `输入框与附件操作之间提供发送按钮`() {
        val body = code(src("screens/M3eInputScreen.kt"))
        val section = body.substringAfter("OutlinedTextField(").substringBefore("M3eTextActionGroup(")
        assertThat(section).contains("M3ePrimaryButton(")
        val button = section.substringAfter("M3ePrimaryButton(")
        assertThat(button).contains("text = s.send")
        assertThat(button).contains("enabled = canSend")
        assertThat(button).contains("onClick = { submit() }")
    }

    @Test
    fun `会话页使用官方 SwipeToReveal 与 TitleCard`() {
        val body = code(src("screens/M3eSessionsScreen.kt"))
        assertThat(body).contains("SwipeToReveal(")
        assertThat(body).contains("TitleCard(")
        assertThat(body).contains("M3eEdgeButton(")
    }

    @Test
    fun `列表封装走官方 TransformingLazyColumn、表冠与双层变换`() {
        val body = code(src("M3eList.kt"))
        assertThat(body).contains("transform && LocalConfiguration.current.isScreenRound")
        assertThat(body).contains("TransformingLazyColumn(")
        assertThat(body).doesNotContain("androidx.compose.foundation.lazy.LazyColumn")
        assertThat(body).contains("clipToBounds")
        assertThat(body).contains("transformedHeight(this, spec)")
        assertThat(body).contains("applyContainerTransformation(scrollProgress)")
        assertThat(body).contains("SurfaceTransformation(spec)")
        assertThat(body).contains("ListHeader(")
        assertThat(body).contains("ListSubHeader(")
        assertThat(body).contains("RotaryScrollableDefaults.behavior(state)")
        assertThat(body).contains("rotaryScrollableBehavior = rotary")
        assertThat(body).contains("class M3eListScope")

        val wear = File("src/main/java/com/dshwatch/ui/wear/WearLists.kt")
        assertThat(wear.isFile).isTrue()
        assertThat(wear.readText()).contains("clipToBounds")
    }

    @Test
    fun `骨架走官方 AppScaffold 加 ScreenScaffold 加 ScrollIndicator，废除旧固定顶栏`() {
        val body = code(src("M3eScaffold.kt"))
        assertThat(body).contains("AppScaffold(")
        assertThat(body).contains("ScreenScaffold(")
        assertThat(body).contains("ScrollIndicator(")
        assertThat(body).contains("M3eTimeTextInset")
        assertThat(body).contains("clipToBounds")
        assertThat(body).doesNotContain("CenteredBar(")
        assertThat(body).doesNotContain("StackedBar(")
        assertThat(body).doesNotContain("cornerInsetDp")
    }

    @Test
    fun `边缘主操作走官方 EdgeButton，确认弹窗走双圆按钮`() {
        val controls = code(src("M3eControls.kt"))
        assertThat(controls).contains("fun M3eEdgeButton(")
        assertThat(controls).contains("EdgeButton(")
        assertThat(controls).contains("ButtonGroup(")
        assertThat(controls).contains("AlertDialogDefaults.ConfirmButton(")
        assertThat(controls).contains("AlertDialogDefaults.DismissButton(")
        assertThat(controls).contains("fun M3eActionSheetDialog(")
    }

    @Test
    fun `引导页与上手教学页在 M3E 模式下分派到原生 M3E 引导实现`() {
        val onboarding = code(File("src/main/java/com/dshwatch/ui/screens/onboarding/OnboardingScreen.kt").readText())
        assertThat(onboarding).contains("M3eOnboardingScreen(")

        val tutorial = code(File("src/main/java/com/dshwatch/ui/screens/onboarding/TutorialScreen.kt").readText())
        assertThat(tutorial).contains("M3eTutorialScreen(")

        val m3eOnboarding = code(src("screens/M3eOnboardingScreen.kt"))
        assertThat(m3eOnboarding).contains("M3eAppFrame")
        assertThat(m3eOnboarding).contains("M3eScreenScaffold(")
        assertThat(m3eOnboarding).contains("M3eList(")
        assertThat(m3eOnboarding).contains("M3eEdgeButton(")
        assertThat(m3eOnboarding).contains("M3eReportTimeStatus(")
        assertThat(m3eOnboarding).doesNotContain("WatchScaffold")
        assertThat(m3eOnboarding).doesNotContain("glassSurface")
    }
}

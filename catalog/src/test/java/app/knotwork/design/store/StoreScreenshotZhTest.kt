package app.knotwork.design.store

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.knotwork.design.KnotworkRoborazziOptions
import app.knotwork.design.a11y.FixedKnotworkA11y
import app.knotwork.design.a11y.LocalKnotworkA11y
import app.knotwork.design.components.chat.ChatContent
import app.knotwork.design.components.chat.ChatMetadata
import app.knotwork.design.components.chat.ChatRole
import app.knotwork.design.components.chat.HitlConfirmationModel
import app.knotwork.design.components.chat.HitlRequestContext
import app.knotwork.design.components.chat.HitlRequestSource
import app.knotwork.design.components.chips.Risk
import app.knotwork.design.components.chips.Status
import app.knotwork.design.icons.AppIcons
import app.knotwork.design.screens.chat.ChatHomeContent
import app.knotwork.design.screens.chat.ChatHomeMessageRow
import app.knotwork.design.screens.chat.ChatHomeViewState
import app.knotwork.design.screens.chat.ChatHomeVisualState
import app.knotwork.design.screens.pipelines.PipelineLibraryContent
import app.knotwork.design.screens.pipelines.PipelineLibraryRow
import app.knotwork.design.screens.pipelines.PipelineLibraryViewState
import app.knotwork.design.screens.pipelines.PipelineLibraryVisualState
import app.knotwork.design.screens.tools.BuiltInToolRisk
import app.knotwork.design.screens.tools.BuiltInToolRow
import app.knotwork.design.screens.tools.McpConnectionState
import app.knotwork.design.screens.tools.McpServerRow
import app.knotwork.design.screens.tools.McpToolEntry
import app.knotwork.design.screens.tools.ToolsContent
import app.knotwork.design.screens.tools.ToolsViewState
import app.knotwork.design.screens.tools.ToolsVisualState
import app.knotwork.design.screens.triggers.TriggerConditionType
import app.knotwork.design.screens.triggers.TriggerHealthUi
import app.knotwork.design.screens.triggers.TriggerRowUi
import app.knotwork.design.screens.triggers.TriggersContent
import app.knotwork.design.screens.triggers.TriggersStrings
import app.knotwork.design.screens.triggers.TriggersViewState
import app.knotwork.design.screens.triggers.TriggersVisualState
import app.knotwork.design.theme.KnotworkTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Roborazzi phone store screenshots for `zh-CN` (`1080 × 2160`, 2:1 aspect),
 * matching [StoreScreenshotTest] in Simplified Chinese resources and sample data.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-w360dp-h720dp-xxhdpi")
class StoreScreenshotZhTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun store_1_chat_zh() = capture(name = "store_phone_zh_1_chat") {
        ChatHomeContent(state = zhChatIdle())
    }

    @Test
    fun store_3_confirmation_zh() = capture(name = "store_phone_zh_3_confirmation") {
        ChatHomeContent(state = zhChatConfirmation())
    }

    @Test
    fun store_4_pipelines_zh() = capture(name = "store_phone_zh_4_pipelines") {
        PipelineLibraryContent(state = zhPipelines())
    }

    @Test
    fun store_5_tools_zh() = capture(name = "store_phone_zh_5_tools") {
        ToolsContent(state = zhTools())
    }

    @Test
    fun store_6_triggers_zh() = capture(name = "store_phone_zh_6_triggers") {
        TriggersContent(state = zhTriggers(), strings = zhTriggersStrings())
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        composeTestRule.setContent {
            KnotworkTheme(darkTheme = false) {
                CompositionLocalProvider(LocalKnotworkA11y provides FixedKnotworkA11y(reducedMotion = true)) {
                    content()
                }
            }
        }
        composeTestRule.onRoot().captureRoboImage(
            roborazziOptions = KnotworkRoborazziOptions,
            filePath = "src/test/snapshots/$name.png",
        )
    }

    private fun zhChatMessages(): List<ChatHomeMessageRow> = listOf(
        ChatHomeMessageRow(
            id = "u1",
            role = ChatRole.User,
            content = ChatContent.Text("总结昨天合并的三个 PR。"),
            metadata = ChatMetadata(timestamp = "09:14"),
        ),
        ChatHomeMessageRow(
            id = "a1",
            role = ChatRole.Assistant,
            content = ChatContent.Markdown(
                source = "完成了流程画布界面重构、聊天顶部上下文用量显示条，以及记忆摘要回归修复。",
            ),
            metadata = ChatMetadata(timestamp = "09:14", model = MODEL_NAME, tokens = 64),
        ),
        ChatHomeMessageRow(
            id = "u2",
            role = ChatRole.User,
            content = ChatContent.Text(LAST_REQUEST),
            metadata = ChatMetadata(timestamp = "09:15"),
        ),
    )

    private fun zhChatIdle(): ChatHomeViewState = ChatHomeViewState(
        visualState = ChatHomeVisualState.Idle,
        threadTitle = THREAD_TITLE,
        modelName = MODEL_NAME,
        messages = zhChatMessages(),
    )

    private fun zhChatConfirmation(): ChatHomeViewState = ChatHomeViewState(
        visualState = ChatHomeVisualState.HitlConfirm,
        threadTitle = THREAD_TITLE,
        modelName = MODEL_NAME,
        messages = zhChatMessages() + ChatHomeMessageRow(
            id = "a-hitl",
            role = ChatRole.Assistant,
            content = ChatContent.Confirmation(
                model = HitlConfirmationModel(
                    risk = Risk.Sensitive,
                    toolName = "calendar.create_event",
                    summary = "",
                    arguments = """
                        {
                          "calendar": "work"
                        }
                    """.trimIndent(),
                    timestamp = "09:16",
                    request = HitlRequestContext(
                        source = HitlRequestSource.Chat,
                        request = LAST_REQUEST,
                        shortened = false,
                        hadImage = false,
                    ),
                ),
            ),
            metadata = ChatMetadata(timestamp = "09:16", model = MODEL_NAME),
        ),
    )

    private fun zhPipelines(): PipelineLibraryViewState {
        val rows = listOf(
            PipelineLibraryRow(
                id = "p1",
                title = "每日站会纪要",
                subtitle = "8 分钟前运行 · 4 个节点",
                status = Status.Success,
                leadingTint = Color(color = 0xFF6FBF73),
                leadingIcon = AppIcons.Bolt,
            ),
            PipelineLibraryRow(
                id = "p2",
                title = "联网调研合集",
                subtitle = "昨天运行 · 7 个节点",
                status = Status.Warning,
                leadingTint = Color(color = 0xFFEAA84A),
                leadingIcon = AppIcons.Search,
            ),
            PipelineLibraryRow(
                id = "p3",
                title = "代码审查助手",
                subtitle = "3 天前运行 · 6 个节点",
                status = Status.Idle,
                leadingTint = Color(color = 0xFF7A8CFF),
                leadingIcon = AppIcons.Tool,
            ),
            PipelineLibraryRow(
                id = "p4",
                title = "待处理 PR 分诊",
                subtitle = "尚未运行 · 3 个节点",
                status = Status.Idle,
                leadingTint = Color(color = 0xFFC97AFF),
                leadingIcon = AppIcons.Branch,
            ),
        )
        return PipelineLibraryViewState(
            visualState = PipelineLibraryVisualState.Populated,
            pipelines = rows,
            totalCount = rows.size,
        )
    }

    private fun zhTools(): ToolsViewState = ToolsViewState(
        visualState = ToolsVisualState.Default,
        builtInTools = listOf(
            BuiltInToolRow(
                id = "search_tool",
                name = "search_tool",
                description = "检索 Wikipedia · 返回精简摘要",
                risk = BuiltInToolRisk.ReadOnly,
                enabled = true,
            ),
            BuiltInToolRow(
                id = "schedule_task",
                name = "schedule_task",
                description = "计划后台延时或周期任务 · WorkManager",
                risk = BuiltInToolRisk.Sensitive,
                enabled = true,
            ),
            BuiltInToolRow(
                id = "delegate_task",
                name = "delegate_task",
                description = "委托云端大模型处理子任务 · 结果存入记忆",
                risk = BuiltInToolRisk.Destructive,
                enabled = false,
            ),
            BuiltInToolRow(
                id = "http_request",
                name = "http_request",
                description = "向允许域名发起 HTTP 请求 · 按请求方法分级审批",
                risk = BuiltInToolRisk.Sensitive,
                enabled = true,
                allowedDomainsCount = 5,
            ),
        ),
        mcpServers = listOf(
            McpServerRow(
                id = "mcp://arxiv-search.local:7411",
                url = "mcp://arxiv-search.local:7411",
                toolCount = 3,
                latencyLabel = "42 ms",
                state = McpConnectionState.Connected,
                expanded = true,
                tools = listOf(
                    McpToolEntry(
                        id = "mcp:abc12345:arxiv.search",
                        name = "arxiv.search",
                        description = "按关键词检索 arXiv 论文摘要 · 返回前 5 条结果",
                        risk = BuiltInToolRisk.ReadOnly,
                        enabled = true,
                    ),
                ),
            ),
            McpServerRow(
                id = "https://mcp.example.com/agents",
                url = "https://mcp.example.com/agents",
                toolCount = 8,
                latencyLabel = "318 ms",
                state = McpConnectionState.Connected,
            ),
            McpServerRow(
                id = "mcp://files.local:7410",
                url = "mcp://files.local:7410",
                toolCount = 2,
                latencyLabel = "已停用",
                state = McpConnectionState.Disabled,
            ),
        ),
    )

    private fun zhTriggers(): TriggersViewState = TriggersViewState(
        visualState = TriggersVisualState.Default,
        subtitle = "5 个触发器 · 3 个已启用",
        rows = listOf(
            TriggerRowUi(
                id = "overnight",
                name = "夜间总结",
                conditionLabel = "接入充电器时",
                conditionType = TriggerConditionType.Charging,
                pipelineName = "夜间摘要流程",
                enabled = true,
                health = TriggerHealthUi.Healthy,
            ),
            TriggerRowUi(
                id = "triage",
                name = "收件箱分诊",
                conditionLabel = "每 30 分钟",
                conditionType = TriggerConditionType.Interval,
                pipelineName = "收件箱分诊",
                enabled = true,
                health = TriggerHealthUi.LastRunFailed,
            ),
            TriggerRowUi(
                id = "commute",
                name = "通勤资讯",
                conditionLabel = "连接 Wi-Fi 时",
                conditionType = TriggerConditionType.Network,
                pipelineName = "新闻扫描",
                enabled = true,
                health = TriggerHealthUi.Overdue,
            ),
            TriggerRowUi(
                id = "morning",
                name = "每日早报",
                conditionLabel = "每天 08:00",
                conditionType = TriggerConditionType.Daily,
                pipelineName = "每日简报",
                enabled = false,
                health = null,
            ),
            TriggerRowUi(
                id = "backup",
                name = "相册备份笔记",
                conditionLabel = "每 6 小时",
                conditionType = TriggerConditionType.Interval,
                pipelineName = null,
                enabled = false,
                health = null,
            ),
        ),
    )

    private fun zhTriggersStrings(): TriggersStrings = TriggersStrings(
        title = "触发器",
        backCd = "返回",
        moreCd = "更多操作",
        fab = "新建触发器",
        unboundHint = "尚未绑定流程",
        bind = "绑定",
        bindCd = "为 %1\$s 绑定流程",
        menuEdit = "编辑",
        menuDelete = "删除",
        healthHealthy = "正常",
        healthOverdue = "已逾期",
        healthLastRunFailed = "上次运行失败",
        exportShareCd = "分享评估日志",
        exportSaveCd = "保存评估日志",
        documentationCd = "阅读关于触发器的文档",
    )

    private companion object {
        const val THREAD_TITLE = "昨日部署回顾"
        const val MODEL_NAME = "Gemma 2 · 2B"
        const val LAST_REQUEST = "明天上午 10 点安排一个 30 分钟的发布复盘日程。"
    }
}

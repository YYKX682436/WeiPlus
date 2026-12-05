# AI 聊天：群聊工具与自定义动作

本轮不接入群公告、拍一拍、红包事件。微信群仍由原有“@我 / 引用我”开关决定触发，私聊保持原规则。关键词直出也遵守会话开关与群触发条件。

## 群身份与历史

模型中的群消息正文带有显示名和已读取的身份，`name` 仍使用 wxid 派生的稳定 ASCII 标识。优先 `users().displayNameInGroup`，回退联系人显示名和 wxid；引用优先从本地源消息恢复作者，读取不到名字时保留未知状态或引用显示名。账号主人手动消息与有发送登记的 AI 回复继续分开，AI 回复仍去除旧标记与引用小尾巴。

内置 Function 工具：

- `search_chat_history`：当前会话内按关键词、群名片/昵称/备注/wxid、起止时间、最近 N 天检索。正文覆盖文本、引用、已缓存媒体描述，不现场下载或识别旧媒体。结果包含字符串消息 ID、时间、发言人，以及下一页时间/ID 游标。
- `get_chat_history_around`：按本地 ID、服务端 ID 或时间查看前后上下文；外部会话 ID 不会返回记录。
- `get_group_info`、`get_group_members`：读取群名、成员数、群主、管理员及成员昵称，成员列表支持关键词和 offset 翻页；不读取群公告。
- `web_search(query)`：Tavily 额度校验、五分钟短缓存、credits 统计沿用原实现。普通问题由模型决定搜索词；`#搜索` 和明确的搜索指令保留显式入口，每轮最多两次 Tavily 检索；显式搜索结果也以 assistant tool_calls / tool 消息进入回答。

Function 调用串行执行，最多 4 轮、每轮 4 次、总共 16 次，第 5 个请求只能生成最终回答。每个上游请求独立记录用量，包含被拒绝的请求及未知用量；不将最后一次响应当作整个多轮用量。工具结果总预算 8000 字符，过长结果带截断标记。单轮最多执行一个外部动作，已执行动作不会因协议降级而重放。

第三方上游在 HTTP 400/404/422 或结构化错误中明确拒绝 tools/function/thinking 参数时，最多降级请求一次：移除全部工具声明和工具协议消息，把已执行结果变为本轮资料，并追加原有本地历史检索兜底。鉴权、限流、5xx、网络中断不自动重试。

## 官方联网协议

开启并选择官方搜索后，每轮固定声明搜索工具，由模型自主使用；未搜索的正常直答直接保留。只有真实搜索失败或无搜索证据却声称“查到了”时才处理。

- MiMo：固定 `web_search(max_keyword=3, limit=5, force_search=false)`，可与本地 function 工具混合；annotations 也可作为官方搜索证据。
- DeepSeek：固定 `deepseek_web_search`、`deepseek_read_url`，不因当轮 URL 改变列表；当前聊天模型的 thinking 显式关闭，`tool_choice` 仅使用 auto / none。返回的 server_tool_calls 在本轮闭环内原样回传，持久化历史仍只复用同服务配置和模型的元数据。
- 第三方：保持 OpenAI function 协议，不擅自添加官方服务商专用工具或 thinking 开关。官方搜索不支持时可按设置使用 Tavily。

依据：[MiMo 联网搜索](https://mimo.mi.com/docs/zh-CN/quick-start/usage-guide/text-generation/tool-calling/web-search)、[DeepSeek Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/)、[DeepSeek Web Tools](https://api-docs.deepseek.com/guides/web_tools/)。具体服务商和中转站仍需实际账号验收；参数拒绝走上述单次降级。

## 自定义 API 动作

设置路径：AI 聊天 → 自定义 API 动作。最多 32 条，支持增删改、启停及测试。测试会真实请求配置的外部接口并验证返回值，但不会向聊天会话发送媒体。

每条动作配置名称、用途说明、精确关键词（可选，逗号分隔）、GET/POST URL、JSON 格式请求头、简单 Body、返回类型、字段路径、冷却秒数，以及是否仅发媒体和是否允许关键词直出。URL 内 `{query}` 使用 URL 编码；JSON Body 字符串里的 `{query}` 使用 JSON 转义。JSON 字段路径支持 `data.url` 或 `data.0.url`。纯文本或完整 JSON 回复应留空字段路径。JSON 媒体链接需明确选择图片或视频。

精确关键词命中且允许直出时，直接调用 API；仅发媒体/直接文字不请求大模型。关闭“媒体成功后仅发送媒体”时，媒体提交后再由模型生成简短回应。自然语言需求可通过固定注册的动作 Function 调用；仅媒体或直接文字动作完成后不再发起模型续答；URL、请求头、Body 不暴露给模型。会话关闭、账号切换或动作配置变化时，发送前会再次检查。

独立 OkHttpClient 允许重定向，禁用自动连接重试，请求总超时 60 秒；文本响应上限 1 MB，单媒体上限 50 MB。返回媒体链接另起请求，不继承 API 请求头。图片解码边界、视频时长及尺寸校验通过后才进入微信已有发送接口；新版宿主复用 WeChatChatImageSender / WeChatModernVideoSender。

单会话禁止并发动作，动作冷却默认 8 秒，可设 0；即使为 0 也不能并发。媒体源放在当前宿主 cache/Hchat_ai_actions 内。进入异步发送入口后保留文件，定时每 30 分钟清理六小时前的文件和视频缩略图；进程重启后也会清理。缓存容量限制 256 MB，下载预留空间计入限额。提交成功仅表示宿主接受，不能当成对方已收到。

## 前缀缓存与出站自引用

固定人设、格式和工具指引形成稳定 system；事实、摘要、检索结果和本轮本地资料放在末尾。消息正文采用相同格式，缓存窗口保存不可变快照：从半满开始增长，达到固定容量时按至少四分之一容量成批前移；容量不随本轮问题、记忆和搜索结果波动。窗口按账号、会话、配置、模型和工具模式隔离，最多保留 32 个；重启后重新建立窗口。长时间断聊或消息超出窗口时允许批量前移。聊天输出上限为 512 tokens，发送仍执行原有 300 字符截断和分段。

自己引用自己的有效历史消息（含 AI 已发送回复）可以触发，但必须是群聊、启用 quoteMe、引用 svrId > 0，且当前会话本地源消息明确为本账号发出。svrId=0 的 AI 引用尾标永远不能进入出站触发。当前运行启动边界与两分钟新鲜度过滤旧 UPDATE；SQLite 原子认领同时登记本地 ID、服务端 ID、带发送者的语义指纹，重复回调也补齐别名，跨进程重启继续去重。私聊出站和普通自发文本不触发。

## 验证边界

Robolectric + 本地 HTTP / SQLite 回归覆盖请求协议、用量、降级、缓存前缀、检索隔离、返回解析、媒体下载、冷却及去重。实际缓存命中率取决于服务商缓存，需以“用量与费用”中的返回用量统计确认；不承诺实测百分比。真实群昵称/角色同步、各服务商线上调用、微信图片/视频送达与手动自引用 UI 流程仍需要真机验收。

## 本轮改动文件

| 范围 | 文件（相对仓库根目录） |
| --- | --- |
| 微信只读查询 | `app/src/main/java/h/Hchat/hooks/api/message/WeChatMessageStoreApi.java` |
| 身份、引用与本地资料 | `app/src/main/java/h/Hchat/hooks/items/aichat/AiChatIdentity.kt`、`AiChatHistory.kt`、`AiChatLocalContext.kt` |
| 请求协议、工具闭环、联网 | `app/src/main/java/h/Hchat/hooks/items/aichat/AiChatClient.kt`、`AiChatToolLoop.kt`、`AiChatTools.kt`、`AiChatSearch.kt` |
| 运行时、缓存窗口、触发与持久化 | `app/src/main/java/h/Hchat/hooks/items/aichat/AiChatRuntime.kt`、`AiChatPromptWindow.kt`、`AiChatMessageGate.kt`、`AiChatMemory.kt`、`AiChatFeature.kt` |
| 动作与设置 | `app/src/main/java/h/Hchat/hooks/items/aichat/AiChatActions.kt`、`AiChatSettings.kt` |
| Miuix 设置页 | `app/src/main/java/h/Hchat/ui/miuix/MiuixAiChatPage.kt`、`MiuixAiApiActionsPage.kt` |
| 新增回归 | `app/src/test/java/h/Hchat/hooks/items/aichat/AiChatUpgradeTest.kt`、`AiChatActionsTest.kt` |
| 更新旧断言 | `app/src/test/java/h/Hchat/hooks/items/aichat/AiChatR1Test.kt`、`AiChatR2Test.kt` |
| 说明与 API 目录 | `docs/ai-chat-tools.md`、`docs/WECHAT_APIS.md` |

工作区原有的链接解析改动保留；本轮构建来自当前完整工作区，因此 APK 也包含这些已有改动。

## 2026-11-30 本地验收结果

- `./gradlew :app:testDebugUnitTest`：496 项通过，失败 0、错误 0、跳过 0；其中 AI 聊天 83 项（含新增空 `tool_calls: []` 兼容与日期边界回归）。
- `./gradlew :app:assembleDebug`：通过。
- `./gradlew :app:assembleRelease`：通过，R8 与资源压缩通过，正式签名校验通过。
- `./gradlew :app:lint`：通过，错误 0（全项目 832 条 lint 记录含警告与提示；`aichat` / `MiuixAiChatPage` 仅存 21 条已有 `UseKtx` / `AutoboxingStateCreation` 建议，0 错误）；完整报告见 [Lint 报告](../app/build/reports/lint-results-debug.html)。
- [单元测试报告](../app/build/reports/tests/testDebugUnitTest/index.html)。
- `git diff --check`：通过。
- 正式 APK：`dist/Hchat-1.2.4-ai-upgrade-verified-20261130-release-signed.apk`；SHA-256：`e0d5fc72354d3e1ccb3a17b78bec35c4d10aff8a06a1eabe4248aad3e695f4ea`。
- APK 签名证书与原正式包一致；`scripts/verify_api102_apk.py` 核验通过（API 102、混淆后的 Java 入口 `vp2` 存在、未打包框架 API、无旧注册文件）。
- R8 映射已压缩归档到 `dist/Hchat-1.2.4-ai-upgrade-verified-20261130-mapping.txt.gz`，用于后续崩溃回溯。
- 真机验证状态：已成功覆盖安装至测试手机（微信 8.0.80 / 3220），LSPosed 2.2.1 日志确认 `h.Hchat` 已正常加载、宿主身份核验通过且 `WeChatMessageObserveApi` 初始化就绪；但微信前台被手机上另一启用中的 `com.mykey.lsposed` 模块弹窗（`本地授权缓存不可用，已阻止进入` / KeyStore `AEADBadTagException`）阻断，未能进入微信 UI。因此真实服务商线上调用、群资料同步、媒体送达、手动自引用 UI 流程、新设置页视觉与实际缓存命中率当前仍为 NOT_VERIFIED。

已清理冗余中间构建文件、旧版未修复包及设备端临时转储文件；保留签名 APK、压缩映射、检查报告、签名材料与有效历史产物。

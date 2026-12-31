# WQ

一个基于现代 **libxposed API 102** 的一体化 IM 通知增强模块，同时面向微信与 QQ。
支持 Android 8.0+（API 26）与 LSPosed。

> 当前支持 **微信 8.0.80（3220）** 与 **QQ 9.2.70（13350）** 的通知增强及扩展功能；未适配版本一律降级为通用通知增强，不安装宿主内部 Hook。
>
> 本项目通知核心基于 [VictoriousRaptor/NevolutionXposed-fork](https://github.com/VictoriousRaptor/NevolutionXposed-fork) 修改，整体遵循 **GPL-3.0**（见 `LICENSE`），原始版权声明保留在 `NOTICE` 与源文件头中。

## 功能概览

### 微信 8.0.80 通知增强
- 通知重建、直接回复（RemoteInput）、通知图片预览与普通压缩图拉取（不请求原图）、Unicode Emoji 保留、语音转文字写入通知。
- 通知移除 / 已读联动、回复与通知去重。
- 微信群聊通知保持微信原生样式，不做重建或接管。

### 微信扩展功能
- 自动勾选原图、聊天语音自动转文本、去除发送图片限制、消息左滑引用（左滑至对方头像触发，带滑动动效与引用徽标）。
- 文件下载重定向、拦截朋友圈广告、拦截朋友圈播放（禁止自动播放并显示播放标识）、朋友圈防删除。
- 去除公众号文章广告、禁止全局广告、禁止开屏广告、精简「我」页面、禁用热更新、阻止自动调亮屏幕。
- 朋友圈去广告（默认关闭、独立开关、按微信版本门禁）：8.0.81+ 优先使用原生 `SnsInfo.isAd()` 标记过滤，旧版保留旧锚点，并在已验证版本启用「直接关闭」兜底锚点。
- 微信「我」页面纯文字 `WQ` 模块入口。

### QQ 9.2.70 通知增强与扩展功能
- 通知重建、文字直接回复、通知图片预览与普通压缩图拉取（不请求原图），并加载真实联系人/群头像。
- 聊天与界面增强：屏蔽 QQ 秀、屏蔽游戏动画、禁用聊天右侧抽屉、精简侧边栏、自动勾选原图、下载重定向、聊天语音自动转文本。
- 系统与登录增强：屏蔽热更新、跳过扫码等待、解除扫码限制。
- 高风险功能（默认关闭）：消息多选撤回、消息防撤回、闪照破解。
- 诊断：Hook 异常隔离与元数据记录、屏蔽 QQ 崩溃日志上报。
- 微信与 QQ 配置页支持右上角一键重启对应应用、顶部冻结标题栏及模糊搜索直达高亮。

### 高风险功能
- **消息防撤回**：高风险，默认关闭；开启后对方撤回时保留原消息并在聊天内插入本地系统提示 `"昵称" 尝试撤回上一条信息[已阻止]`。
- 自定义骰子猜拳点数、去除签名校验、自动确认电脑登录为高风险功能，**默认关闭或已从当前版本移除/隔离**，不随默认配置启用。
- 所有修改宿主行为的功能均需用户明确开启，且修改配置后需重启对应进程或设备。

### 配置界面
- HyperOS / Miuix 风格 Compose UI：大圆角卡片、分组列表、底部悬浮胶囊导航、浅色/深色主题、澎湃蓝 `#3482FF`（可选动态取色）、微信与 QQ 功能模糊搜索与结果直达高亮。

## 模块结构

```text
imnotify/
├── app/               Compose HyperOS 风格配置界面、模块入口 MainHook、SystemUI 移除路由
├── core/              统一接口、标准化消息模型、通用通知重建、图片超时策略/加载器、
│                      RemoteInput 直接回复代理、配置数据模型、libxposed compat/sdk
├── adapter-wechat/    迁移自 NevolutionXposed-fork 的微信 Hook 与 8.0.80 扩展功能适配
└── adapter-qq/        QQ 9.2.70 Hook、版本画像注册表与扩展功能适配
```

依赖方向：

```text
app ──► adapter-wechat ──► core
 │  └──► adapter-qq ─────► core
 └────► core
```

`core` 不包含任何微信/QQ 类名或包名；只接受标准化模型
（`Sender`、`text`、`timestamp`、`ImageRef`（本地路径/缩略图）、`conversationId`、`ReplyCallback`）。

## 核心接口

- `io.github.imnotify.core.adapter.ImAdapter`：适配器总入口（描述、版本支持、安装、增强器、图片源、回复处理器、移除回调）
- `io.github.imnotify.core.notify.NotificationEnhancer`：`EnhancementRequest → EnhancementResult`
- `io.github.imnotify.core.media.ImagePreviewProvider`：本地候选扫描 + 普通压缩图拉取（无原图档）
- `io.github.imnotify.core.reply.DirectReplyHandler`：适配器声明回复元数据并执行实际派发
- `io.github.imnotify.core.adapter.VersionSupport`：版本范围与逐功能能力（EXACT / EXPERIMENTAL / GENERIC_ONLY / UNSUPPORTED）

## 关键行为

- **直接回复**：公共层 `RemoteInputReplyProxy` 使用显式 `FLAG_MUTABLE` PendingIntent（Android 12+）与 NOT_EXPORTED 动态接收器；Android 14 不产生隐式可变 PendingIntent。
- **图片预览**：`ImagePolicy` 默认等待 1500ms（可配置 100–30000ms），超时使用当前最佳候选，无候选保持原通知。
- **自动拉取普通压缩图、不请求原图**：开启图片预览即自动尝试普通压缩图（不再需要单独的 large 开关）；`ImageQuality` 仅包含 `UNKNOWN / THUMBNAIL / HD_THUMBNAIL / NORMAL_COMPRESSED`。微信普通压缩图继续通过 `WeChatImageDownloader` 只读 `ImgInfo2` 基础行，不跟随 `reserved1` 原图引用。
- **版本降级**：每个功能独立门禁；未知版本不安装宿主内部 Hook，不崩溃。
- **配置同步**：`core/config/ModuleSettings` 为唯一键/默认值/迁移来源；UI 端 `RemotePreferenceBridge` 通过 libxposed `XposedService.getRemotePreferences` 同步。修改配置后需重启目标进程。

## OriginOS 小窗兼容

通知重建保留宿主 contentIntent/deleteIntent/fullScreenIntent、channelId、shortcutId 与标准 MessagingStyle，不注入自定义 RemoteViews；直接回复 PendingIntent 使用独立 requestCode 号段，保障 vivo OriginOS 小横条下拉小窗手势。微信与 QQ 群聊保持原生通知。

真机验证清单见 `docs/originos-mini-window-checklist.md`。

## 构建

要求：JDK 17、Android SDK Platform 37（android-37）、Gradle 8.11.1、AGP 8.7.3、Kotlin 2.1.0。`libxposed service 102` 要求 compileSdk 37；AGP 8.7.3 需在 `gradle.properties` 中设置 `android.suppressUnsupportedCompileSdk=37`。

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat testDebugUnitTest
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

## 风险提示与免责声明

- 本项目仅供学习、研究与测试使用，不得用于任何非法用途。
- 使用 Xposed / LSPosed 等修改类模块存在账号风险（包括但不限于账号功能限制、风控或封禁），请自行评估并承担使用风险。
- 高风险功能默认关闭或隔离；请勿在生产账号上随意开启未验证的高风险功能。
- 本项目与腾讯、微信、QQ 及 LSPosed 官方均无关联。

## 开源协议

本项目整体遵循 **GNU General Public License v3.0（GPL-3.0）**，完整协议见 `LICENSE`。

通知核心基于 [VictoriousRaptor/NevolutionXposed-fork](https://github.com/VictoriousRaptor/NevolutionXposed-fork)（3.9.0）修改，上游包括
[notXX/NevolutionXposed](https://github.com/notXX/NevolutionXposed) 与 Nevolution。
上述迁移部分的原始版权声明与 Apache License 2.0 许可信息保留在 `NOTICE` 及源文件头中；本项目整体按 GPL-3.0 分发。

## 第二阶段增量

- Framework 渲染 Hook 已迁入 `core`：`core/render/AppearanceHooks`、`AppearanceHookProfile`、`MarkdownHooks`、`MarkdownHookProfile`、`AppearanceTransform`；Markdown 解析迁入 `core/text`。`MainHook` 只依赖 `WeChatAdapter` 这一适配器门面，渲染变换由 `WeChatAppearanceTransform` 通过 `ImAdapter.installSystemUiHooks` 提供。
- 微信 Line 路径新增灰度开关 `WeChatDecorator.core_pipeline`（默认关闭）：开启后 `WeChatConversationNormalizer` 把原始微信通知标准化为 `ConversationSnapshot`，由 `core/GenericNotificationEnhancer` 重建，并通过 `WeChatDirectReplyHandler` / `WeChatImagePreviewProvider` 提供回复与图片能力；关闭时保持原 `WeChatNotificationEnhancer` 行为。
- 图片预览开启时，微信装饰器与 ImagePreviewProvider 自动请求普通压缩图（忽略旧的 `WeChatDecorator.image_preview_large` 开关），超时默认 1500ms、范围 100–30000ms，超时回退最佳候选或原通知。

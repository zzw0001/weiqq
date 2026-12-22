# OriginOS / vivo 通知小窗兼容性说明与真机验证清单

## 背景

vivo OriginOS 原生通知支持「小横条按住下拉打开通知小窗」。这是重要交互体验：
通知重建后必须仍被系统识别为宿主应用自己的普通对话通知，才能保留小横条与小窗手势。

## 重建约束（已在代码中落实）

针对微信单聊/群聊与 QQ 单聊的标准 `MessagingStyle` 重建路径
（`core/notify/GenericNotificationEnhancer` 与微信 legacy `WeChatNotificationEnhancer`）：

1. **原样保留宿主 PendingIntent 引用，不重建、不换目标**：
   - `contentIntent`：仍指向 QQ/微信原生聊天页/会话页；禁止替换为模块 Activity 或广播；
   - `deleteIntent`：保留宿主/上游划除已读逻辑；
   - `fullScreenIntent`：如原始通知携带则原样保留（含 highPriority 语义）；
   - PendingIntent 的 creatorPackage / requestCode / flags / extras 全部保持宿主原值，
     因为传递的是同一个 PendingIntent 实例。
2. **保留会话身份**：原始 `channelId`、`shortcutId`（会话快捷方式）、`timeoutAfter`、
   group / category / visibility / priority 均沿用原始通知；
   `MessagingStyle` 的 self Person、对端 Person（key/name/icon）、群聊
   `isGroupConversation` 与会话标题完整，避免系统拒绝小窗手势。
3. **不注入自定义 RemoteViews**：重建产物 `contentView / bigContentView /
   headsUpContentView` 均为 null，由系统按标准 MessagingStyle 渲染。
   （微信「通知内图片预览」为独立可选功能，使用上游迁移的图片 RemoteViews，
   与本约束无关；不开启时通知保持标准渲染。）
4. **直接回复与 contentIntent 完全分离**：
   - 回复走模块显式广播 PendingIntent（`FLAG_MUTABLE`，Android 12+），数据 URI 唯一；
   - 回复 requestCode 使用专用号段 `0x69570000+`（core `RemoteInputReplyProxy`、
     微信 `MessagingBuilder` 原生代理与合成回复），不与通知 id / contentIntent 共用。
5. **QQ 群聊（chatType=2）不做通知增强**，保持 QQ 原生通知原样。

## 真机验证清单（OriginOS / vivo 设备必测）

对微信单聊、微信群聊、QQ 单聊分别执行：

- [ ] 重建后的通知是否显示小横条（对话通知样式）；
- [ ] 按住小横条下拉，是否正常打开对应聊天的通知小窗；
- [ ] 小窗打开后是否落在正确会话（不是其它会话或应用主页）；
- [ ] 通知栏直接回复是否正常送达聊天；连续回复两条，第二条不丢；
- [ ] 划除通知后，会话是否正确标记已读（微信划除已读联动 / QQ 原生删除广播）；
- [ ] 点击通知本体（contentIntent）仍打开原生聊天页；
- [ ] QQ 群聊通知保持原生样式与原生行为（无重建）。

对照设备：MuMu（Android 15）回归直接回复、历史轮次清理、保留最新一条通知的行为不回退。

## 单元测试

`core/src/test/java/io/github/imnotify/core/notify/GenericNotificationEnhancerTest`
中的 `preservesHostIntentsAndShortcutForMiniWindowSupport` 验证：

- contentIntent / deleteIntent / fullScreenIntent 为同一实例（引用相等）；
- channelId、shortcutId、timeoutAfter 保留；
- 无任何自定义 RemoteViews；
- MessagingStyle self / Person 信息完整。

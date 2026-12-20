# WeChat 增强功能：映射、实现思路与插件化架构（设计稿）

> 状态：设计 + 代码骨架阶段（尚未实现全部 Hook）。目标宿主：微信 8.0.80 / 3220，Android 15 模拟器（x86_64）。
> 参考项目（均已在本地临时目录审阅，未直接拷贝源码）：
> - **HdShare/WAuxiliary_Public**（公开分支 Demo）：`SwitchHook + IDexFind + DexKit` 动态查找，提供自动原图 / 防撤回 / 表情游戏 / 自动登录的最小示例。
> - **SymonChu/WeKite** 与 **Johnny520/wcx**：同一套 Feature 体系的完整实现，wcx 最全且带 8.0.80 适配注释，本文优先引用 wcx 文件路径。
> - **lovkem1/OKK**：朋友圈防删除（双路 update/delete 拦截）、下载重定向、自动登录。
> - **LSPosed/CorePatch**：系统 PackageManager 层的签名校验绕过（属于系统框架模块，不是微信进程内模块）。

---

## 1. 功能映射表

| 功能 | 参考项目 / 关键文件 | 目标 Hook 类型 | 风险 | 建议默认 |
|---|---|---|---|---|
| 自动勾选原图 | wcx `chat/AutoEnableNoCompressOnSendMedia.kt`、WAuxiliary `AutoSelectOriginalPhotoHook`、OKK `ChatToolbarHook` | 方法（Activity.onCreate / Intent extra）+ UI 遍历 | 低 | 开 |
| 语音转文本 | wcx `chat/AutoSpeechToText.kt`、WeKite 同名文件 | 方法（消息 View 创建 + 反射调用转写 API）+ UI | 中 | 关 |
| 去除发送图片限制 | wcx `chat/RemoveSendMediaCountLimit.kt` | 方法（Activity.onCreate / Intent extra） | 中 | 关 |
| 消息左滑引用 | wcx `chat/SwipeMessageOperations.kt` | 方法（`onInterceptTouchEvent`）+ UI 触摸手势 | 中 | 关 |
| 消息防撤回 | wcx `chat/AntiMessageRecall.kt`、OKK `AntiRevokeHook/Logic`、WAuxiliary `AntiRevoke1Hook` | 方法（撤回系统消息消费）+ 字段（DB 行/标记）+ UI 徽标 | 高 | **关**（强制） |
| 自定义骰子猜拳 | WAuxiliary `EmojiGameHook`、wcx `chat/EmojiGameControl.kt` | 方法（随机函数 / 表情面板点击）+ UI 弹窗 | 高 | **移除**（如保留必须默认关） |
| 拦截朋友圈广告 | wcx `moments/RemoveMomentsAds.kt`、WeKite 同名文件 | 方法（ADInfo 构造 / Activity 生命周期）+ UI 列表过滤 | 低 | 开 |
| 拦截朋友圈播放 | wcx `moments/DisableVideosAutoPlay.kt` | 方法（视频 View 播放/暂停）+ UI 状态 | 低 | 开 |
| 朋友圈防删除 | wcx `moments/AntiMomentsDelete.kt`、OKK `AntiMomentsDeleteHook.kt` | 方法/字段（SQLite update/delete 监听 + protobuf 内容改写） | 中 | 关 |
| 禁止全局广告（小程序嵌入广告） | wcx `miniapps/RemoveEmbeddedAds.kt` | 方法（NetScene 构造 / BaseTransferRequest.onLoad） | 低 | 开 |
| 禁止开屏广告（小程序开屏广告） | wcx `miniapps/RemoveSplashAds.kt`、`SkipSplash.kt` | 方法（DexKit 字符串锚点 + AppBrandAdUI.onCreate） | 低 | 开 |
| 程序视频奖励（小程序激励视频） | wcx `miniapps/SkipRewardedAds.kt`、`RemoveVideoAds.kt` | 方法（JS 桥 subscribeHandler + 注入脚本） | 低 | 开 |
| 去除公众号文章广告 | wcx `system/RemoveArticleAds.kt`、`official_accounts/RemoveOfficialAccountAds.kt` | 方法（网络响应拦截 cgi 21909 / 信息流响应改写） | 低 | 开 |
| 禁用热更新 | wcx `system/DisableHostHotUpdates.kt` | 方法（`ShareTinkerInternals.isTinkerEnabled*`）+ 组件禁用 | 中 | 关 |
| 阻止自动调亮屏幕 | wcx `system/DisableHighBrightness.kt` | 方法（`PhoneWindow.setAttributes`） | 低 | 开 |
| 去除 App 签名校验 | CorePatch `hook/ApkSignatureVerifierHook.kt` 等 | 系统框架方法（`ApkSignatureVerifier.verifyV1Signature`、PMS 校验） | 高 | **移除**（或默认关 + 强警告） |
| 自动确认电脑登录 | wcx `system/AutoApproveDeviceLogin.kt`、OKK `AutoLoginWinHook.kt`、WAuxiliary `AutoLoginWinHook` | 方法（`ExtDeviceWXLoginUI.onCreate/initView`）+ 字段（Button） | 高 | **关**（强制） |
| 文件下载重定向 | wcx `chat/RedirectDownloadPath.kt`、OKK `DownloadRedirectHook.kt` | 方法（DexKit 定位 VFS / AppMsgLogic 方法）+ 字符串配置 | 中 | 关 |
| 精简“我”页面 | wcx `beautify/HideMeTabPageItems.kt` | 方法（`MoreTabUI.onViewCreated`）+ UI 视图树 | 低 | 开 |

说明：
- “程序视频奖励”按「小程序激励视频 / 视频广告奖励」理解（对应 wcx `SkipRewardedAds` / `RemoveVideoAds`）。
- “禁止全局广告”按「小程序全局嵌入广告请求拦截」理解（对应 wcx `RemoveEmbeddedAds`）；若指微信全局开屏/公众号/朋友圈广告，应拆分为上表已有的独立广告模块。
- “去 App 签名校验”的 CorePatch 方案只覆盖**系统安装/更新 APK 时的签名校验**，不等于微信进程内自检签名；后者需要另外定位微信自身校验点，风险更高，因此不建议并入本模块。

---

## 2. 各功能关键实现思路

### 2.1 自动勾选原图
- 参考：wcx `AutoEnableNoCompressOnSendMedia.kt`；WAuxiliary `AutoSelectOriginalPhotoHook.kt`。
- 旧路：拦截 `AlbumPreviewUI` / `ImagePreviewUI` 的 Intent 启动，写入 `send_raw_img=true`（WAuxiliary 做法）。
- wcx 8.0.80 修正：在 `AlbumPreviewUI`、`ImagePreviewUI`、`GalleryEntryUI` 的 `onCreate` 之前同时写入 `key_send_raw_image=true`、`send_raw_img=true`、`key_force_show_raw_image_button=true`。
- 兜底（更稳）：注册 `Application.ActivityLifecycleCallbacks`，`onActivityResumed` 后 300ms / 1000ms / 2500ms 遍历 `decorView`，按 `getResourceEntryName(view.id)` 匹配含 `origin`/`raw` 且排除 `finder`/`icons`/`creative` 的控件，未勾选则 `performClick()`。
- 当前状态：已实现第一版（Intent Hook），建议按 wcx 方案补生命周期视图树兜底。

### 2.2 语音转文本（聊天内）
- 参考：wcx `AutoSpeechToText.kt`（明确标注 8.0.80 方法签名变化）。
- 在消息 View 创建回调里取 `MsgInfo`，仅处理 `MessageType.VOICE`。
- 从 `chattingContext` 找 `apiManager` 字段 → 取 `transformChattingComponent` API → 找 `(MsgInfo)` 入参、返回 `com.tencent.mm.ui.chatting.viewitems.*` 的方法，`toString() == "NoTransform"` 表示尚未转写。
- 找转写方法（行为匹配，不写死参数个数）：`returnType == void`、参数个数 4..6、首参 `MsgInfo`、第二参 `boolean`、其余全 `int`；调用参数 `(msgInfo, true, -1, 0, ...)`（8.0.80 为 5 参）。
- 去重：按消息 id 做 LRU；同时调用 `markVoicePlayed` 清红点。
- 现有通知栏转写 `WeChatVoiceAdapter` 与 `VoiceTranscriptionQueue` 保留，聊天内转写是独立插件。

### 2.3 去除发送图片限制
- 参考：wcx `RemoveSendMediaCountLimit.kt`（22 行，纯 Intent extra）。
- Hook `AlbumPreviewUI` / `ImagePreviewUI` 的 `onCreate` 之前，对 `activity.intent` 执行 `putExtra("max_select_count", 999)`。
- 风险：仅改客户端选择上限，超量大文件上传可能被服务端限制；目前只按 wcx 做法放开选择数量。

### 2.4 消息左滑引用
- 参考：wcx `SwipeMessageOperations.kt`（约 300 行，含手势、动画、悬浮层）。
- DexKit 锚点：`searchPackages("com.tencent.mm.ui.chatting.viewitems") + usingEqStrings("MicroMsg.ChattingItemContainer")` 找所有消息气泡共享的容器类。
- Hook `onInterceptTouchEvent`（after）截获水平左滑（阈值 60dp、触摸斜率判断），并通过消息 View 创建回调（`ICreateViewListener.onCreateView`）把 `msgInfo`/`chattingContext` 绑定到当前 `View`。
- 触发后调用微信自己的引用入口，把该消息设为引用对象（与长按“引用”一致）；可扩展右滑复读/编辑。
- 风险：触摸拦截在部分消息类型或嵌套滑动控件上可能误触，需要按消息类型放行。

### 2.5 消息防撤回
- 参考：WAuxiliary `AntiRevoke1Hook.kt`；wcx `AntiMessageRecall.kt`；OKK `AntiRevokeHook.kt` / `AntiRevokeLogic.kt`。
- 最小方案（WAuxiliary）：DexKit `usingEqStrings("doRevokeMsg xmlSrvMsgId=%d talker=%s isGet=%s")` 定位系统消息消费方法（8.0.80 为 `w41.u.c(String,long,p0,String,String,String)`），`hookBefore` 直接 `resultNull()` 跳过撤回处理。
- 缺陷（wcx 注释）：8.0.80 中撤回路径不止这一处，且撤回会把 DB 行原位覆盖/标记删除；只 return null 在某些路径/进程下会失效或出现“提示已撤回但内容丢失”。
- 稳健方案（wcx / OKK 双路）：
  1. 定位 `NetSceneRevokeMsg` 的 notice 转换器（锚点字符串 `<sysmsg type="invokeMessage"><invokeMessage><text><![CDATA[%s]]></text>...`）；
  2. Hook 数据库 update/delete（`SnsInfo`/消息表）：拦截对已收消息行撤回标记的更新，保留原始 XML/内容，并在本地记录 `<talker>\u001F<msgSvrId>` 已撤回集合；
  3. 消息 View 创建回调里按集合给原消息加淡色/“已撤回”徽标；可选同时兼容系统灰条提示。
- 进程范围：撤回系统消息消费可能发生在 `com.tencent.mm:push` 等子进程，插件必须声明 `ProcessScope.ALL`（当前 8.0.80 实测主进程未触发该 Hook，已加子进程装载）。
- 风险：高；涉及消息完整性、封号/合规风险，强制默认关 + UI 警告。

### 2.6 自定义骰子猜拳（建议移除）
- 参考：WAuxiliary `EmojiGameHook.kt`；wcx `EmojiGameControl.kt`。
- 两个 DexKit 查找：
  - 随机数：`searchPackages("com.tencent.mm.sdk.platformtools")`，返回 `int`、参数 `(int,int)`、内部调用 `currentTimeMillis` 与 `nextInt`；`hookAfter` 按 `args[0] == 2`（猜拳 0..2）/ `== 5`（骰子 0..5）覆盖结果。
  - 面板点击：`usingEqStrings("MicroMsg.EmojiPanelClickListener")`（8.0.80 为 `yr.p.b(View,Context,int,vr.u0)`），`args[3]` 第一个 `int` 字段 `infoType == 0`，取 `IEmojiInfo` 字段 `getMd5()`；骰子 `08f223fa83f1ca34e143d1e580252c7c`、猜拳 `9bd1281af3a31710a45b84d736363691` 时弹选择框后调用原方法。
- 8.0.80 现状：新版收藏表情面板点击路径与 8.0.1280 的 `yr.p` / `i82.h.d` / `b9.Q` 不一致，当前实现会导致发送失败/结果未覆盖，已暂停并在 UI 标为高风险；**建议从产品中移除**。

### 2.7 拦截朋友圈广告
- 参考：wcx `RemoveMomentsAds.kt`（数据源 + 视图层双层）。
- 数据源层：`ADInfo` 构造函数 `(String)` `hookBefore` 阻断（return null）；监听 `SnsInfo` 表 insert，用 `WeMomentsApi.isAd(snsInfo)` 判断。
- 视图层兜底：Hook `ImproveSnsTimelineUI` / `SnsUserUI` 的 `onCreate`、`onResume`，延迟 0/200/800/2000ms 在 `WxRecyclerView` 上挂 adapter 数据观察，按 `snsInfo` 是否广告移除条目。
- 风险：低；`ADInfo` 类名依赖宿主版本，找不到时应降级为纯视图层过滤而不是崩溃。

### 2.8 拦截朋友圈播放（禁止自动播放）
- 参考：wcx `DisableVideosAutoPlay.kt`（完整说明 8.0.80 类名未混淆）。
- 目标类（8.0.80 实测）：`com.tencent.mm.plugin.sns.ui.OnlineVideoView`、`...ui.video.SnsTimelineVideoView`、`...sns.ad.timeline.video.online.CardOnlineVideoView`。
- Hook 无参方法：`K()V`（resumePlay）before 拦截（`result = null`）；`J()Z`（resumeByDataGain）before 拦截（`result = false`）；`onPrepared()V` after 时主动调用 `F()V` 暂停。
- 放行条件：当前页面属于全屏播放页（`SnsOnlineVideoActivity`/`SnsGalleryUI`/`SnsVideoDetailUI`/`SnsImageViewUI`）或最近 900ms 内检测到用户点击（`ACTION_DOWN/UP` 位移 ≤30px 且时长 ≤400ms）。
- UI：暂停后给视频 View 挂半透明播放标识，点击播放时隐藏。

### 2.9 朋友圈防删除
- 参考：wcx `AntiMomentsDelete.kt`；OKK `AntiMomentsDeleteHook.kt` / `AntiMomentsDeleteLogic.kt`。
- 双路拦截（缺一漏拦）：
  1. **update 路径**：监听 `SnsInfo` 表 update，若 `type` 属于已知朋友圈内容类型且 `sourceType == 0`（他人内容），`values.remove("sourceType")`，并将 `content` 的 protobuf 解析后附加水印 `[拦截删除]` 再写回。
  2. **delete 路径**：拦截 SQLite `delete`（`IDeleteFilter`），`whereClause` 为空直接放行；查 `SELECT userId FROM SnsInfo WHERE <where>` 与 `userinfo.username` 比较，全部是自己则放行，他人的直接返回 false（`result=0` 阻止删除）。
- 需要 Hook 微信自己的 SQLiteDatabase 封装（或 `SQLiteDatabase.update/delete` + 表名过滤）以取得表名/where 参数；DB 未就绪时一律放行，避免卡登录/清缓存。

### 2.10 禁止全局广告（小程序嵌入广告）
- 参考：wcx `miniapps/RemoveEmbeddedAds.kt`。
- DexKit：`usingEqStrings("MicroMsg.NetSceneJSOperateWxData", "doScene hash=%d, funcid=%d")` 定位 `NetSceneJSOperateWxData` 构造函数，检查请求 JSON 中的广告位 `posId`（跳过激励视频广告位，由 2.12 单独处理），命中则从参数中移除/清空广告请求。
- 另 Hook `BaseTransferRequest.onLoad`（`usingEqStrings("MicroMsg.BaseTransferRequest")`）改写回包里的广告数据；绕开不影响普通业务字段。

### 2.11 禁止开屏广告（小程序开屏广告）
- 参考：wcx `miniapps/RemoveSplashAds.kt`、`SkipSplash.kt`。
- DexKit 锚点（均 `allowFailure = true`，避免版本漂移导致整个功能装不上）：
  - `usingEqStrings("MicroMsg.AppBrandAdUtils[AppBrandSplashAd]", "isAdContact, appId:%s, canShowAd:%s")` → 强制返回 false；
  - `searchPackages("com.tencent.mm.plugin.appbrand.jsapi.auth") + usingEqStrings(...)` 的广告数据回调 → 跳过；
  - `usingEqStrings("MicroMsg.AppBrandAdUtils[AppBrandSplashAd]", "checkCanShowAd, show ad (splash ad debug mode open)")` → 强制 false；
  - `usingEqStrings("MicroMsg.JsApiShowSplashAd[AppBrandSplashAd]", "showSplashAd, show splash ad")` → 直接返回（不展示）；
  - `AppBrandAdUI.onCreate` before 直接结束页面（`forceSkip`）。
- `SkipSplash`（实验性）：`searchPackages("com.tencent.mm.plugin.appbrand") + usingEqStrings("Loading页展示")` 跳过启动页。

### 2.12 程序视频奖励（小程序激励视频）
- 参考：wcx `miniapps/SkipRewardedAds.kt`（304 行）、`RemoveVideoAds.kt`。
- 核心：Hook `com.tencent.mm.appbrand.commonjni.AppBrandJsBridgeBinding.subscribeHandler(String event, String payload)`：
  - `event == "onVideoTimeUpdate"` 时解析 payload JSON，把播放进度/完成状态改成“已播完”（RemoveVideoAds 做法，跳过小程序视频广告）；
  - 激励广告（RewardedAds）走脚本注入：DexKit 找 `NetSceneJSOperateWxData` 构造（`"MicroMsg.NetSceneJSOperateWxData","doScene hash=%d, funcid=%d"`）与 `JsValidationInjector`（`"MicroMsg.JsValidationInjector","hy: injecting file %s"`）以及 `PkgReader[%d] [%s]` / `AssetReader[%d][%s]` 资源读取点，把 SDK 广告控制脚本替换为“立即完成并发放奖励”的脚本。
- 风险：中低；改写 JS 桥事件需严格匹配 payload 结构，失败时回退原逻辑。

### 2.13 去除公众号文章广告
- 参考：wcx `system/RemoveArticleAds.kt`、`official_accounts/RemoveOfficialAccountAds.kt`。
- 文章页（cgi 21909）：拦截 `NetScene` 的响应字节（`WePacketManager.addInterceptor` 思路），对 `cgiId == 21909` 解析 protobuf→JSON，清空 `ad_slot_data`、`advertisement_info`、`no_ad_indicator_info`，`advertisement_num=0`，`check_ad_resp` 置空，再 `applyViewJson` + `toPacketBytes` 返回。
- 订阅号信息流/推荐流/聚合页：拦截公众号信息流响应，移除广告投放条目（逻辑同上，字段以实际 8.0.80 proto 为准）。
- 需要核心提供通用网络响应拦截插件（Hook `NetSceneQueue`/`INetScene` 或 protobuf 编解码入口），这属于中等工程量。

### 2.14 禁用热更新
- 参考：wcx `system/DisableHostHotUpdates.kt`。
- `com.tencent.tinker.loader.shareutil.ShareTinkerInternals` 所有 `isTinkerEnabled*` 方法 before 置 false（仅 boolean 返回值）。
- 通过 `PackageManager.setComponentEnabledSetting` 禁用四个组件：`TinkerPatchForeService`、`TinkerPatchService`、`TinkerPatchService$InnerService`、`DefaultTinkerResultService`。
- 可选清理 `/data/data/<wechat>/tinker`（需写权限，注意别在 onEnable 无权限时崩溃；仅作用于宿主数据目录）。
- 风险：中；关闭热更新会让微信失去紧急修复通道，但可避免模块适配被热更新破坏。

### 2.15 阻止自动调亮屏幕
- 参考：wcx `system/DisableHighBrightness.kt`（25 行）。
- Hook `com.android.internal.policy.PhoneWindow.setAttributes(WindowManager.LayoutParams)` before：若 `lp.screenBrightness >= 0.5f`，改为 `WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE`（-1，跟随系统亮度）。
- 风险：低；只降不升，兼容系统/微信各版本。

### 2.16 去除 App 签名校验（参考 CorePatch）
- 参考：CorePatch `hook/ApkSignatureVerifierHook.kt`、`PackageManagerServiceHook.kt`、`PackageManagerServiceUtilsHook.kt` 等 20 个 hook。
- 原理：CorePatch 作用于 **system_server**：
  - `ApkSignatureVerifier.verifyV1Signature` hookAfter：若抛错或返回 `ParseResult.error`，用已安装包签名或 APK 内签名构造 `SigningDetails` 覆盖返回；
  - `PackageManagerServiceUtils.verifySignatures`、`ReconcilePackageUtils`、`ScanPackageUtils`、`InstallPackageHelper`、`StrictJarVerifier`、`MessageDigest` 等配合修改；
  - `PackageManagerService.doesSignatureMatchForPermissions` 一并放行权限签名校验。
- 对本项目的含义：它需要单独的 LSPosed 系统框架作用域与系统权限，**不能放进只勾选微信的 imnotify 模块**；并且不能绕过微信进程内自检（如 `checkSignature`/native 校验）。建议从本模块移除该功能；若确实需要，独立成系统模块并默认关闭。

### 2.17 自动确认电脑登录
- 参考：wcx `system/AutoApproveDeviceLogin.kt`、OKK `AutoLoginWinHook.kt`、WAuxiliary `AutoLoginWinHook`。
- 目标类：`com.tencent.mm.plugin.webwx.ui.ExtDeviceWXLoginUI`。
- `onCreate(Bundle)` before：`activity.intent.putExtra("intent.key.function.control", 0x1 or 0x2 or 0x4)`（同步最近消息 | 显示登录设备 | 自动登录设备），并 `putExtra("intent.key.need.show.privacy.agreement", false)`。
- `initView()` after：按字段类型 `Button` 找到确认按钮并 `performClick()`（每个 activity 实例只点一次，避免重复）。
- 风险：**高**（账号被未授权设备登录），强制默认关 + UI 警告。

### 2.18 文件下载重定向
- 参考：wcx `chat/RedirectDownloadPath.kt`（318 行）、OKK `DownloadRedirectHook.kt`。
- 三个 DexKit 查找：
  1. `searchPackages("com.tencent.mm.vfs")`，声明类 `usingStrings("VFS.VFSStrategy", "Found wrong moving file: ", "accountSalt")`，参数 `String`、返回 `String`：hookBefore 若 `args[0] == "attachment"` 返回用户配置目录；
  2. `searchPackages("com.tencent.mm.pluginsdk.model.app")` + 声明类 `usingStrings("MicroMsg.AppMsgLogic", "summerbig initDownloadAttach ...")` 的 `(long, String, String, String)` 方法：hookBefore 改写 `args[3]` 为目标文件路径；
  3. 同类的 `initDownloadAttach` 记录插入方法 `(String, long, String, int, String, String, long, int, String, int)`：hookBefore 改写 `args[0]`。
- UI：在插件配置项中提供路径输入框；新增字符串配置键（需扩展 `ModuleSettings.WECHAT_STRING_KEYS` 与 `RemotePreferenceBridge`）。
- 风险：中；目录不可写/不存在时需要回退默认路径。

### 2.19 精简“我”页面
- 参考：wcx `beautify/HideMeTabPageItems.kt`。
- DexKit：`declaredClass = "com.tencent.mm.ui.MoreTabUI"`、`name = "onViewCreated"`。
- `hookAfter` 取 `args[0]` 为根 ViewGroup，注册 `OnGlobalLayoutListener`（用 WeakHashMap 防重复挂载），遍历所有 `TextView`，文本命中配置集合（“朋友圈”、“视频号/作品”、“卡包/小店与卡包”、“表情”）时把其父容器 `visibility = GONE`。
- 风险：低；纯 UI 隐藏，建议可逆（关闭插件即恢复）。

---

## 3. 插件化架构设计

### 3.1 分层

```
app (Compose UI + 配置同步)
  │ 读取 ModuleSettings 开关 / 高风险警告
  ▼
core (与业务无关)
  ├─ EnhancePlugin            插件契约（key/id/risk/processScope/pending）
  ├─ PluginContext            进程级服务（classLoader/prefs/appContext/HookRegistry）
  ├─ HookRegistry             句柄登记与反注册
  ├─ EnhancePluginManager     按配置 + 进程范围按需安装
  ├─ EnhanceRisk / ProcessScope
  └─ AntiDetection            统一反检测策略（骨架）
  ▲
adapter-wechat
  ├─ WeChatEnhanceHooks       注入进程入口薄桥接
  ├─ WeChatEnhanceCatalog     20 个功能的插件目录（实现/待接入 + 风险 + 作用域）
  └─ enhance.chat / moments / ads / system
                              独立 SwitchHook 插件（一个功能一个类）
adapter-qq (不走本体系，保持现状)
```

### 3.2 按需加载规则
1. `MainHook.onModuleLoaded` 仅放行主进程、SystemUI，以及宿主包的私有子进程（`AdapterRegistry.isSecondaryAdapterProcess`）。
2. 主进程走 `WeChatHookInstaller.install`（通知模块原有逻辑）后调用 `WeChatEnhanceHooks.install`；子进程在 `MainHook.onPackageReady` 调 `ImAdapter.installSecondaryProcess` → 同一 `WeChatEnhanceHooks.install`。
3. `EnhancePluginManager.installForProcess`：
   - 先按 `ProcessScope.matches(primaryProcess)` 过滤子进程范围；
   - 再按 `ModuleSettings.readBoolean(pref, plugin.key())` 过滤关闭项；
   - **没有开启的插件不会实例化/加载实现类**（目录只保存元数据和 Installer 引用；实现类应使用懒加载类，避免静态引用宿主混淆类）；
   - `pending()` 插件只记录 `pending key=...`，不加载实现；
   - 单个插件安装失败只影响自身（记录 `install_failed key=... type=...`），不阻断其他插件。
4. 所有句柄通过 `PluginContext.hooks()` 管理，插件禁用/模块卸载时 `releaseAll()` 统一反注册。

### 3.3 配置与 DexKit
- 布尔开关继续使用 `ModuleSettings.BOOLEAN_KEYS` + `RemotePreferenceBridge` 同步（已覆盖 20 个 `WeChatEnhance.*` 键）。
- 需要字符串/数值的功能（骰子点数、下载目录等）通过 `WECHAT_STRING_KEYS` 扩展；默认值由 `ModuleSettings.defaultString` 统一给出。
- DexKit 作为**可选懒加载服务**：
  - 参考 WAuxiliary `IDexFind`/`dexFind` 模式：每个插件声明 `dexFind(DexKitBridge)`，首次 `onEnable` 时才创建 `DexKitBridge`（从模块 APK 提取 `libdexkit.so` 或使用已安装 nativeLibraryDir）并查询；
  - 查询结果缓存为 `Method`/`Class` 句柄；DexKit 不可用（ABI 不匹配/初始化失败）时降级到 8.0.80 精确锚点或标记功能不可用，不影响其他插件；
  - 本仓库暂未引入 DexKit 依赖，骨架先用反射 + 现有 8.0.80 锚点；引入 DexKit 放在“聊天增强第一批”插件落地前。

### 3.4 反检测（核心统一处理）
- 核心提供 `AntiDetection`，插件禁止各自写反检测逻辑。
- 日志：默认不输出模块包名/路径/完整 Hook 列表；`AntiDetection.sanitize` 统一脱敏；诊断日志只在 DEBUG 构建输出。
- Java 层栈检测：参考 wcx `PreventXposedDetection.kt`：`searchPackages("com.tencent.mm.app") + usingEqStrings("com.zte.heartyservice.SCC.FrameworkBridge")`，命中方法 before 返回 false（仅 boolean 返回值）；默认作为核心可选配置，不对应业务开关。
- Native 层（后续阶段）：参考 wcx `NativeAntiDetection.kt`，通过 flag 文件在 native 初始化时对 `/proc/self/maps`、`dl_iterate_phdr` 等做隐藏；骨架阶段不引入 native 改动。

### 3.5 已落地代码骨架文件

| 文件 | 作用 |
|---|---|
| `core/.../enhance/EnhanceRisk.java` | LOW / MEDIUM / HIGH |
| `core/.../enhance/ProcessScope.java` | MAIN / SECONDARY / ALL |
| `core/.../enhance/EnhancePlugin.java` | 插件契约 |
| `core/.../enhance/HookRegistry.java` | Hook 句柄登记/统一释放 |
| `core/.../enhance/PluginContext.java` | 进程级共享上下文 |
| `core/.../enhance/EnhancePluginManager.java` | 配置/进程过滤 + 隔离安装 + 日志 |
| `core/.../enhance/AntiDetection.java` | 反检测策略骨架与日志脱敏 |
| `adapter-wechat/.../WeChatEnhanceCatalog.java` | 20 个功能的插件目录（3 个已实现 + 17 个 pending） |
| `adapter-wechat/.../WeChatEnhanceHooks.java` | 注入进程入口，委托给核心 Manager |

> 当前已接入：`auto_original`、`anti_revoke`（ALL 进程）、`pc_login_auto_confirm`；`emoji_game` 因 8.0.80 面板路径失效暂置 pending（高风险，建议移除）。其余功能在 `WeChatEnhanceCatalog` 中登记为 pending 元数据，后续按阶段实现插件类。

---

## 4. 高风险策略与 UI 警告

- 以下开关在 `ModuleSettings` 中默认均为 `false`：`anti_revoke`、`auto_confirm_pc_login`、`emoji_game`、`skip_signature_check`（`highRisk=true`）。
- UI 中这些条目标题前展示 `⚠`，副标题明确提示“高风险功能，可能触发账号风控或限制，请谨慎开启”。
- 骰子/猜拳选项卡片顶部固定显示红色提示：“⚠ 高风险：修改骰子/猜拳结果可能触发微信风控，建议保持关闭或移除该功能”。
- 建议后续为高风险开关增加二次确认弹窗（`AlertDialog`），并让 `emoji_game` / `skip_signature_check` 从 UI 直接移除。

---

## 5. 落地顺序建议

1. **第一批（聊天，已有参考且低~中风险）**：自动勾选原图（补视图树兜底）→ 去除发送图片限制 → 语音转文本 → 文件下载重定向 → 左滑引用。
2. **第二批（广告/朋友圈，低风险）**：朋友圈广告 → 朋友圈视频自动播放 → 小程序嵌入/开屏/激励视频广告 → 公众号文章广告 → 精简“我”页面 → 阻止自动调亮。
3. **第三批（系统/高风险）**：禁用热更新（需确认组件与目录权限）→ 防撤回（DB + UI 双路）→ 自动确认电脑登录（补隐私协议与重复点击保护）。
4. **不建议实现 / 移除**：自定义骰子猜拳、App 签名校验（CorePatch 属系统级，独立模块处理）。

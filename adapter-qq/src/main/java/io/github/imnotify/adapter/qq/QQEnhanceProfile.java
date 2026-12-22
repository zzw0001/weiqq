package io.github.imnotify.adapter.qq;

/**
 * QQ 9.2.70 (13350) enhancement anchors verified by decompiling the installed APK. Every name is
 * gated by {@link QQVersionRegistry#supportsEnhance} and re-validated by reflection (class,
 * method modifiers, parameter types and return type) before a hook is installed, so a mismatched
 * build fails closed and keeps QQ's native behavior.
 *
 * Verified facts for 9.2.70/13350:
 * - conversationtitlebutton.a is ConversationTitleBtnConfig; its no-arg boolean method decides
 *   whether a title button config is valid (QQ Show icon entry);
 * - DrawerFrameViewGroup has a private boolean (float, String) interception decision; negative dx
 *   is the left swipe that pulls the right drawer;
 * - aio.animation.u.q(BaseQQAppInterface, ArrayList, boolean, b, boolean, container, int, boolean)
 *   receives matched animation rules; config.a.m() holds the rule's keyword list;
 * - parts.QQSettingMeMenuPanelPartV3.onInitView(View) fills an ArrayList of items wrapping
 *   QQSettingMeBizBean and refreshes an AsyncListDifferDelegationAdapter via setItems(List).
 */
final class QQEnhanceProfile {
	static final String VERSION_NAME = "9.2.70";
	static final long VERSION_CODE = 13350L;

	static final String ID_HIDE_QQ_SHOW = "hide_qq_show";
	static final String ID_BLOCK_AI_EGG_ANIMATION = "block_ai_egg_animation";
	static final String ID_DISABLE_RIGHT_DRAWER = "disable_right_drawer";
	static final String ID_SLIM_SIDEBAR = "slim_sidebar";
	static final String ID_DISABLE_HOT_UPDATE = "disable_hot_update";
	static final String ID_SKIP_QR_LOGIN_WAIT = "skip_qr_login_wait";
	static final String ID_REMOVE_QR_LOGIN_CHECK = "remove_qr_login_check";
	static final String ID_AUTO_ORIGINAL = "auto_original_image";
	static final String ID_DOWNLOAD_REDIRECT = "download_redirect";
	static final String ID_CHAT_VOICE_TO_TEXT = "chat_voice_to_text";
	static final String ID_MULTI_SELECT_RECALL = "multi_select_recall";
	static final String ID_ANTI_REVOKE = "anti_revoke";
	static final String ID_FLASH_PIC = "flash_pic";
	static final String ID_DISABLE_CRASH_REPORT = "disable_crash_report";
	static final String ID_PLUS_MENU = "plus_menu_entry";

	static final String TARGET_CONVERSATION_TITLE_BUTTON =
			"com.tencent.mobileqq.util.conversationtitlebutton.a";
	static final String TARGET_DRAWER_FRAME =
			"com.tencent.aio.frame.drawer.DrawerFrameViewGroup";
	static final String TARGET_AIO_ANIMATION_DETECTOR =
			"com.tencent.mobileqq.aio.animation.u";
	static final String TARGET_AIO_ANIMATION_RULE =
			"com.tencent.mobileqq.aio.animation.config.a";
	static final String TARGET_SETTING_ME_PANEL =
			"com.tencent.mobileqq.parts.QQSettingMeMenuPanelPartV3";
	static final String TARGET_SETTING_ME_BEAN =
			"com.tencent.mobileqq.activity.qqsettingme.config.QQSettingMeBizBean";

	// Hot-update (RFix / MSF dex patch / splash config / telemetry) anchors, verified on 9.2.70.
	static final String TARGET_PATCH_DOWNLOAD_TASK = "com.tencent.rfix.lib.download.PatchDownloadTask";
	static final String TARGET_PATCH_ENGINE_BASE = "com.tencent.rfix.lib.engine.PatchEngineBase";
	static final String TARGET_PATCH_CONFIG = "com.tencent.rfix.lib.config.PatchConfig";
	static final String TARGET_MSF_PATCH_UTILS =
			"com.tencent.mobileqq.msf.core.net.utils.MsfHandlePatchUtils";
	static final String TARGET_RFIX_EXTRA_CONFIG =
			"com.tencent.mobileqq.msf.core.net.patch.RFixExtraConfig";
	static final String TARGET_DEX_PATCH_INSTALLER = "com.tencent.hotpatch.DexPatchInstaller";
	static final String TARGET_CONFIG_SERVLET =
			"com.tencent.mobileqq.config.splashlogo.ConfigServlet";
	static final String TARGET_RESP_GET_CONFIG =
			"com.tencent.mobileqq.config.struct.splashproto.ConfigurationService$RespGetConfig";
	static final String TARGET_SPLASH_CONFIG =
			"com.tencent.mobileqq.config.struct.splashproto.ConfigurationService$Config";
	static final String TARGET_PATCH_REPORTER =
			"com.tencent.mobileqq.msf.core.net.patch.PatchReporter";
	static final String TARGET_MMKV = "com.tencent.mmkv.MMKV";
	static final int HOT_PATCH_CONFIG_TYPE = 46;

	// QR login anchors, verified on 9.2.70.
	static final String TARGET_QR_AUTH_COUNTDOWN = "com.tencent.biz.qrcode.activity.r";
	static final String TARGET_QR_LOGIN_AUTH_ACTIVITY =
			"com.tencent.biz.qrcode.activity.QRLoginAuthActivity";
	static final String TARGET_DIALOG_UTIL = "com.tencent.mobileqq.utils.DialogUtil";
	static final String TARGET_QR_AGENT_LOGIN_MANAGER = "com.tencent.open.agent.QrAgentLoginManager";

	// Image picker / original-photo anchors, verified on 9.2.70.
	static final String TARGET_PHOTO_PANEL_VB =
			"com.tencent.mobileqq.aio.panel.photo.PhotoPanelVB";
	static final String METHOD_HANDLE_UI_STATE = "handleUIState";
	static final String TARGET_QBASEALBUM_CONFIG =
			"com.tencent.qqnt.qbasealbum.model.Config";
	static final String METHOD_CONFIG_QUALITY_RAW = "s";

	// File receive redirect anchors, verified on 9.2.70.
	static final String TARGET_VFS_ASSISTANT_UTILS = "com.tencent.mobileqq.vfs.VFSAssistantUtils";
	static final String METHOD_GET_SDK_PRIVATE_PATH = "getSDKPrivatePath";
	static final String TARGET_GUILD_MSG_API_IMPL =
			"com.tencent.guild.api.msg.impl.GuildMsgApiImpl";
	static final String METHOD_GET_NT_KERNEL_EXT_DATA_PATH = "getNTKernelExtDataPath";
	static final String QQ_RECV_RELATIVE_DIR = "Tencent/QQfile_recv";

	// Chat voice message auto transcription anchor, verified on 9.2.70.
	static final String TARGET_AIO_PTT_CONTENT_COMPONENT =
			"com.tencent.mobileqq.aio.msglist.holder.component.ptt.AIOPttContentComponent";

	// High-risk message actions, verified on 9.2.70.
	static final String TARGET_AIO_MSG_ITEM = "com.tencent.mobileqq.aio.msg.AIOMsgItem";
	static final String TARGET_MSG_RECORD = "com.tencent.qqnt.kernel.nativeinterface.MsgRecord";
	static final int MSG_RECORD_FLASH_PIC_BIT = 8192;
	static final String TARGET_WRAPPER_SESSION_PROXY =
			"com.tencent.qqnt.kernel.nativeinterface.IQQNTWrapperSession$CppProxy";
	static final String TARGET_MULTI_SELECT_BAR_VB =
			"com.tencent.mobileqq.aio.input.multiselect.MultiSelectBarVB";
	static final String TARGET_MULTI_SELECT_HELPER =
			"com.tencent.mobileqq.aio.msglist.holder.component.multifoward.b";
	static final String TARGET_AIO_CONTEXT = "com.tencent.aio.api.runtime.a";
	static final String TARGET_MOBILE_QQ = "mqq.app.MobileQQ";
	// Message row / picture bubble anchors for anti-revoke and flash-picture captions, verified on
	// 9.2.70/13350.
	static final String TARGET_AIO_BUBBLE_MSG_ITEM_VB =
			"com.tencent.mobileqq.aio.msglist.holder.AIOBubbleMsgItemVB";
	static final String TARGET_BASE_CONTENT_COMPONENT =
			"com.tencent.mobileqq.aio.msglist.holder.component.BaseContentComponent";
	static final String TARGET_AIO_PIC_CONTENT_COMPONENT =
			"com.tencent.mobileqq.aio.msglist.holder.component.pic.AIOPicContentComponent";
	static final String TARGET_AIO_DATA_MSG_ITEM = "com.tencent.aio.data.msglist.a";
	static final String TARGET_MVI_UI_STATE = "com.tencent.mvi.base.mvi.MviUIState";
	// Kernel profile cache used only to show a contact remark/nickname in the anti-revoke notice.
	static final String TARGET_KERNEL_SERVICE = "com.tencent.qqnt.kernel.api.IKernelService";
	static final String TARGET_WRAPPER_SESSION =
			"com.tencent.qqnt.kernel.nativeinterface.IQQNTWrapperSession";
	static final String TARGET_KERNEL_PROFILE_SERVICE =
			"com.tencent.qqnt.kernel.nativeinterface.IKernelProfileService";
	static final String TARGET_CORE_INFO = "com.tencent.qqnt.kernel.nativeinterface.CoreInfo";
	static final String TARGET_KERNEL_AVATAR_SERVICE =
			"com.tencent.qqnt.kernel.nativeinterface.IKernelAvatarService";
	static final String TARGET_AVATAR_SIZE = "com.tencent.qqnt.kernel.nativeinterface.AvatarSize";
	// QQ host face decoder cache for real contact/group avatars in rebuilt notifications.
	static final String TARGET_QQ_AVATAR_SERVICE =
			"com.tencent.mobileqq.avatar.api.IQQAvatarService";
	static final String TARGET_APP_INTERFACE = "com.tencent.common.app.AppInterface";
	static final String METHOD_GET_CURRENT_UIN = "getCurrentUin";
	static final String TARGET_FACE_DECODER = "com.tencent.mobileqq.app.face.IFaceDecoder";
	static final String TARGET_FACE_DECODER_IMPL = "com.tencent.mobileqq.app.face.FaceDecoder";
	static final String TARGET_DECODE_LISTENER =
			"com.tencent.mobileqq.avatar.listener.DecodeTaskCompletionListener";

	// QQ crash reporter interface verified on 9.2.70/13350: QQCrashReportManager has exactly one
	// public, non-static void two-parameter entry (String, com.tencent.qqperf.monitor.crash.f)
	// used by CrashReport to report logs. Its obfuscated method name is never hardcoded.
	static final String TARGET_QQ_CRASH_REPORT_MANAGER =
			"com.tencent.qqperf.monitor.crash.QQCrashReportManager";

	// Recent-page "+" plus menu, verified on 9.2.70/13350: PopupMenuDialog.conversationPlusBuild
	// builds the menu from MenuItem(int, String, String, int) rows and later invokes the passed
	// OnClickActionListener with the selected row. The hook appends one row and wraps the listener.
	static final String TARGET_POPUP_MENU_DIALOG = "com.tencent.widget.PopupMenuDialog";
	static final String TARGET_POPUP_MENU_ITEM = "com.tencent.widget.PopupMenuDialog$MenuItem";
	static final String TARGET_POPUP_MENU_CLICK_LISTENER =
			"com.tencent.widget.PopupMenuDialog$OnClickActionListener";
	static final String TARGET_POPUP_MENU_DISMISS_LISTENER =
			"com.tencent.widget.PopupMenuDialog$OnDismissListener";
	static final String METHOD_CONVERSATION_PLUS_BUILD = "conversationPlusBuild";
	static final String METHOD_POPUP_MENU_ON_CLICK_ACTION = "onClickAction";

	// Direct reply helper, verified on 9.2.70/13350. sendText/syncSendText send through QQ's NT
	// AIO message service; syncSendText avoids the main-thread dispatcher hop.
	static final String TARGET_MSG_SEND_HELPER = "com.tencent.qqnt.aio.api.IMsgSendHelper";
	static final String TARGET_MSG_SEND_HELPER_IMPL =
			"com.tencent.qqnt.aio.api.impl.MsgSendHelperImpl";
	static final String METHOD_SEND_TEXT = "sendText";
	static final String METHOD_SYNC_SEND_TEXT = "syncSendText";

	static final String METHOD_ON_INIT_VIEW = "onInitView";
	static final String METHOD_SET_ITEMS = "setItems";
	static final String METHOD_RULE_KEYWORDS = "m";

	private QQEnhanceProfile() {}
}

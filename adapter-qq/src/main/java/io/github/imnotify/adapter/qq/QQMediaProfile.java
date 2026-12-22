package io.github.imnotify.adapter.qq;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * APK-verified QQ kernel/media profile. Every class, method and field named here is validated at
 * runtime before any host-internal call is made. Only exact versionName + versionCode matches are
 * accepted; unknown builds stay on the standard notification path.
 *
 * QQ 9.2.70 (13350) facts verified statically from the APK:
 * - IMsgService extends the kernel message interface ab and is available through QRoute;
 * - ab.getMsgsByMsgId / getRichMediaElement / cancelGetRichMediaElement;
 * - RichMediaElementGetReq field layout and RichMediaFilePathInfo constructor layout;
 * - PicElement thumbnail paths: thumbPath keys 0 / 198 / 720 and non-original thumb downloadType 2.
 * The download source/trigger constants are validated against the real device during the first
 * smoke test; any failure degrades to the original notification.
 */
final class QQMediaProfile {
	static final int PIC_ELEMENT_TYPE = 2;
	static final int IMAGE_DOWNLOAD_TYPE_THUMB = 2; // non-original thumb tier (ORIGINAL is 1)
	static final int IMAGE_THUMB_SIZE_SMALL = 198;
	static final int IMAGE_THUMB_SIZE_BIG = 720;
	static final int IMAGE_DOWN_SOURCE_TYPE = 1;
	static final int IMAGE_TRIGGER_TYPE = 1;

	final String label;
	final String versionName;
	final long versionCode;

	final String qrouteClass = "com.tencent.mobileqq.qroute.QRoute";
	final String qrouteApi = "api";
	final String msgServiceInterface = "com.tencent.qqnt.msg.api.IMsgService";
	final String kernelMsgInterface = "com.tencent.qqnt.kernel.api.ab";
	final String kernelServiceInterface = "com.tencent.qqnt.kernel.api.IKernelService";
	final String kernelGetMsgService = "getMsgService";
	final String mobileQQClass = "mqq.app.MobileQQ";
	final String appRuntimeClass = "mqq.app.AppRuntime";
	final String getRuntimeService = "getRuntimeService";
	final String appRuntimeCurrentUid = "getCurrentUid";

	final String contactClass = "com.tencent.qqnt.kernelpublic.nativeinterface.Contact";
	final String msgRecordClass = "com.tencent.qqnt.kernel.nativeinterface.MsgRecord";
	final String msgElementClass = "com.tencent.qqnt.kernel.nativeinterface.MsgElement";
	final String textElementClass = "com.tencent.qqnt.kernel.nativeinterface.TextElement";
	final String msgOperateCallbackClass = "com.tencent.qqnt.kernel.nativeinterface.IMsgOperateCallback";
	final String getMsgsByMsgId = "getMsgsByMsgId";
	final String getLatestDbMsgs = "getLatestDbMsgs";

	final String picElementClass = "com.tencent.qqnt.kernel.nativeinterface.PicElement";
	final String richMediaElementGetReqClass = "com.tencent.qqnt.kernel.nativeinterface.RichMediaElementGetReq";
	final String richMediaFilePathInfoClass = "com.tencent.qqnt.kernel.nativeinterface.RichMediaFilePathInfo";
	final String getRichMediaElement = "getRichMediaElement";
	final String cancelGetRichMediaElement = "cancelGetRichMediaElement";
	final String assembleRichMediaFilePath = "assembleMobileQQRichMediaFilePath";
	final String recallMsg = "recallMsg";
	final String operateCallbackClass =
			"com.tencent.qqnt.kernel.nativeinterface.IOperateCallback";

	final String contactChatType = "chatType";
	final String contactPeerUid = "peerUid";
	final String contactGuildId = "guildId";

	final String recordMsgId = "msgId";
	final String recordMsgSeq = "msgSeq";
	final String recordMsgTime = "msgTime";
	final String recordChatType = "chatType";
	final String recordPeerUid = "peerUid";
	final String recordGuildId = "guildId";
	final String recordSenderUid = "senderUid";
	final String recordSendRemarkName = "sendRemarkName";
	final String recordSendNickName = "sendNickName";
	final String recordSendMemberName = "sendMemberName";
	final String recordPeerName = "peerName";
	final String recordElements = "elements";

	final String elementElementId = "elementId";
	final String elementElementType = "elementType";
	final String elementPicElement = "picElement";
	final String elementTextElement = "textElement";
	final String textElementContent = "content";
	final String pttElementClass = "com.tencent.qqnt.kernel.nativeinterface.PttElement";
	final String elementPttElement = "pttElement";
	final String pttElementText = "text";
	final String pttElementTranslateStatus = "translateStatus";
	final String pttElementAutoConvertText = "autoConvertText";
	final String pttElementCanConvertText = "canConvert2Text";
	final String translatePtt2Text = "translatePtt2Text";
	static final int PTT_ELEMENT_TYPE = 4;
	static final int PTT_TRANSLATE_STATUS_SUCCESS = 2;

	final String picThumbPath = "thumbPath";
	final String picMd5HexStr = "md5HexStr";
	final String picFileName = "fileName";
	final String picFileUuid = "fileUuid";
	final String picSubType = "picSubType";
	final String picImportRichMediaContext = "importRichMediaContext";
	final String picIsInApplicationDataPath = "isInApplicationDataPath";
	final String picFileSize = "fileSize";
	final String picWidth = "picWidth";
	final String picHeight = "picHeight";

	final String reqMsgId = "msgId";
	final String reqPeerUid = "peerUid";
	final String reqChatType = "chatType";
	final String reqElementId = "elementId";
	final String reqDownloadType = "downloadType";
	final String reqThumbSize = "thumbSize";
	final String reqDownSourceType = "downSourceType";
	final String reqTriggerType = "triggerType";

	final String pathInfoElementType = "elementType";
	final String pathInfoElementSubType = "elementSubType";
	final String pathInfoMd5HexStr = "md5HexStr";
	final String pathInfoFileName = "fileName";
	final String pathInfoDownloadType = "downloadType";
	final String pathInfoThumbSize = "thumbSize";
	final String pathInfoImportRichMediaContext = "importRichMediaContext";
	final String pathInfoFileUuid = "fileUuid";
	final String pathInfoNeedCreate = "needCreate";
	final String pathInfoIsInApplicationDataPath = "isInApplicationDataPath";

	private QQMediaProfile(String versionName, long versionCode) {
		this.versionName = versionName;
		this.versionCode = versionCode;
		this.label = versionName + "/" + versionCode;
	}

	private static final QQMediaProfile QQ_9_2_70_13350 = new QQMediaProfile("9.2.70", 13350L);

	@Nullable
	static QQMediaProfile forVersion(@Nullable String versionName, long versionCode) {
		if ("9.2.70".equals(versionName) && versionCode == 13350L) return QQ_9_2_70_13350;
		return null;
	}

	@NonNull @Override public String toString() {
		return "QQMediaProfile{" + label + "}";
	}
}

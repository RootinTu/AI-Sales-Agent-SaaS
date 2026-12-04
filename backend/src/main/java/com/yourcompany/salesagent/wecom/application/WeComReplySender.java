package com.yourcompany.salesagent.wecom.application;

/**
 * 企微智能机器人回复回调通道。
 */
public interface WeComReplySender {

	/**
	 * 发送流式回复帧（企微 stream 协议要求 content 为当前累积全量文本）。
	 */
	void replyStream(String reqId, String chatId, String streamId, String content, boolean finish);
}

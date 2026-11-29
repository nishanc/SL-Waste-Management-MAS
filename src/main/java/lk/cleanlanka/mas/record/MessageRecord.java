package lk.cleanlanka.mas.record;

import java.util.List;

/**
 * One entry of the message trace. Sending, MaDKit delivery into a mailbox, and the
 * receiver's handling decision are separate records with distinct {@link Status} values,
 * so the trace distinguishes send success/failure from actual receipt and processing.
 *
 * @param agent      for SENT/SEND_FAILED the sender; otherwise the receiving agent
 * @param madkitCode MaDKit {@code ReturnCode} of the send call (SENT/SEND_FAILED only)
 * @param fipa       FIPA ACL string representation (SENT records only)
 */
public record MessageRecord(String runId, long seq, int tick, String phase, Status status, String agent,
		String messageId, String type, String performative, String protocol, String sender, List<String> receivers,
		String conversationId, String inReplyTo, String requestId, int revision, int assignmentVersion, int replyBy,
		int sentTick, String summary, String content, String madkitCode, String note, String fipa) {

	public MessageRecord {
		receivers = receivers == null ? List.of() : List.copyOf(receivers);
	}

	public enum Status {
		/** MaDKit accepted the message for delivery (ReturnCode SUCCESS). */
		SENT,
		/** MaDKit refused the send (e.g. NO_RECIPIENT_FOUND); nothing was delivered. */
		SEND_FAILED,
		/** The receiving agent took the message from its MaDKit mailbox. */
		RECEIVED,
		/** The receiver acted on the message. */
		PROCESSED,
		/** Discarded: refers to an old revision, version or a cancelled commitment. */
		STALE,
		/** Discarded: arrived after its protocol deadline (reply-by / offer expiry). */
		EXPIRED,
		/** Receiver could not interpret it and answered not-understood. */
		NOT_UNDERSTOOD
	}
}

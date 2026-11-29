package lk.cleanlanka.mas.acl;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lk.cleanlanka.mas.config.Json;
import lk.cleanlanka.mas.sim.Phase;
import madkit.kernel.Message;

/**
 * A FIPA-ACL message carried by MaDKit.
 * <p>
 * The class extends {@link madkit.kernel.Message}, so it is addressed, delivered and
 * correlated by MaDKit (sender/receiver {@code AgentAddress}, {@code ConversationID},
 * mailbox delivery). On top of that it carries every message parameter defined by the
 * FIPA ACL Message Structure Specification (SC00061G):
 * performative, sender, receiver, reply-to, content, language, encoding, ontology,
 * protocol, conversation-id, reply-with, in-reply-to and reply-by, plus user-defined
 * parameters prefixed with {@code X-} as permitted by SC00061G section 2.
 * <p>
 * Instances are immutable; MaDKit clones them for each receiver of a broadcast.
 * {@link #toFipaString()} renders the FIPA ACL string representation (SC00070I).
 */
public final class AclMessage extends Message {

	private static final long serialVersionUID = 1L;

	public static final String LANGUAGE = "JSON";
	public static final String ENCODING = "UTF-8";
	public static final String ONTOLOGY = "cleanlanka-waste-v1";
	public static final String PROTOCOL_COLLECTION = "cleanlanka-collection-contract-net";
	public static final String PROTOCOL_FACILITY = "fipa-contract-net";
	public static final String PROTOCOL_STATUS = "cleanlanka-status-inform";

	/** Simulation tick 0 corresponds to this wall-clock instant in FIPA DateTime fields. */
	public static final LocalDateTime SHIFT_START = LocalDateTime.of(2026, 1, 5, 6, 0);
	private static final DateTimeFormatter FIPA_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS");

	// --- FIPA ACL message parameters ---
	private final Performative performative;
	private final Aid sender;
	private final List<Aid> receivers;
	private final List<Aid> replyTo;
	private final transient Content content;
	private final String contentText;
	private final String protocol;
	private final String conversationId;
	private final String replyWith;
	private final String inReplyTo;
	private final int replyByTick; // -1 = none

	// --- user-defined parameters (X-...) ---
	private final String messageId;
	private final MessageType type;
	private final int tick;
	private final Phase phase;
	private final String requestId;
	private final int revision;
	private final int assignmentVersion;

	private AclMessage(Builder b) {
		this.performative = b.performative;
		this.sender = b.sender;
		this.receivers = List.copyOf(b.receivers);
		this.replyTo = List.copyOf(b.replyTo);
		this.content = b.content;
		this.contentText = Json.compact(b.content);
		this.protocol = b.type.protocol();
		this.conversationId = b.conversationId;
		this.replyWith = b.replyWith;
		this.inReplyTo = b.inReplyTo;
		this.replyByTick = b.replyByTick;
		this.messageId = b.messageId;
		this.type = b.type;
		this.tick = b.tick;
		this.phase = b.phase;
		this.requestId = b.requestId;
		this.revision = b.revision;
		this.assignmentVersion = b.assignmentVersion;
	}

	public static Builder builder(MessageType type) {
		return new Builder(type);
	}

	/** Builder enforcing the structural rules of FIPA ACL and of the application protocol. */
	public static final class Builder {
		private final MessageType type;
		private Performative performative;
		private Aid sender;
		private final List<Aid> receivers = new ArrayList<>();
		private final List<Aid> replyTo = new ArrayList<>();
		private Content content;
		private String conversationId;
		private String replyWith;
		private String inReplyTo;
		private int replyByTick = -1;
		private String messageId;
		private int tick = -1;
		private Phase phase;
		private String requestId;
		private int revision;
		private int assignmentVersion;

		private Builder(MessageType type) {
			this.type = Objects.requireNonNull(type);
			this.performative = type.defaultPerformative();
		}

		public Builder performative(Performative p) {
			this.performative = p;
			return this;
		}

		public Builder sender(Aid a) {
			this.sender = a;
			return this;
		}

		public Builder receiver(Aid a) {
			this.receivers.add(a);
			return this;
		}

		public Builder receivers(List<Aid> as) {
			this.receivers.addAll(as);
			return this;
		}

		public Builder replyTo(Aid a) {
			this.replyTo.add(a);
			return this;
		}

		public Builder content(Content c) {
			this.content = c;
			return this;
		}

		public Builder conversationId(String id) {
			this.conversationId = id;
			return this;
		}

		public Builder replyWith(String rw) {
			this.replyWith = rw;
			return this;
		}

		public Builder inReplyTo(String irt) {
			this.inReplyTo = irt;
			return this;
		}

		public Builder replyBy(int tick) {
			this.replyByTick = tick;
			return this;
		}

		public Builder messageId(String id) {
			this.messageId = id;
			return this;
		}

		public Builder stamp(int tick, Phase phase) {
			this.tick = tick;
			this.phase = phase;
			return this;
		}

		public Builder request(String requestId, int revision, int assignmentVersion) {
			this.requestId = requestId;
			this.revision = revision;
			this.assignmentVersion = assignmentVersion;
			return this;
		}

		/** Validates and builds; throws {@link IllegalStateException} if malformed. */
		public AclMessage build() {
			List<String> errors = new ArrayList<>();
			if (performative == null) {
				errors.add("performative is mandatory (SC00061 s.2)");
			} else if (!type.allows(performative)) {
				errors.add(type + " may not use performative " + performative.fipaName() + " (allowed: "
						+ type.allowedPerformatives() + ")");
			}
			if (sender == null) {
				errors.add("sender missing");
			}
			if (receivers.isEmpty()) {
				errors.add("at least one receiver required");
			}
			if (content == null) {
				errors.add("content missing");
			}
			if (conversationId == null || conversationId.isBlank()) {
				errors.add("conversation-id missing");
			}
			if (messageId == null || messageId.isBlank()) {
				errors.add("X-message-id missing");
			}
			if (tick < 0 || phase == null) {
				errors.add("X-tick / X-phase missing");
			}
			if (requestId == null || requestId.isBlank()) {
				errors.add("X-request-id missing");
			}
			if ((performative == Performative.CFP || performative == Performative.PROPOSE) && replyByTick < 0) {
				errors.add(performative.fipaName() + " requires reply-by (deadline)");
			}
			if (!errors.isEmpty()) {
				throw new IllegalStateException("Malformed ACL message " + type + ": " + String.join("; ", errors));
			}
			return new AclMessage(this);
		}
	}

	// ----- accessors -----

	public Performative performative() {
		return performative;
	}

	public Aid sender() {
		return sender;
	}

	public List<Aid> receivers() {
		return receivers;
	}

	public List<Aid> replyTo() {
		return replyTo;
	}

	public Content content() {
		return content;
	}

	@SuppressWarnings("unchecked")
	public <C extends Content> C contentAs(Class<C> c) {
		if (!c.isInstance(content)) {
			throw new IllegalStateException(type + " carries " + content.getClass().getSimpleName() + ", not "
					+ c.getSimpleName());
		}
		return (C) content;
	}

	public String contentText() {
		return contentText;
	}

	public String language() {
		return LANGUAGE;
	}

	public String encoding() {
		return ENCODING;
	}

	public String ontology() {
		return ONTOLOGY;
	}

	public String protocol() {
		return protocol;
	}

	public String conversationId() {
		return conversationId;
	}

	public String replyWith() {
		return replyWith;
	}

	public String inReplyTo() {
		return inReplyTo;
	}

	public int replyByTick() {
		return replyByTick;
	}

	public String messageId() {
		return messageId;
	}

	public MessageType type() {
		return type;
	}

	public int tick() {
		return tick;
	}

	public Phase phase() {
		return phase;
	}

	public String requestId() {
		return requestId;
	}

	public int revision() {
		return revision;
	}

	public int assignmentVersion() {
		return assignmentVersion;
	}

	public String senderId() {
		return sender.localName();
	}

	/** Application ids of all receivers. */
	public List<String> receiverIds() {
		return receivers.stream().map(Aid::localName).toList();
	}

	/** FIPA DateTime token for a simulation tick (tick 0 = {@link #SHIFT_START}). */
	public static String fipaDateTime(int tick) {
		return SHIFT_START.plusMinutes(tick).format(FIPA_DATE);
	}

	/** User-defined parameters (X-...), in a stable order. */
	public Map<String, String> userParameters() {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("X-message-id", messageId);
		m.put("X-message-type", type.name());
		m.put("X-tick", Integer.toString(tick));
		m.put("X-phase", phase.name());
		m.put("X-request-id", requestId);
		m.put("X-revision", Integer.toString(revision));
		m.put("X-assignment-version", Integer.toString(assignmentVersion));
		return m;
	}

	/** FIPA ACL string representation (SC00070I). */
	public String toFipaString() {
		StringBuilder sb = new StringBuilder("(").append(performative.fipaName());
		sb.append("\n  :sender ").append(sender.toFipa());
		sb.append("\n  :receiver (set");
		receivers.forEach(r -> sb.append(' ').append(r.toFipa()));
		sb.append(')');
		if (!replyTo.isEmpty()) {
			sb.append("\n  :reply-to (set");
			replyTo.forEach(r -> sb.append(' ').append(r.toFipa()));
			sb.append(')');
		}
		sb.append("\n  :content ").append(fipaString(contentText));
		sb.append("\n  :language ").append(LANGUAGE);
		sb.append("\n  :encoding ").append(ENCODING);
		sb.append("\n  :ontology ").append(ONTOLOGY);
		sb.append("\n  :protocol ").append(protocol);
		sb.append("\n  :conversation-id ").append(fipaWord(conversationId));
		if (replyWith != null) {
			sb.append("\n  :reply-with ").append(fipaWord(replyWith));
		}
		if (inReplyTo != null) {
			sb.append("\n  :in-reply-to ").append(fipaWord(inReplyTo));
		}
		if (replyByTick >= 0) {
			sb.append("\n  :reply-by ").append(fipaDateTime(replyByTick));
		}
		userParameters().forEach((k, v) -> sb.append("\n  :").append(k).append(' ').append(fipaWord(v)));
		return sb.append(")").toString();
	}

	/** Quotes a FIPA String literal. */
	static String fipaString(String s) {
		return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	/** Emits a FIPA Word if legal, otherwise a quoted String. */
	static String fipaWord(String s) {
		if (s == null || s.isEmpty()) {
			return "\"\"";
		}
		// FIPA Word: no whitespace, parentheses, '#' or '"'; must not start with a digit, '-' or '@'.
		boolean word = !Character.isDigit(s.charAt(0)) && s.charAt(0) != '-' && s.charAt(0) != '@'
				&& s.chars().allMatch(ch -> ch > 0x20 && ch < 0x7f && ch != '(' && ch != ')' && ch != '"'
						&& ch != '#');
		return word ? s : fipaString(s);
	}

	@Override
	public String toString() {
		return performative.fipaName() + "/" + type + " " + messageId + " " + senderId() + "->" + receiverIds()
				+ " conv=" + conversationId + " t=" + tick;
	}
}

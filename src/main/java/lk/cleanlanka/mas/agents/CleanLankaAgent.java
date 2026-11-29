package lk.cleanlanka.mas.agents;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.acl.Aid;
import lk.cleanlanka.mas.acl.Content;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.acl.Performative;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.record.Snapshots.Decision;
import lk.cleanlanka.mas.sim.CleanLankaOrganization;
import lk.cleanlanka.mas.sim.Phase;
import lk.cleanlanka.mas.sim.RunContext;
import madkit.kernel.AgentAddress;
import madkit.kernel.Agent.ReturnCode;
import madkit.kernel.Message;
import madkit.simulation.SimuAgent;

/**
 * Base class of every CleanLanka application agent: a real MaDKit {@link SimuAgent} with a
 * private state and its own MaDKit mailbox. Agents are not threaded; the
 * {@link lk.cleanlanka.mas.sim.WasteScheduler} activates one behaviour method per tick
 * through MaDKit activators.
 * <p>
 * Messaging helpers wrap MaDKit's {@code sendWithRole}, {@code replyWithRole} and
 * {@code broadcastWithRole}; the recorder only <em>observes</em> those calls and their
 * MaDKit return codes. Receipt is recorded when the agent takes a message out of its
 * MaDKit mailbox.
 */
public abstract class CleanLankaAgent extends SimuAgent {

	private static final int HISTORY = 40;

	protected final String id;
	protected final RunContext ctx;
	private final List<AclMessage> deferred = new ArrayList<>();
	private final Deque<Decision> decisions = new ArrayDeque<>();
	private final Deque<String> receivedLog = new ArrayDeque<>();
	private final List<String> rolesHeld = new ArrayList<>();
	private int messageSeq;

	protected CleanLankaAgent(String id, RunContext ctx) {
		this.id = id;
		this.ctx = ctx;
	}

	public final String id() {
		return id;
	}

	@Override
	public String getName() {
		return id;
	}

	/** Phase in which this agent is activated. */
	protected abstract Phase myPhase();

	/** Called from {@link #onActivation()} to create groups and request roles. */
	protected abstract void setupRoles();

	/** The agent's own perspective, for the inspector. */
	public abstract AgentView view();

	@Override
	protected void onActivation() {
		ctx.directory().register(this);
		setupRoles();
	}

	protected final int tick() {
		return ctx.tick();
	}

	/**
	 * Writes a line to this agent's MaDKit logger when per-agent windows are enabled (the
	 * classic MaDKit agent output). The text is only built when enabled, and logging never
	 * influences a decision.
	 */
	protected final void trace(java.util.function.Supplier<String> line) {
		if (ctx.agentLogs()) {
			getLogger().info(() -> "t" + tick() + "  " + line.get());
		}
	}

	private static String brief(AclMessage m) {
		return m.performative().fipaName() + "/" + m.type() + " [" + m.conversationId() + "] "
				+ m.content().summary();
	}

	// ------------------------------------------------------------------ organisation

	protected final void joinRole(String group, String role) {
		createGroup(CleanLankaOrganization.COMMUNITY, group); // ALREADY_GROUP if it exists: fine
		ReturnCode rc = requestRole(CleanLankaOrganization.COMMUNITY, group, role);
		if (rc != ReturnCode.SUCCESS && rc != ReturnCode.ROLE_ALREADY_HANDLED) {
			throw new IllegalStateException(id + " could not take role " + group + "/" + role + ": " + rc);
		}
		rolesHeld.add(group + "/" + role);
	}

	public final List<String> roles() {
		return List.copyOf(rolesHeld);
	}

	// ------------------------------------------------------------------ mailbox

	/**
	 * Moves everything from the MaDKit mailbox into a local buffer (recording receipt), then
	 * returns the messages that are eligible now under the rule documented in {@link Phase},
	 * in a deterministic order (tick, phase, sender id, message id).
	 */
	protected final List<AclMessage> takeEligibleMessages() {
		Message m;
		while ((m = nextMessage()) != null) {
			if (m instanceof AclMessage acl) {
				ctx.recorder().messageReceived(acl, id);
				trace(() -> "RECEIVED from " + acl.senderId() + ": " + brief(acl));
				remember(acl);
				deferred.add(acl);
			} else {
				ctx.recorder().event(EventType.DECISION, List.of(id), null,
						id + " ignored a non-ACL MaDKit message " + m.getClass().getSimpleName());
			}
		}
		int now = tick();
		Phase me = myPhase();
		List<AclMessage> eligible = new ArrayList<>();
		for (Iterator<AclMessage> it = deferred.iterator(); it.hasNext();) {
			AclMessage a = it.next();
			if (a.tick() < now || (a.tick() == now && a.phase().ordinal() < me.ordinal())) {
				eligible.add(a);
				it.remove();
			}
		}
		eligible.sort(Comparator.comparingInt(AclMessage::tick).thenComparing(AclMessage::phase)
				.thenComparing(AclMessage::senderId).thenComparing(AclMessage::messageId));
		return eligible;
	}

	private void remember(AclMessage a) {
		receivedLog.addFirst("t" + a.tick() + " " + a.performative().fipaName() + "/" + a.type() + " from "
				+ a.senderId() + ": " + a.content().summary());
		while (receivedLog.size() > HISTORY) {
			receivedLog.removeLast();
		}
	}

	protected final List<String> recentReceived(int n) {
		return receivedLog.stream().limit(n).toList();
	}

	/** Records how this agent handled a message (processed, stale, expired...). */
	protected final void handled(AclMessage m, Status status, String note) {
		ctx.recorder().messageHandled(m, id, status, note);
		if (status != Status.PROCESSED) {
			trace(() -> status + " " + m.type() + " from " + m.senderId() + ": " + note);
		}
	}

	private void traceSend(AclMessage m, ReturnCode rc) {
		trace(() -> (rc == ReturnCode.SUCCESS ? "SENT to " : "SEND FAILED (" + rc + ") to ")
				+ String.join(",", m.receiverIds()) + ": " + brief(m));
	}

	// ------------------------------------------------------------------ sending

	protected final Aid aid(String group, String role) {
		return Aid.of(id, CleanLankaOrganization.cgr(group, role));
	}

	/** Starts a message with sender, id and the tick/phase stamp filled in. */
	protected final AclMessage.Builder message(MessageType type, Performative p, String group, String myRole) {
		messageSeq++;
		return AclMessage.builder(type).performative(p).sender(aid(group, myRole))
				.messageId(String.format(Locale.ROOT, "%s-M%04d", id, messageSeq)).stamp(tick(), myPhase());
	}

	protected final AclMessage.Builder message(MessageType type, String group, String myRole) {
		return message(type, type.defaultPerformative(), group, myRole);
	}

	/** Point-to-point send through MaDKit, playing {@code myRole}. */
	protected final ReturnCode sendTo(AclMessage.Builder b, AgentAddress to, String myRole) {
		AclMessage m = b.receiver(Aid.of(ctx.directory().idOf(to),
				CleanLankaOrganization.cgr(to.getGroup(), to.getRole()))).build();
		ReturnCode rc = sendWithRole(m, to, myRole);
		ctx.recorder().messageSent(m, id, rc);
		traceSend(m, rc);
		return rc;
	}

	/** MaDKit reply: keeps MaDKit's ConversationID of the message being answered. */
	protected final ReturnCode replyTo(AclMessage original, AclMessage.Builder b, String myRole) {
		AgentAddress to = original.getSender();
		AclMessage m = b.receiver(original.sender()).inReplyTo(original.replyWith())
				.conversationId(original.conversationId()).build();
		ReturnCode rc = replyWithRole(m, original, myRole);
		ctx.recorder().messageSent(m, id, rc);
		traceSend(m, rc);
		if (to == null) {
			ctx.recorder().event(EventType.DECISION, List.of(id), null, id + " could not reply: no sender address");
		}
		return rc;
	}

	/**
	 * Role-based broadcast through MaDKit {@code broadcastWithRole}. Receivers are the
	 * current players of {@code group/role}, sorted by application id.
	 */
	protected final ReturnCode broadcastToRole(AclMessage.Builder b, String group, String role, String myRole) {
		List<AgentAddress> addrs = new ArrayList<>(
				getAgentsWithRole(CleanLankaOrganization.COMMUNITY, group, role));
		addrs.sort(Comparator.comparing(a -> ctx.directory().idOf(a)));
		if (addrs.isEmpty()) {
			AclMessage m = b.receiver(new Aid("role:" + CleanLankaOrganization.cgr(group, role), List.of())).build();
			ctx.recorder().messageSent(m, id, ReturnCode.NO_RECIPIENT_FOUND);
			traceSend(m, ReturnCode.NO_RECIPIENT_FOUND);
			return ReturnCode.NO_RECIPIENT_FOUND;
		}
		for (AgentAddress a : addrs) {
			b.receiver(Aid.of(ctx.directory().idOf(a), CleanLankaOrganization.cgr(group, role)));
		}
		AclMessage m = b.build();
		ReturnCode rc = broadcastWithRole(m, addrs, myRole);
		ctx.recorder().messageSent(m, id, rc);
		traceSend(m, rc);
		return rc;
	}

	/** Answers an uninterpretable message with FIPA not-understood. */
	protected final void notUnderstood(AclMessage m, String group, String myRole, String reason) {
		handled(m, Status.NOT_UNDERSTOOD, reason);
		replyTo(m, message(MessageType.NOT_UNDERSTOOD, group, myRole).request(m.requestId(), m.revision(),
				m.assignmentVersion()).content(new Content.NotUnderstood(m.type().name(),
						m.performative().fipaName(), reason)), myRole);
	}

	// ------------------------------------------------------------------ decisions

	/** Records a decision together with the reason the agent computed for it. */
	protected final void decide(String action, String reason) {
		decisions.addFirst(new Decision(tick(), action, reason));
		while (decisions.size() > HISTORY) {
			decisions.removeLast();
		}
		ctx.recorder().event(EventType.DECISION, List.of(id), null, id + ": " + action + " - " + reason);
		trace(() -> "DECISION " + action + "  -- because " + reason);
	}

	protected final List<Decision> recentDecisions(int n) {
		return decisions.stream().limit(n).toList();
	}

	protected static String kg(double v) {
		return String.format(Locale.ROOT, "%.0f kg", v);
	}
}

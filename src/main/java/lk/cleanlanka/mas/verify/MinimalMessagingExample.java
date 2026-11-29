package lk.cleanlanka.mas.verify;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import madkit.action.KernelAction;
import madkit.kernel.Agent;
import madkit.kernel.Madkit;
import madkit.messages.StringMessage;

/**
 * Stage-1 verification: two real MaDKit 6 agents exchange a message.
 * <p>
 * The pong agent plays role "responder" in group "verify" of community "CleanLankaVerify";
 * the ping agent sends a {@link StringMessage} to that role (MaDKit role-based addressing),
 * and waits for the reply, which MaDKit correlates by {@code ConversationID}.
 */
public final class MinimalMessagingExample {

	static final String COMMUNITY = "CleanLankaVerify";
	static final String GROUP = "verify";
	static final String RESPONDER = "responder";
	static final String REQUESTER = "requester";

	private MinimalMessagingExample() {
	}

	/** Result of one ping/pong exchange. */
	public record Exchange(String sendCode, String replyContent, String replySenderRole, boolean sameConversation) {
	}

	/** Responds to one message with "pong:" + content. */
	public static final class PongAgent extends Agent {
		@Override
		protected void onActivation() {
			createGroup(COMMUNITY, GROUP);
			requestRole(COMMUNITY, GROUP, RESPONDER);
		}

		@Override
		protected void onLive() {
			StringMessage m = waitNextMessage(10_000);
			if (m != null) {
				reply(new StringMessage("pong:" + m.getContent()), m);
			}
		}
	}

	/** Sends a message to the responder role and records the reply. */
	public static final class PingAgent extends Agent {
		final CompletableFuture<Exchange> result = new CompletableFuture<>();

		@Override
		protected void onActivation() {
			requestRole(COMMUNITY, GROUP, REQUESTER);
		}

		@Override
		protected void onLive() {
			StringMessage ping = new StringMessage("ping");
			var code = send(ping, COMMUNITY, GROUP, RESPONDER);
			StringMessage answer = waitAnswer(ping, 10_000);
			if (answer == null) {
				result.complete(new Exchange(code.name(), null, null, false));
			} else {
				result.complete(new Exchange(code.name(), answer.getContent(), answer.getSenderRole(),
						answer.getConversationID().equals(ping.getConversationID())));
			}
		}
	}

	/** Runs the exchange in a fresh headless kernel and shuts it down. */
	public static Exchange runExchange() throws Exception {
		lk.cleanlanka.mas.sim.MadkitCompat.prewarmThreadedClassCache();
		Madkit madkit = new Madkit("--headless", "--madkitLogLevel", "OFF", "--agentLogLevel", "WARNING",
				"--kernelLogLevel", "OFF");
		try {
			PongAgent pong = new PongAgent();
			PingAgent ping = new PingAgent();
			madkit.launchAgent(pong);
			madkit.launchAgent(ping);
			return ping.result.get(15, TimeUnit.SECONDS);
		} finally {
			madkit.doAction(KernelAction.EXIT);
		}
	}

	public static void main(String[] args) throws Exception {
		Exchange e = runExchange();
		System.out.println("send return code      : " + e.sendCode());
		System.out.println("reply content         : " + e.replyContent());
		System.out.println("reply sender role     : " + e.replySenderRole());
		System.out.println("same conversation id  : " + e.sameConversation());
		boolean ok = "SUCCESS".equals(e.sendCode()) && "pong:ping".equals(e.replyContent()) && e.sameConversation();
		System.out.println(ok ? "MINIMAL MADKIT MESSAGING: OK" : "MINIMAL MADKIT MESSAGING: FAILED");
		System.exit(ok ? 0 : 1);
	}
}

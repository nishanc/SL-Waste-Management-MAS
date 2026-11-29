package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.acl.Content;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.acl.Performative;
import lk.cleanlanka.mas.agents.CleanLankaAgent;
import lk.cleanlanka.mas.model.WasteType;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.sim.Phase;
import lk.cleanlanka.mas.sim.RunContext;
import lk.cleanlanka.mas.sim.SimulationSession;
import madkit.kernel.AgentAddress;
import madkit.kernel.Message;

import static lk.cleanlanka.mas.sim.CleanLankaOrganization.*;

/**
 * Uses a real MaDKit probe agent (launched into a paused simulation) to send late and stale
 * messages, and checks that the receiving agents classify them as EXPIRED / STALE without
 * reactivating anything.
 */
class StaleAndExpiryTest {

	/** Test agent; holds roles that no activator drives, so only the test thread acts for it. */
	static final class Probe extends CleanLankaAgent {
		static final String PROBE_ROLE = "probe";
		final List<AclMessage> inbox = new ArrayList<>();

		Probe(RunContext ctx) {
			super("PROBE", ctx);
		}

		@Override
		protected Phase myPhase() {
			return Phase.ENV_BEGIN;
		}

		@Override
		protected void setupRoles() {
			joinRole(PROCESSING, TRANSPORTER);
			joinRole(COLLECTION, PROBE_ROLE);
		}

		@Override
		public AgentView view() {
			return new AgentView(id, "test probe", roles(), "-", Map.of(), "-", List.of(), List.of(), List.of());
		}

		void drain() {
			Message m;
			while ((m = nextMessage()) != null) {
				inbox.add((AclMessage) m);
			}
		}

		AclMessage find(MessageType t) {
			drain();
			return inbox.stream().filter(m -> m.type() == t).findFirst().orElse(null);
		}

		void requestSlot(String conv) {
			broadcastToRole(message(MessageType.FACILITY_SLOT_REQUEST, PROCESSING, TRANSPORTER).conversationId(conv)
					.replyWith(conv).replyBy(tick() + 2).request(conv, 0, 0)
					.content(new Content.SlotRequest(id, WasteType.RECYCLABLE, 200, tick() + 1)), PROCESSING, RECYCLER,
					TRANSPORTER);
		}

		AclMessage acceptLate(AclMessage offer) {
			Content.SlotOffer o = offer.contentAs(Content.SlotOffer.class);
			AclMessage.Builder b = message(MessageType.FACILITY_SLOT_ACCEPT, Performative.ACCEPT_PROPOSAL, PROCESSING,
					TRANSPORTER).request(offer.conversationId(), 0, 0).content(new Content.SlotAccept(o.reservationId()));
			replyTo(offer, b, TRANSPORTER);
			return null;
		}

		void staleAcceptTo(String neighbourhood) {
			AgentAddress n = getAgentsWithRole(COMMUNITY, COLLECTION, REQUESTER).stream()
					.filter(a -> ctx.directory().idOf(a).equals(neighbourhood)).findFirst().orElseThrow();
			sendTo(message(MessageType.ACCEPT, COLLECTION, PROBE_ROLE).conversationId(neighbourhood + "-R999")
					.request(neighbourhood + "-R999", 7, 3).content(new Content.Accept(10, 0)), n, PROBE_ROLE);
		}

		void staleSlotCancel() {
			broadcastToRole(message(MessageType.FACILITY_SLOT_CANCEL, Performative.CANCEL, PROCESSING, TRANSPORTER)
					.conversationId("PROBE-S999").request("PROBE-S999", 0, 0)
					.content(new Content.SlotCancel("RF-RES999", "TEST", null)), PROCESSING, RECYCLER, TRANSPORTER);
		}
	}

	private static void stepTo(SimulationSession s, int ticks) {
		while (s.ticksDone() < ticks) {
			int target = s.ticksDone() + 1;
			s.step();
			s.awaitTicks(target, 10_000);
		}
	}

	@Test
	void expiredOfferCannotBeAcceptedAndStaleMessagesAreDiscarded() {
		try (SimulationSession s = SimulationSession.create(TestRuns.base().withDuration(40), "stale-test", null)) {
			Probe p = new Probe(s.context());
			s.launcher().launchAgent(p);
			stepTo(s, 1);
			p.requestSlot("PROBE-S001");
			stepTo(s, 2); // facility answers with an offer (expires 2 ticks later)
			AclMessage offer = p.find(MessageType.FACILITY_SLOT_OFFER);
			assertNotNull(offer, "facility made an offer");
			int expires = offer.contentAs(Content.SlotOffer.class).expiresAt();
			stepTo(s, expires + 2); // let the offer expire
			p.acceptLate(offer);
			p.staleAcceptTo("N1");
			p.staleSlotCancel();
			stepTo(s, s.ticksDone() + 2);

			List<MessageRecord> msgs = s.recorder().messages();
			assertTrue(msgs.stream().anyMatch(m -> m.status() == Status.EXPIRED && m.agent().equals("RF")
					&& m.type().equals("FACILITY_SLOT_ACCEPT")), "late accept classified as EXPIRED by RF");
			AclMessage refusal = p.find(MessageType.FACILITY_SLOT_CANCEL);
			assertNotNull(refusal, "facility answered the late accept");
			assertTrue(refusal.content().summary().contains("OFFER_EXPIRED"));
			assertTrue(refusal.performative() == Performative.FAILURE);
			assertTrue(s.recorder().events().stream().anyMatch(e -> e.type() == EventType.RESERVATION_EXPIRED),
					"facility recorded the expiry");
			assertTrue(s.recorder().events().stream().noneMatch(e -> e.type() == EventType.RESERVATION_CONFIRMED
					&& e.entities().contains("PROBE")), "expired offer never became a reservation");
			assertTrue(msgs.stream().anyMatch(m -> m.status() == Status.STALE && m.agent().equals("N1")
					&& m.type().equals("ACCEPT")), "stale ACCEPT discarded by N1");
			assertTrue(msgs.stream().anyMatch(m -> m.status() == Status.STALE && m.agent().equals("RF")
					&& m.type().equals("FACILITY_SLOT_CANCEL")), "cancel of unknown reservation is stale");
		}
	}
}

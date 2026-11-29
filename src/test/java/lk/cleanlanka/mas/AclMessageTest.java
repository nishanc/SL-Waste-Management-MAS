package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.acl.Aid;
import lk.cleanlanka.mas.acl.Content;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.acl.Performative;
import lk.cleanlanka.mas.config.ScenarioConfig.Urgency;
import lk.cleanlanka.mas.sim.Phase;

/** FIPA-ACL structure: mandatory parameters, performative rules and string encoding. */
class AclMessageTest {

	private AclMessage.Builder cfp() {
		return AclMessage.builder(MessageType.COLLECTION_REQUEST).sender(Aid.of("N1", "CleanLanka/collection/requester"))
				.receiver(Aid.of("T1", "CleanLanka/collection/collector")).conversationId("N1-R001")
				.replyWith("N1-R001/rev1").messageId("N1-M0001").stamp(3, Phase.NEIGHBOURHOODS).request("N1-R001", 1, 0)
				.content(new Content.CollectionRequest("N1", "N1", 500, 700, Urgency.NORMAL, 0, 120, 4, false, null));
	}

	@Test
	void all22FipaPerformativesAreDefined() {
		assertEquals(22, Performative.values().length);
		assertEquals(Performative.CFP, Performative.fromFipaName("cfp"));
		assertEquals("reject-proposal", Performative.REJECT_PROPOSAL.fipaName());
	}

	@Test
	void validMessageRendersFipaStringWithAllParameters() {
		AclMessage m = cfp().replyBy(4).build();
		String s = m.toFipaString();
		assertTrue(s.startsWith("(cfp"));
		for (String p : new String[] { ":sender", ":receiver", ":content", ":language JSON", ":encoding UTF-8",
				":ontology cleanlanka-waste-v1", ":protocol cleanlanka-collection-contract-net",
				":conversation-id N1-R001", ":reply-with", ":reply-by 20260105T060400000", ":X-message-type" }) {
			assertTrue(s.contains(p), "missing " + p + " in\n" + s);
		}
		assertEquals("N1", m.senderId());
	}

	@Test
	void cfpWithoutReplyByIsRejected() {
		assertThrows(IllegalStateException.class, () -> cfp().build());
	}

	@Test
	void performativeMustMatchMessageType() {
		assertThrows(IllegalStateException.class, () -> cfp().replyBy(4).performative(Performative.INFORM).build());
	}

	@Test
	void cancelMayBeCancelOrFailureButNotPropose() {
		assertTrue(MessageType.CANCEL.allows(Performative.CANCEL));
		assertTrue(MessageType.CANCEL.allows(Performative.FAILURE));
		assertTrue(!MessageType.CANCEL.allows(Performative.PROPOSE));
	}
}

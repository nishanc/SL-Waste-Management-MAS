package lk.cleanlanka.mas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import lk.cleanlanka.mas.verify.MinimalMessagingExample;
import lk.cleanlanka.mas.verify.MinimalMessagingExample.Exchange;

/** Stage-1 check: two real MaDKit agents exchange a message through role-based addressing. */
class MadkitMessagingTest {

	@Test
	void twoRealMadkitAgentsExchangeAMessage() throws Exception {
		Exchange e = MinimalMessagingExample.runExchange();
		assertEquals("SUCCESS", e.sendCode(), "MaDKit send return code");
		assertEquals("pong:ping", e.replyContent(), "reply content");
		assertTrue(e.sameConversation(), "MaDKit reply keeps the ConversationID");
	}
}

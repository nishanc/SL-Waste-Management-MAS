package lk.cleanlanka.mas.acl;

/**
 * The 22 communicative acts of the FIPA Communicative Act Library Specification
 * (FIPA SC00037J). The {@link #fipaName()} is the token used in the FIPA ACL string
 * representation (FIPA SC00070I).
 */
public enum Performative {
	ACCEPT_PROPOSAL("accept-proposal"),
	AGREE("agree"),
	CANCEL("cancel"),
	CFP("cfp"),
	CONFIRM("confirm"),
	DISCONFIRM("disconfirm"),
	FAILURE("failure"),
	INFORM("inform"),
	INFORM_IF("inform-if"),
	INFORM_REF("inform-ref"),
	NOT_UNDERSTOOD("not-understood"),
	PROPAGATE("propagate"),
	PROPOSE("propose"),
	PROXY("proxy"),
	QUERY_IF("query-if"),
	QUERY_REF("query-ref"),
	REFUSE("refuse"),
	REJECT_PROPOSAL("reject-proposal"),
	REQUEST("request"),
	REQUEST_WHEN("request-when"),
	REQUEST_WHENEVER("request-whenever"),
	SUBSCRIBE("subscribe");

	private final String fipaName;

	Performative(String fipaName) {
		this.fipaName = fipaName;
	}

	public String fipaName() {
		return fipaName;
	}

	public static Performative fromFipaName(String name) {
		for (Performative p : values()) {
			if (p.fipaName.equals(name)) {
				return p;
			}
		}
		throw new IllegalArgumentException("Not a FIPA performative: " + name);
	}
}

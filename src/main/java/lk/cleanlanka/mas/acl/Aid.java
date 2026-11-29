package lk.cleanlanka.mas.acl;

import java.util.List;

/**
 * FIPA agent identifier (agent-identifier :name ... :addresses ...). The name is the
 * stable application identifier qualified by the platform name; the addresses are the
 * MaDKit organisational addresses (community/group/role) the agent is reachable through.
 */
public record Aid(String name, List<String> addresses) {

	public static final String PLATFORM = "CleanLanka";

	public Aid {
		addresses = addresses == null ? List.of() : List.copyOf(addresses);
	}

	public static Aid of(String appId, String... addresses) {
		return new Aid(appId + "@" + PLATFORM, List.of(addresses));
	}

	/** The application identifier (name without the platform suffix). */
	public String localName() {
		int at = name.indexOf('@');
		return at < 0 ? name : name.substring(0, at);
	}

	public String toFipa() {
		StringBuilder sb = new StringBuilder("(agent-identifier :name ").append(AclMessage.fipaWord(name));
		if (!addresses.isEmpty()) {
			sb.append(" :addresses (sequence");
			for (String a : addresses) {
				sb.append(' ').append(AclMessage.fipaWord("madkit://" + a));
			}
			sb.append(')');
		}
		return sb.append(')').toString();
	}

	@Override
	public String toString() {
		return localName();
	}
}

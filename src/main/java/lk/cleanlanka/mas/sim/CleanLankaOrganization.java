package lk.cleanlanka.mas.sim;

/**
 * Application organisation (MaDKit AGR model: Agent / Group / Role).
 * <p>
 * Community {@value #COMMUNITY} contains three application groups. MaDKit's own simulation
 * engine groups ({@code ENGINE}, {@code model}) also live in this community (the
 * {@link CleanLankaLauncher} names its simulation community "CleanLanka"), but they are
 * separate groups and are never used for application messages.
 */
public final class CleanLankaOrganization {

	public static final String COMMUNITY = "CleanLanka";

	/** Collection market: neighbourhoods request, trucks collect. */
	public static final String COLLECTION = "collection";
	public static final String REQUESTER = "requester";
	public static final String COLLECTOR = "collector";

	/** Processing chain: trucks transport, facilities receive. */
	public static final String PROCESSING = "processing";
	public static final String TRANSPORTER = "transporter";
	public static final String RECYCLER = "recycler";
	public static final String DISPOSAL_OPERATOR = "disposal_operator";

	/** Monitoring: viewer and recorder observe status broadcasts. */
	public static final String MONITORING = "monitoring";
	public static final String OBSERVER = "observer";
	/** Agents that publish status to the monitoring group hold this role there. */
	public static final String REPORTER = "reporter";

	private CleanLankaOrganization() {
	}

	public static String cgr(String group, String role) {
		return COMMUNITY + "/" + group + "/" + role;
	}
}

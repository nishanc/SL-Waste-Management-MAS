package lk.cleanlanka.mas.acl;

import java.util.EnumSet;
import java.util.Set;

import static lk.cleanlanka.mas.acl.Performative.*;

/**
 * Application-level message types (the assignment's protocol vocabulary) and the FIPA
 * performatives each may legally carry. The application type travels in the user-defined
 * ACL parameter {@code X-message-type}; the performative is the FIPA speech act.
 * <p>
 * {@link #BID_REJECTED} and {@link #NOT_UNDERSTOOD} are additions required for FIPA
 * Contract Net conformance (reject-proposal to losing bidders) and for FIPA's rule that
 * an agent answers messages it cannot interpret with not-understood.
 */
public enum MessageType {
	COLLECTION_REQUEST(CFP),
	BID(PROPOSE),
	DECLINE(REFUSE),
	AWARD(ACCEPT_PROPOSAL),
	BID_REJECTED(REJECT_PROPOSAL),
	ACCEPT(AGREE),
	REJECT(REFUSE),
	/** CANCEL: cancel (requester withdraws) or failure (contractor can no longer perform). */
	CANCEL(Performative.CANCEL, FAILURE),
	STATUS_UPDATE(INFORM),
	COMPLETE(INFORM),
	FACILITY_SLOT_REQUEST(CFP),
	FACILITY_SLOT_OFFER(PROPOSE),
	FACILITY_SLOT_ACCEPT(ACCEPT_PROPOSAL),
	FACILITY_SLOT_CONFIRM(CONFIRM),
	/**
	 * FACILITY_SLOT_CANCEL: cancel (truck withdraws a confirmed slot), reject-proposal (truck
	 * declines an offer) or failure (facility can no longer honour the slot).
	 */
	FACILITY_SLOT_CANCEL(Performative.CANCEL, REJECT_PROPOSAL, FAILURE),
	NOT_UNDERSTOOD(Performative.NOT_UNDERSTOOD);

	private final Performative defaultPerformative;
	private final Set<Performative> allowed;

	MessageType(Performative first, Performative... others) {
		this.defaultPerformative = first;
		this.allowed = EnumSet.of(first, others);
	}

	public Performative defaultPerformative() {
		return defaultPerformative;
	}

	public boolean allows(Performative p) {
		return allowed.contains(p);
	}

	public Set<Performative> allowedPerformatives() {
		return Set.copyOf(allowed);
	}

	/** FIPA interaction protocol name carried in the ACL :protocol parameter. */
	public String protocol() {
		return switch (this) {
		case COLLECTION_REQUEST, BID, DECLINE, AWARD, BID_REJECTED, ACCEPT, REJECT, CANCEL, COMPLETE ->
			AclMessage.PROTOCOL_COLLECTION;
		case FACILITY_SLOT_REQUEST, FACILITY_SLOT_OFFER, FACILITY_SLOT_ACCEPT, FACILITY_SLOT_CONFIRM,
				FACILITY_SLOT_CANCEL -> AclMessage.PROTOCOL_FACILITY;
		case STATUS_UPDATE, NOT_UNDERSTOOD -> AclMessage.PROTOCOL_STATUS;
		};
	}
}

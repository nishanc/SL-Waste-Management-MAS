package lk.cleanlanka.mas.acl;

import lk.cleanlanka.mas.config.ScenarioConfig.Urgency;
import lk.cleanlanka.mas.model.WasteType;

/**
 * Structured ACL message content (ontology {@code cleanlanka-waste-v1}). Each record is
 * one content expression; it is rendered as JSON in the ACL :content parameter
 * (:language JSON). All quantities are kilograms, times are simulation ticks (minutes).
 */
public sealed interface Content {

	/** Short human-readable summary used by the message feed. */
	String summary();

	// ----- collection protocol -----

	record CollectionRequest(String neighbourhoodId, String node, double recyclableKg, double residualKg,
			Urgency urgency, int windowStart, int windowEnd, int bidDeadline, boolean reallocation,
			String currentTruck) implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "%s needs R %.0f / W %.0f kg, %s, window <= %d, bids by %d%s",
					neighbourhoodId, recyclableKg, residualKg, urgency, windowEnd, bidDeadline,
					reallocation ? " (reallocation, current " + currentTruck + ")" : "");
		}
	}

	record Bid(String truckId, int etaTick, double collectableRecyclableKg, double collectableResidualKg,
			int queuedCommitments, double extraKm, int validUntil) implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "%s ETA %d, can take R %.0f / W %.0f kg, queue %d, %.1f km",
					truckId, etaTick, collectableRecyclableKg, collectableResidualKg, queuedCommitments, extraKm);
		}
	}

	record Decline(String reason, String detail) implements Content {
		public String summary() {
			return reason + (detail == null || detail.isEmpty() ? "" : ": " + detail);
		}
	}

	record Award(String truckId, int bidEta, int acceptBy, double score) implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "award to %s (bid ETA %d, score %.1f), accept by %d", truckId,
					bidEta, score, acceptBy);
		}
	}

	record BidRejected(String reason, String winner) implements Content {
		public String summary() {
			return reason + (winner == null ? "" : " (winner " + winner + ")");
		}
	}

	record Accept(int etaTick, int queuePosition) implements Content {
		public String summary() {
			return "accepted, ETA " + etaTick + ", queue position " + queuePosition;
		}
	}

	record Reject(String reason, String detail) implements Content {
		public String summary() {
			return reason + (detail == null || detail.isEmpty() ? "" : ": " + detail);
		}
	}

	record Cancel(String reason, double collectedRecyclableKg, double collectedResidualKg, String detail)
			implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "%s (collected before cancel R %.0f / W %.0f kg)%s", reason,
					collectedRecyclableKg, collectedResidualKg, detail == null ? "" : " " + detail);
		}
	}

	record Status(String state, int etaTick, String node, String detail) implements Content {
		public String summary() {
			return state + (etaTick >= 0 ? " ETA " + etaTick : "") + (node == null ? "" : " @" + node)
					+ (detail == null || detail.isEmpty() ? "" : " - " + detail);
		}
	}

	record Complete(double collectedRecyclableKg, double collectedResidualKg, double leftRecyclableKg,
			double leftResidualKg, int startTick, int endTick, boolean partial, String reason) implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "collected R %.0f / W %.0f kg (%s), left R %.0f / W %.0f kg",
					collectedRecyclableKg, collectedResidualKg, partial ? "partial: " + reason : "complete",
					leftRecyclableKg, leftResidualKg);
		}
	}

	// ----- facility slot protocol -----

	record SlotRequest(String truckId, WasteType wasteType, double quantityKg, int earliestArrivalTick)
			implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "%s wants to unload %.0f kg %s from tick %d", truckId,
					quantityKg, wasteType, earliestArrivalTick);
		}
	}

	record SlotOffer(String reservationId, String facilityId, WasteType wasteType, double quantityKg, int startTick,
			int endTick, int bay, int expiresAt) implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "%s: bay %d, ticks %d-%d, %.0f kg %s, offer expires %d",
					reservationId, bay, startTick, endTick, quantityKg, wasteType, expiresAt);
		}
	}

	record SlotAccept(String reservationId) implements Content {
		public String summary() {
			return "accept " + reservationId;
		}
	}

	record SlotConfirm(String reservationId, int startTick, int endTick, int bay, double quantityKg)
			implements Content {
		public String summary() {
			return String.format(java.util.Locale.ROOT, "confirmed %s: bay %d, ticks %d-%d, %.0f kg", reservationId,
					bay, startTick, endTick, quantityKg);
		}
	}

	record SlotCancel(String reservationId, String reason, String detail) implements Content {
		public String summary() {
			return reservationId + ": " + reason + (detail == null || detail.isEmpty() ? "" : " - " + detail);
		}
	}

	record NotUnderstood(String originalType, String originalPerformative, String reason) implements Content {
		public String summary() {
			return "not understood " + originalType + "/" + originalPerformative + ": " + reason;
		}
	}
}

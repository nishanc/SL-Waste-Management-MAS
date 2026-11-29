package lk.cleanlanka.mas.ui;

import javafx.scene.paint.Color;

/** Colours used on canvases (kept consistent with cleanlanka.css). */
final class Palette {

	static final Color NAVY = Color.web("#17324d");
	static final Color BLUE = Color.web("#1f5f8b");
	static final Color BLUE_LIGHT = Color.web("#e8f1f8");
	static final Color GREEN = Color.web("#2e7d5b");
	static final Color GREEN_LIGHT = Color.web("#e6f2ec");
	static final Color GREY = Color.web("#5b6770");
	static final Color GREY_LIGHT = Color.web("#c3ccd3");
	static final Color AMBER = Color.web("#b7791f");
	static final Color RED = Color.web("#b23a3a");
	static final Color PURPLE = Color.web("#6a4c93");
	static final Color TEAL = Color.web("#2a8c8c");
	static final Color ROAD = Color.web("#9fb3c4");
	static final Color RECYCLABLE = Color.web("#2e7d5b");
	static final Color RESIDUAL = Color.web("#5b6770");
	static final Color BACKGROUND = Color.web("#fbfdfe");

	private Palette() {
	}

	/** Colour for a truck status (also used for truck nodes in the communication graph). */
	static Color truckStatus(String status) {
		return switch (status == null ? "" : status) {
		case "IDLE" -> GREEN;
		case "MOVING" -> BLUE;
		case "LOADING" -> TEAL;
		case "QUEUED" -> AMBER;
		case "UNLOADING" -> PURPLE;
		case "BROKEN" -> RED;
		case "UNAVAILABLE" -> GREY_LIGHT;
		default -> GREY;
		};
	}

	/** Colour for a neighbourhood request state. */
	static Color requestState(String state) {
		if (state == null || state.isEmpty() || state.startsWith("idle")) {
			return GREEN;
		}
		if (state.startsWith("OPEN") || state.startsWith("WAIT_RETRY")) {
			return AMBER;
		}
		if (state.startsWith("AWARDING")) {
			return Color.web("#c99a3b");
		}
		if (state.startsWith("CONFIRMED")) {
			return BLUE;
		}
		if (state.startsWith("IN_SERVICE")) {
			return TEAL;
		}
		if (state.startsWith("cooldown")) {
			return RED;
		}
		return GREY;
	}

	/** Colour for a message protocol / type in the communication graph. */
	static Color messageType(String type) {
		return switch (type) {
		case "COLLECTION_REQUEST" -> Color.web("#3c7fb5");
		case "BID" -> Color.web("#4f9bd0");
		case "DECLINE", "REJECT", "BID_REJECTED" -> Color.web("#a07b52");
		case "AWARD", "ACCEPT" -> Color.web("#1f5f8b");
		case "CANCEL" -> RED;
		case "COMPLETE" -> GREEN;
		case "STATUS_UPDATE" -> GREY;
		case "NOT_UNDERSTOOD" -> PURPLE;
		default -> Color.web("#3a9a6e"); // facility slot protocol
		};
	}
}

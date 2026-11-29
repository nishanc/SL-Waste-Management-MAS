package lk.cleanlanka.mas.ui;

import java.util.List;
import java.util.function.Consumer;

import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.record.Snapshots.Decision;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Agent inspector: roles and groups, local observations, load/inventory, commitments,
 * recent decisions with the reasons the agent computed, and recently received messages.
 * It shows the agent's own perspective as captured in the immutable snapshot.
 */
final class InspectorPane extends SplitPane {

	private final ListView<String> agents = new ListView<>();
	private final TextArea details = new TextArea();
	private final Label header = new Label("Select an agent");
	private WorldSnapshot snapshot;
	private Consumer<String> onSelect = id -> {
	};
	private boolean updating;

	InspectorPane() {
		agents.setPrefWidth(150);
		agents.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
			if (!updating) {
				render();
				if (b != null) {
					onSelect.accept(b);
				}
			}
		});
		details.setEditable(false);
		details.setWrapText(true);
		details.getStyleClass().add("mono");
		header.getStyleClass().add("section-title");
		BorderPane right = new BorderPane(details);
		right.setTop(header);
		BorderPane.setMargin(header, new Insets(6));
		VBox left = new VBox(new Label("Agents"), agents);
		left.setPadding(new Insets(6));
		left.setSpacing(4);
		getItems().addAll(left, right);
		setDividerPositions(0.18);
	}

	/** Nodes whose text size the zoom gestures change. */
	javafx.scene.Node[] zoomableNodes() {
		return new javafx.scene.Node[] { agents, details, header };
	}

	void setOnSelect(Consumer<String> c) {
		onSelect = c;
	}

	void select(String id) {
		agents.getSelectionModel().select(id);
	}

	String selected() {
		return agents.getSelectionModel().getSelectedItem();
	}

	void show(WorldSnapshot s) {
		snapshot = s;
		if (s == null) {
			agents.getItems().clear();
			details.clear();
			return;
		}
		List<String> ids = s.agents().stream().map(AgentView::id).toList();
		if (!ids.equals(agents.getItems())) {
			String sel = selected();
			updating = true;
			agents.getItems().setAll(ids);
			if (sel != null) {
				agents.getSelectionModel().select(sel);
			}
			updating = false;
		}
		render();
	}

	private void render() {
		String id = selected();
		if (snapshot == null || id == null) {
			header.setText("Select an agent (or click it on the map)");
			details.clear();
			return;
		}
		AgentView v = snapshot.agent(id);
		if (v == null) {
			details.setText("No data for " + id);
			return;
		}
		header.setText(v.id() + " - " + v.kind() + "   [tick " + snapshot.tick() + "]");
		StringBuilder sb = new StringBuilder();
		sb.append("STATE        ").append(v.state()).append('\n');
		sb.append("ROLES        ").append(String.join(", ", v.roles().stream()
				.map(r -> "CleanLanka/" + r).toList())).append('\n');
		sb.append("LOAD/STOCK   ").append(v.inventory()).append("\n\n");
		sb.append("LOCAL OBSERVATIONS\n");
		v.observations().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
				.forEach(e -> sb.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n'));
		sb.append("\nCOMMITMENTS / REQUESTS / RESERVATIONS\n");
		if (v.commitments().isEmpty()) {
			sb.append("  (none)\n");
		}
		v.commitments().forEach(c -> sb.append("  - ").append(c).append('\n'));
		sb.append("\nRECENT DECISIONS (newest first) - with computed reasons\n");
		if (v.decisions().isEmpty()) {
			sb.append("  (none yet)\n");
		}
		for (Decision d : v.decisions()) {
			sb.append("  t").append(d.tick()).append("  ").append(d.action()).append("\n        because ")
					.append(d.reason()).append('\n');
		}
		sb.append("\nRECEIVED MESSAGES (newest first)\n");
		if (v.receivedMessages().isEmpty()) {
			sb.append("  (none)\n");
		}
		v.receivedMessages().forEach(m -> sb.append("  ").append(m).append('\n'));
		double scroll = details.getScrollTop();
		details.setText(sb.toString());
		details.setScrollTop(scroll);
	}
}

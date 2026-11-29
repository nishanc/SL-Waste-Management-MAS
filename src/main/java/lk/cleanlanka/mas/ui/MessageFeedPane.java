package lk.cleanlanka.mas.ui;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import lk.cleanlanka.mas.config.Json;
import lk.cleanlanka.mas.record.MessageRecord;

/**
 * Message feed: every send, MaDKit delivery (receipt) and handling outcome, with filters by
 * conversation/request, type, status and agent. Selecting a row shows the FIPA ACL string
 * of the original message and its structured JSON content. The list is bounded.
 */
final class MessageFeedPane extends BorderPane {

	static final int MAX_ROWS = 6000;
	private static final String ALL = "(all)";

	private final ObservableList<MessageRecord> rows = FXCollections.observableArrayList();
	private final FilteredList<MessageRecord> filtered = new FilteredList<>(rows, m -> true);
	private final TableView<MessageRecord> table = new TableView<>(filtered);
	private final TextField conversation = new TextField();
	private final ComboBox<String> type = new ComboBox<>();
	private final ComboBox<String> status = new ComboBox<>();
	private final ComboBox<String> agent = new ComboBox<>();
	private final CheckBox sentOnly = new CheckBox("sends only");
	private final CheckBox follow = new CheckBox("follow newest");
	private final TextArea details = new TextArea();
	private final Label count = new Label();
	private final Map<String, String> fipaById = new LinkedHashMap<>() {
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, String> e) {
			return size() > MAX_ROWS;
		}
	};

	MessageFeedPane() {
		conversation.setPromptText("conversation / request id (e.g. N1-R002)");
		conversation.setPrefColumnCount(18);
		type.getItems().add(ALL);
		type.setValue(ALL);
		status.getItems().addAll(ALL, "SENT", "SEND_FAILED", "RECEIVED", "PROCESSED", "STALE", "EXPIRED",
				"NOT_UNDERSTOOD");
		status.setValue(ALL);
		agent.getItems().add(ALL);
		agent.setValue(ALL);
		follow.setSelected(true);
		conversation.textProperty().addListener(o -> refilter());
		type.valueProperty().addListener(o -> refilter());
		status.valueProperty().addListener(o -> refilter());
		agent.valueProperty().addListener(o -> refilter());
		sentOnly.selectedProperty().addListener(o -> refilter());
		Label zoomHint = new Label("Zoom text: pinch, Ctrl+scroll or Ctrl+= / Ctrl+- / Ctrl+0");
		zoomHint.getStyleClass().add("zoom-hint");
		javafx.scene.layout.FlowPane filters = new javafx.scene.layout.FlowPane(8, 4,
				new HBox(4, new Label("Conversation:"), conversation), new HBox(4, new Label("Type:"), type),
				new HBox(4, new Label("Status:"), status), new HBox(4, new Label("Agent:"), agent), sentOnly, follow,
				count, zoomHint);
		filters.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
		filters.getChildren().forEach(n -> {
			if (n instanceof HBox h) {
				h.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
				h.setMinWidth(Region.USE_PREF_SIZE);
			}
		});
		filters.setPadding(new Insets(6));
		filters.getStyleClass().add("controls");
		setTop(filters);

		table.getColumns().add(col("Tick", 50, m -> String.valueOf(m.tick())));
		table.getColumns().add(col("Phase", 95, MessageRecord::phase));
		table.getColumns().add(col("Event", 110, m -> m.status().name()));
		table.getColumns().add(col("Sender", 75, MessageRecord::sender));
		table.getColumns().add(col("Receiver(s)", 120, m -> switch (m.status()) {
		case SENT, SEND_FAILED -> String.join(", ", m.receivers());
		default -> m.agent();
		}));
		table.getColumns().add(col("Performative", 110, MessageRecord::performative));
		table.getColumns().add(col("Type", 160, MessageRecord::type));
		table.getColumns().add(col("Conversation", 105, MessageRecord::conversationId));
		table.getColumns().add(col("Rev/Ver", 60, m -> m.revision() + "/" + m.assignmentVersion()));
		TableColumn<MessageRecord, String> summary = col("Summary / note", 420,
				m -> m.summary() + (m.note() == null ? "" : "  [" + m.note() + "]"));
		table.getColumns().add(summary);
		table.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(MessageRecord item, boolean empty) {
				super.updateItem(item, empty);
				getStyleClass().removeIf(s -> s.startsWith("st-"));
				if (!empty && item != null) {
					getStyleClass().add("st-" + item.status().name());
				}
			}
		});
		table.getSelectionModel().selectedItemProperty().addListener((o, a, m) -> showDetails(m));
		details.setEditable(false);
		details.getStyleClass().add("mono");
		details.setWrapText(true);
		details.setPromptText("Select a message to see its FIPA-ACL form and structured payload");
		SplitPane split = new SplitPane(table, details);
		split.setOrientation(Orientation.VERTICAL);
		split.setDividerPositions(0.68);
		setCenter(split);
	}

	private static TableColumn<MessageRecord, String> col(String name, double width,
			java.util.function.Function<MessageRecord, String> f) {
		TableColumn<MessageRecord, String> c = new TableColumn<>(name);
		c.setPrefWidth(width);
		c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
		c.setSortable(false);
		return c;
	}

	private void refilter() {
		String conv = conversation.getText() == null ? "" : conversation.getText().trim();
		String t = type.getValue();
		String s = status.getValue();
		String a = agent.getValue();
		boolean sends = sentOnly.isSelected();
		filtered.setPredicate(m -> (conv.isEmpty() || (m.conversationId() != null && m.conversationId().contains(conv))
				|| (m.requestId() != null && m.requestId().contains(conv)))
				&& (t == null || ALL.equals(t) || t.equals(m.type()))
				&& (s == null || ALL.equals(s) || s.equals(m.status().name()))
				&& (a == null || ALL.equals(a) || a.equals(m.sender()) || a.equals(m.agent())
						|| m.receivers().contains(a))
				&& (!sends || m.status() == MessageRecord.Status.SENT
						|| m.status() == MessageRecord.Status.SEND_FAILED));
		updateCount();
	}

	private void updateCount() {
		count.setText(filtered.size() + " / " + rows.size() + " records");
	}

	private void showDetails(MessageRecord m) {
		if (m == null) {
			details.clear();
			return;
		}
		StringBuilder sb = new StringBuilder();
		sb.append(m.status()).append(" at tick ").append(m.tick()).append(" (").append(m.phase()).append(")");
		if (m.agent() != null) {
			sb.append(" by ").append(m.agent());
		}
		if (m.madkitCode() != null) {
			sb.append(", MaDKit return code ").append(m.madkitCode());
		}
		if (m.note() != null) {
			sb.append("\nNote: ").append(m.note());
		}
		sb.append("\n\nSummary: ").append(m.summary()).append("\n\n");
		String fipa = m.fipa() != null ? m.fipa() : fipaById.get(m.messageId());
		if (fipa != null) {
			sb.append("FIPA-ACL message (sent at tick ").append(m.sentTick()).append("):\n").append(fipa)
					.append("\n\n");
		}
		sb.append("Structured content (JSON):\n");
		try {
			Object tree = Json.mapper().readTree(m.content());
			sb.append(Json.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(tree));
		} catch (Exception e) {
			sb.append(m.content());
		}
		details.setText(sb.toString());
	}

	/** Nodes whose text size the zoom gestures change (not the filter bar). */
	javafx.scene.Node[] zoomableNodes() {
		return new javafx.scene.Node[] { table, details };
	}

	/** Current font style of the zoomable content (for the GUI self-test). */
	String contentStyle() {
		return table.getStyle();
	}

	int recordCount() {
		return rows.size();
	}

	void selectRow(int index) {
		follow.setSelected(false);
		table.getSelectionModel().select(index);
		table.scrollTo(Math.max(0, index - 3));
	}

	void clear() {
		rows.clear();
		fipaById.clear();
		details.clear();
		type.getItems().setAll(ALL);
		type.setValue(ALL);
		agent.getItems().setAll(ALL);
		agent.setValue(ALL);
		updateCount();
	}

	void setAgents(Collection<String> ids) {
		String v = agent.getValue();
		agent.getItems().setAll(ALL);
		agent.getItems().addAll(new TreeSet<>(ids));
		agent.setValue(v == null ? ALL : v);
	}

	void add(List<MessageRecord> list) {
		if (list.isEmpty()) {
			return;
		}
		for (MessageRecord m : list) {
			if (m.fipa() != null) {
				fipaById.put(m.messageId(), m.fipa());
			}
			if (!type.getItems().contains(m.type())) {
				type.getItems().add(m.type());
			}
		}
		rows.addAll(list);
		if (rows.size() > MAX_ROWS) {
			rows.remove(0, rows.size() - MAX_ROWS);
		}
		updateCount();
		if (follow.isSelected() && !filtered.isEmpty()) {
			table.scrollTo(filtered.size() - 1);
		}
	}

	void setAll(List<MessageRecord> list) {
		rows.clear();
		fipaById.clear();
		List<MessageRecord> tail = list.size() > MAX_ROWS ? list.subList(list.size() - MAX_ROWS, list.size()) : list;
		add(tail);
	}
}

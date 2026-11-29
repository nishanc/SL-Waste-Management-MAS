package lk.cleanlanka.mas.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.Snapshots.AgentView;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Agent communication graph. Nodes are the agents (coloured by their current state);
 * directed arrows are drawn only from recorded SENT messages (MaDKit send calls that
 * returned SUCCESS). Messages of the newest tick are highlighted; older ones (within the
 * chosen window) fade. Send failures are drawn dashed red.
 */
final class CommGraphView extends Pane {

	private final Canvas canvas = new Canvas();
	private final Map<String, double[]> layout = new LinkedHashMap<>();
	private List<MessageRecord> messages = List.of();
	private WorldSnapshot snapshot;
	private int currentTick;
	private int windowTicks = 5;
	private Set<String> enabledTypes = new HashSet<>();
	private boolean allTypes = true;
	private String agentFilter;

	CommGraphView() {
		getChildren().add(canvas);
		canvas.widthProperty().bind(widthProperty());
		canvas.heightProperty().bind(heightProperty());
		canvas.widthProperty().addListener(o -> draw());
		canvas.heightProperty().addListener(o -> draw());
		setMinSize(260, 220);
		viewport = new Zoom.Viewport(canvas, this::draw);
	}

	private final Zoom.Viewport viewport;

	void setWindowTicks(int w) {
		windowTicks = Math.max(1, w);
		draw();
	}

	void setTypeFilter(Set<String> types, boolean all) {
		enabledTypes = new HashSet<>(types);
		allTypes = all;
		draw();
	}

	void setAgentFilter(String agent) {
		agentFilter = agent;
		draw();
	}

	void update(List<MessageRecord> recentSent, WorldSnapshot s, int tick) {
		messages = recentSent;
		snapshot = s;
		currentTick = tick;
		draw();
	}

	private void computeLayout(double w, double h) {
		layout.clear();
		if (snapshot == null) {
			return;
		}
		List<String> ns = snapshot.neighbourhoods().stream().map(n -> n.id()).toList();
		List<String> ts = snapshot.trucks().stream().map(TruckSnap::id).toList();
		List<String> fs = snapshot.facilities().stream().map(f -> f.id()).toList();
		column(ns, w * 0.14, h * 0.82);
		column(ts, w * 0.5, h * 0.70);
		column(fs, w * 0.86, h * 0.60);
		layout.put("RECORDER", new double[] { w * 0.40, h * 0.90 });
		layout.put("VIEWER", new double[] { w * 0.60, h * 0.90 });
	}

	private void column(List<String> ids, double x, double span) {
		double top = 40;
		for (int i = 0; i < ids.size(); i++) {
			double y = top + (ids.size() == 1 ? span / 2 : span * i / (ids.size() - 1));
			layout.put(ids.get(i), new double[] { x, y });
		}
	}

	private boolean visible(MessageRecord m) {
		if (!allTypes && !enabledTypes.contains(m.type())) {
			return false;
		}
		if (agentFilter != null && !agentFilter.equals(m.sender()) && !m.receivers().contains(agentFilter)) {
			return false;
		}
		return currentTick - m.tick() < windowTicks;
	}

	private void draw() {
		GraphicsContext g = canvas.getGraphicsContext2D();
		double w = canvas.getWidth();
		double h = canvas.getHeight();
		g.setFill(Palette.BACKGROUND);
		g.fillRect(0, 0, w, h);
		computeLayout(w, h);
		viewport.apply(g);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
		g.setFill(Palette.GREY);
		g.setTextAlign(TextAlignment.CENTER);
		g.fillText("Neighbourhoods (requester)", w * 0.14, 18);
		g.fillText("Trucks (collector, transporter)", w * 0.5, 18);
		g.fillText("Facilities", w * 0.86, 18);
		if (snapshot == null) {
			g.restore();
			return;
		}
		// edges: aggregate count per (sender, receiver, type) for readability
		Map<String, Integer> counts = new LinkedHashMap<>();
		List<MessageRecord> shown = new ArrayList<>();
		for (MessageRecord m : messages) {
			if (!visible(m)) {
				continue;
			}
			shown.add(m);
		}
		for (MessageRecord m : shown) {
			for (String r : m.receivers()) {
				double[] a = layout.get(m.sender());
				double[] b = layout.get(r);
				if (a == null || b == null) {
					continue;
				}
				String key = m.sender() + ">" + r;
				int k = counts.merge(key, 1, Integer::sum);
				boolean fresh = m.tick() >= currentTick;
				double age = Math.max(0, currentTick - m.tick());
				double alpha = fresh ? 0.95 : Math.max(0.12, 0.6 - age * 0.12);
				Color c = m.status() == Status.SEND_FAILED ? Palette.RED : Palette.messageType(m.type());
				arrow(g, a, b, c.deriveColor(0, 1, 1, alpha), fresh ? 2.6 : 1.3, (k - 1) * 5,
						m.status() == Status.SEND_FAILED);
			}
		}
		// nodes
		for (Map.Entry<String, double[]> e : layout.entrySet()) {
			drawNode(g, e.getKey(), e.getValue());
		}
		g.restore();
		g.setTextAlign(TextAlignment.LEFT);
		g.setFont(Font.font("Segoe UI", 10));
		g.setFill(Palette.GREY);
		g.fillText("arrows: " + shown.size() + " message(s) in the last " + windowTicks + " tick(s); bold = tick "
				+ currentTick + "   |   zoom: pinch / Ctrl+scroll, pan: scroll or drag, reset: double-click", 8,
				h - 8);
	}

	private void drawNode(GraphicsContext g, String id, double[] p) {
		Color c = Palette.GREY;
		String sub = "";
		TruckSnap t = snapshot.trucks().stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
		AgentView v = snapshot.agent(id);
		if (t != null) {
			c = Palette.truckStatus(t.status());
			sub = t.status();
		} else if (id.startsWith("N") && v != null) {
			c = Palette.requestState(v.state());
			sub = v.state().length() > 22 ? v.state().substring(0, 22) : v.state();
		} else if (v != null) {
			c = id.equals("RF") ? Palette.GREEN : id.equals("WF") ? Palette.GREY : Palette.NAVY;
			sub = v.state();
		} else {
			c = Palette.NAVY;
		}
		boolean dim = agentFilter != null && !agentFilter.equals(id);
		Color fill = dim ? c.deriveColor(0, 0.4, 1.3, 0.5) : c;
		g.setFill(fill);
		g.fillOval(p[0] - 17, p[1] - 17, 34, 34);
		g.setFill(Color.WHITE);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, id.length() > 3 ? 8 : 11));
		g.setTextAlign(TextAlignment.CENTER);
		g.setTextBaseline(VPos.CENTER);
		g.fillText(id.length() > 4 ? id.substring(0, 3) : id, p[0], p[1]);
		g.setTextBaseline(VPos.BASELINE);
		g.setFill(Palette.NAVY);
		g.setFont(Font.font("Segoe UI", 9.5));
		g.fillText(id.length() > 4 ? id : sub, p[0], p[1] + 29);
	}

	private void arrow(GraphicsContext g, double[] a, double[] b, Color c, double width, double offset,
			boolean dashed) {
		double dx = b[0] - a[0];
		double dy = b[1] - a[1];
		double len = Math.hypot(dx, dy);
		if (len < 1) {
			return;
		}
		double ux = dx / len;
		double uy = dy / len;
		double nx = -uy * (6 + offset);
		double ny = ux * (6 + offset);
		double x1 = a[0] + ux * 19 + nx;
		double y1 = a[1] + uy * 19 + ny;
		double x2 = b[0] - ux * 21 + nx;
		double y2 = b[1] - uy * 21 + ny;
		g.setStroke(c);
		g.setLineWidth(width);
		if (dashed) {
			g.setLineDashes(5, 4);
		}
		g.strokeLine(x1, y1, x2, y2);
		g.setLineDashes((double[]) null);
		double hx = x2 - ux * 9;
		double hy = y2 - uy * 9;
		g.setFill(c);
		g.fillPolygon(new double[] { x2, hx - uy * 4.5, hx + uy * 4.5 },
				new double[] { y2, hy + ux * 4.5, hy - ux * 4.5 }, 3);
	}
}

package lk.cleanlanka.mas.ui;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.NodeConfig;
import lk.cleanlanka.mas.config.ScenarioConfig.RoadConfig;
import lk.cleanlanka.mas.record.Snapshots.FacilitySnap;
import lk.cleanlanka.mas.record.Snapshots.NeighbourhoodSnap;
import lk.cleanlanka.mas.record.Snapshots.TruckSnap;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;

/**
 * Simulation map: roads, labelled locations, waste fill indicators, facility bays and
 * queues, truck positions, remaining routes, broken-truck markers and a legend. Truck
 * movement between two snapshots is interpolated for display only.
 */
final class MapView extends Pane {

	private final Canvas canvas = new Canvas();
	private ScenarioConfig config;
	private WorldSnapshot snapshot;
	private final Map<String, double[]> prevPos = new HashMap<>();
	private final Map<String, double[]> targetPos = new HashMap<>();
	private long transitionStart;
	private long transitionNanos = 150_000_000L;
	private Consumer<String> onSelect = id -> {
	};
	private String selected;

	MapView() {
		getChildren().add(canvas);
		canvas.widthProperty().bind(widthProperty());
		canvas.heightProperty().bind(heightProperty());
		canvas.widthProperty().addListener(o -> draw(System.nanoTime()));
		canvas.heightProperty().addListener(o -> draw(System.nanoTime()));
		setMinSize(300, 250);
		viewport = new Zoom.Viewport(canvas, () -> draw(System.nanoTime()));
		canvas.setOnMouseClicked(e -> {
			if (viewport.wasDrag() || e.getClickCount() > 1) {
				return;
			}
			String hit = hitTest(viewport.toWorldX(e.getX()), viewport.toWorldY(e.getY()));
			if (hit != null) {
				onSelect.accept(hit);
			}
		});
	}

	private final Zoom.Viewport viewport;

	Canvas canvas() {
		return canvas;
	}

	void setOnSelect(Consumer<String> c) {
		onSelect = c;
	}

	void setSelected(String id) {
		selected = id;
	}

	void setConfig(ScenarioConfig cfg) {
		config = cfg;
		snapshot = null;
		prevPos.clear();
		targetPos.clear();
		draw(System.nanoTime());
	}

	/** Presentation-only animation length; it never influences the simulation. */
	void setTransitionMillis(long ms) {
		transitionNanos = Math.max(0, ms) * 1_000_000L;
	}

	void show(WorldSnapshot s, boolean animate) {
		long now = System.nanoTime();
		if (s != null) {
			for (TruckSnap t : s.trucks()) {
				double[] cur = currentPos(t.id(), now);
				prevPos.put(t.id(), animate && cur != null ? cur : new double[] { t.x(), t.y() });
				targetPos.put(t.id(), new double[] { t.x(), t.y() });
			}
		}
		snapshot = s;
		transitionStart = now;
		draw(now);
	}

	private double[] currentPos(String id, long now) {
		double[] a = prevPos.get(id);
		double[] b = targetPos.get(id);
		if (a == null || b == null) {
			return b;
		}
		double f = transitionNanos <= 0 ? 1 : Math.min(1, (now - transitionStart) / (double) transitionNanos);
		return new double[] { a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f };
	}

	/** Called every animation pulse; redraws only while a transition is in progress. */
	void animate(long now) {
		if (snapshot != null && now - transitionStart <= transitionNanos + 20_000_000L) {
			draw(now);
		}
	}

	// ------------------------------------------------------------------ geometry

	private double margin() {
		return 46;
	}

	private double sx(double x) {
		return margin() + x / 100.0 * Math.max(10, canvas.getWidth() - 2 * margin() - 150);
	}

	private double sy(double y) {
		return margin() + y / 100.0 * Math.max(10, canvas.getHeight() - 2 * margin());
	}

	private NodeConfig node(String id) {
		return config.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElse(null);
	}

	private String hitTest(double x, double y) {
		if (snapshot == null) {
			return null;
		}
		int i = 0;
		for (TruckSnap t : snapshot.trucks()) {
			double[] p = currentPos(t.id(), System.nanoTime());
			if (p != null && Math.hypot(sx(p[0]) - 34 + i * 34 - x, sy(p[1]) - 36 - y) < 16) {
				return t.id();
			}
			i++;
		}
		for (NeighbourhoodSnap n : snapshot.neighbourhoods()) {
			if (Math.hypot(sx(n.x()) - x, sy(n.y()) - y) < 22) {
				return n.id();
			}
		}
		for (FacilitySnap f : snapshot.facilities()) {
			if (Math.abs(sx(f.x()) - x) < 24 && Math.abs(sy(f.y()) - y) < 24) {
				return f.id();
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ drawing

	private void draw(long now) {
		GraphicsContext g = canvas.getGraphicsContext2D();
		double w = canvas.getWidth();
		double h = canvas.getHeight();
		g.setFill(Palette.BACKGROUND);
		g.fillRect(0, 0, w, h);
		if (config == null) {
			g.setFill(Palette.GREY);
			g.fillText("No scenario loaded", 20, 30);
			return;
		}
		viewport.apply(g);
		drawRoads(g);
		drawNodes(g);
		if (snapshot != null) {
			drawRoutes(g, now);
			for (FacilitySnap f : snapshot.facilities()) {
				drawFacility(g, f);
			}
			for (NeighbourhoodSnap n : snapshot.neighbourhoods()) {
				drawNeighbourhood(g, n);
			}
			int i = 0;
			for (TruckSnap t : snapshot.trucks()) {
				drawTruck(g, t, now, i++);
			}
		}
		g.restore();
		drawLegend(g, w - 150, 12);
		g.setTextAlign(TextAlignment.LEFT);
		g.setFont(Font.font("Segoe UI", 10));
		g.setFill(Palette.GREY);
		g.fillText("Zoom: pinch or Ctrl+scroll  |  Pan: two-finger scroll or drag  |  Reset: double-click"
				+ (viewport.isDefault() ? "" : "  (zoomed)"), 8, h - 8);
	}

	private void drawRoads(GraphicsContext g) {
		g.setLineCap(StrokeLineCap.ROUND);
		g.setFont(Font.font("Segoe UI", 9.5));
		for (RoadConfig r : config.roads()) {
			NodeConfig a = node(r.from());
			NodeConfig b = node(r.to());
			g.setStroke(Palette.ROAD);
			g.setLineWidth(6);
			g.strokeLine(sx(a.x()), sy(a.y()), sx(b.x()), sy(b.y()));
			g.setStroke(Color.WHITE);
			g.setLineWidth(1);
			g.setLineDashes(6, 6);
			g.strokeLine(sx(a.x()), sy(a.y()), sx(b.x()), sy(b.y()));
			g.setLineDashes((double[]) null);
			g.setFill(Palette.GREY);
			g.setTextAlign(TextAlignment.CENTER);
			g.fillText(String.format(Locale.ROOT, "%.1f km", r.km()), (sx(a.x()) + sx(b.x())) / 2 + 6,
					(sy(a.y()) + sy(b.y())) / 2 - 5);
		}
	}

	private void drawNodes(GraphicsContext g) {
		g.setTextAlign(TextAlignment.CENTER);
		for (NodeConfig n : config.nodes()) {
			double x = sx(n.x());
			double y = sy(n.y());
			switch (n.kind()) {
			case "JUNCTION" -> {
				g.setFill(Palette.GREY);
				g.fillOval(x - 4, y - 4, 8, 8);
				g.setFont(Font.font("Segoe UI", 9.5));
				g.fillText(n.id(), x, y + 15);
			}
			case "DEPOT" -> {
				g.setFill(Palette.NAVY);
				g.fillRect(x - 13, y - 9, 26, 18);
				g.fillPolygon(new double[] { x - 16, x, x + 16 }, new double[] { y - 9, y - 21, y - 9 }, 3);
				g.setFill(Color.WHITE);
				g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 9));
				g.fillText("DEPOT", x, y + 4);
				g.setFill(Palette.NAVY);
				g.setFont(Font.font("Segoe UI", 10));
				g.fillText(n.label(), x, y + 24);
			}
			case "NEIGHBOURHOOD" -> {
				if (snapshot == null) {
					g.setFill(Color.WHITE);
					g.fillOval(x - 20, y - 20, 40, 40);
					g.setStroke(Palette.GREEN);
					g.setLineWidth(3);
					g.strokeOval(x - 20, y - 20, 40, 40);
					g.setFill(Palette.NAVY);
					g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
					g.fillText(n.id(), x, y + 4);
					g.setFont(Font.font("Segoe UI", 10));
					g.fillText(n.label(), x, y + 34);
				}
			}
			case "FACILITY" -> {
				if (snapshot == null) {
					g.setFill(Palette.GREEN_LIGHT);
					g.fillRoundRect(x - 24, y - 20, 48, 40, 8, 8);
					g.setStroke(Palette.GREEN);
					g.setLineWidth(2);
					g.strokeRoundRect(x - 24, y - 20, 48, 40, 8, 8);
					g.setFill(Palette.NAVY);
					g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
					g.fillText(n.id(), x, y + 4);
					g.setFont(Font.font("Segoe UI", 10));
					g.fillText(n.label(), x, y + 33);
				}
			}
			default -> {
			}
			}
		}
	}

	private void drawNeighbourhood(GraphicsContext g, NeighbourhoodSnap n) {
		double x = sx(n.x());
		double y = sy(n.y());
		Color ring = Palette.requestState(n.requestState());
		g.setFill(Color.WHITE);
		g.fillOval(x - 20, y - 20, 40, 40);
		g.setLineWidth(n.id().equals(selected) ? 4 : 3);
		g.setStroke(n.overflowKg() > 0 ? Palette.RED : ring);
		g.strokeOval(x - 20, y - 20, 40, 40);
		if ("URGENT".equals(n.urgency())) {
			g.setStroke(Palette.RED);
			g.setLineDashes(4, 3);
			g.strokeOval(x - 25, y - 25, 50, 50);
			g.setLineDashes((double[]) null);
		}
		g.setFill(Palette.NAVY);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
		g.setTextAlign(TextAlignment.CENTER);
		g.setTextBaseline(VPos.CENTER);
		g.fillText(n.id(), x, y);
		g.setTextBaseline(VPos.BASELINE);
		// fill indicator: stacked bar recyclable + residual vs storage capacity
		double bw = 54;
		double bh = 8;
		double bx = x - bw / 2;
		double by = y + 25;
		double cap = n.capacityKg();
		double r = Math.min(1, n.recyclableKg() / cap);
		double s = Math.min(1 - r, n.residualKg() / cap);
		g.setFill(Color.web("#eef2f5"));
		g.fillRect(bx, by, bw, bh);
		g.setFill(Palette.RECYCLABLE);
		g.fillRect(bx, by, bw * r, bh);
		g.setFill(Palette.RESIDUAL);
		g.fillRect(bx + bw * r, by, bw * s, bh);
		g.setStroke(n.overflowKg() > 0 ? Palette.RED : Palette.GREY_LIGHT);
		g.setLineWidth(1);
		g.strokeRect(bx, by, bw, bh);
		g.setFont(Font.font("Segoe UI", 10));
		g.setFill(Palette.NAVY);
		double pct = 100 * (n.recyclableKg() + n.residualKg()) / cap;
		g.fillText(String.format(Locale.ROOT, "%s  %.0f%%%s", n.name(), pct,
				n.overflowKg() > 0 ? String.format(Locale.ROOT, " (+%.0f kg overflow)", n.overflowKg()) : ""), x,
				by + 20);
		if (n.requestState() != null && !n.requestState().isEmpty()) {
			g.setFill(Palette.GREY);
			g.setFont(Font.font("Segoe UI", 9.5));
			g.fillText(n.requestState(), x, y - 25);
		}
	}

	private void drawFacility(GraphicsContext g, FacilitySnap f) {
		double x = sx(f.x());
		double y = sy(f.y());
		boolean recycler = f.accepts().contains("RECYCLABLE");
		g.setFill(recycler ? Palette.GREEN_LIGHT : Color.web("#eceff1"));
		g.fillRoundRect(x - 24, y - 20, 48, 40, 8, 8);
		g.setStroke(f.id().equals(selected) ? Palette.BLUE : recycler ? Palette.GREEN : Palette.GREY);
		g.setLineWidth(f.baysAvailable() < f.baysConfigured() ? 3.5 : 2);
		if (f.baysAvailable() < f.baysConfigured()) {
			g.setStroke(Palette.AMBER);
		}
		g.strokeRoundRect(x - 24, y - 20, 48, 40, 8, 8);
		g.setTextAlign(TextAlignment.CENTER);
		g.setFill(Palette.NAVY);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
		g.fillText(f.id(), x, y - 3);
		g.setFont(Font.font("Segoe UI", 9.5));
		g.fillText("bays " + f.unloading().size() + "/" + f.baysAvailable()
				+ (f.baysAvailable() < f.baysConfigured() ? " (of " + f.baysConfigured() + ")" : ""), x, y + 11);
		g.setFill(Palette.NAVY);
		g.fillText(f.name(), x, y + 33);
		g.setFill(Palette.GREY);
		g.fillText(String.format(Locale.ROOT, "received %.0f / %.0f kg", f.receivedKg(), f.capacityKg()), x, y + 45);
		// queue
		g.setTextAlign(TextAlignment.LEFT);
		g.setFill(f.queue().isEmpty() ? Palette.GREY : Palette.AMBER);
		g.fillText("queue: " + (f.queue().isEmpty() ? "-" : String.join(", ", f.queue())), x - 24, y - 26);
		for (int i = 0; i < f.queue().size(); i++) {
			g.setFill(Palette.AMBER);
			g.fillRect(x - 24 - 12 * (i + 1), y - 6, 9, 12);
		}
	}

	private void drawRoutes(GraphicsContext g, long now) {
		for (TruckSnap t : snapshot.trucks()) {
			if (t.path().isEmpty()) {
				continue;
			}
			double[] p = currentPos(t.id(), now);
			if (p == null) {
				continue;
			}
			g.setStroke(Palette.truckStatus(t.status()).deriveColor(0, 1, 1, 0.65));
			g.setLineWidth(2.5);
			g.setLineDashes(7, 5);
			double px = sx(p[0]);
			double py = sy(p[1]);
			for (String nid : t.path()) {
				NodeConfig n = node(nid);
				g.strokeLine(px, py, sx(n.x()), sy(n.y()));
				px = sx(n.x());
				py = sy(n.y());
			}
			g.setLineDashes((double[]) null);
			g.setFill(Palette.truckStatus(t.status()));
			g.fillOval(px - 4, py - 4, 8, 8);
		}
	}

	private void drawTruck(GraphicsContext g, TruckSnap t, long now, int index) {
		double[] p = currentPos(t.id(), now);
		if (p == null) {
			return;
		}
		// badge drawn beside the exact position (marked with a dot) so locations stay readable
		double px = sx(p[0]);
		double py = sy(p[1]);
		double ox = -34 + index * 34;
		double oy = -36;
		double x = px + ox;
		double y = py + oy;
		Color c = Palette.truckStatus(t.status());
		g.setStroke(c);
		g.setLineWidth(1.5);
		g.strokeLine(px, py, x, y + 8);
		g.setFill(c);
		g.fillOval(px - 4, py - 4, 8, 8);
		g.setFill(c);
		g.fillRoundRect(x - 13, y - 8, 26, 16, 5, 5);
		if (t.id().equals(selected)) {
			g.setStroke(Palette.NAVY);
			g.setLineWidth(2.5);
			g.strokeRoundRect(x - 15, y - 10, 30, 20, 6, 6);
		}
		g.setFill(Color.WHITE);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 10));
		g.setTextAlign(TextAlignment.CENTER);
		g.setTextBaseline(VPos.CENTER);
		g.fillText(t.id(), x, y);
		g.setTextBaseline(VPos.BASELINE);
		// load bars
		double fr = t.recyclableKg() / t.recyclableCapacityKg();
		double fs = t.residualKg() / t.residualCapacityKg();
		g.setFill(Color.web("#eef2f5"));
		g.fillRect(x - 13, y + 9, 26, 3);
		g.fillRect(x - 13, y + 13, 26, 3);
		g.setFill(Palette.RECYCLABLE);
		g.fillRect(x - 13, y + 9, 26 * Math.min(1, fr), 3);
		g.setFill(Palette.RESIDUAL);
		g.fillRect(x - 13, y + 13, 26 * Math.min(1, fs), 3);
		if ("BROKEN".equals(t.status())) {
			g.setStroke(Palette.RED);
			g.setLineWidth(3);
			g.strokeLine(x - 16, y - 12, x + 16, y + 12);
			g.strokeLine(x - 16, y + 12, x + 16, y - 12);
			g.setFill(Palette.RED);
			g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 9.5));
			g.fillText("BROKEN until t" + t.brokenUntil(), x, y - 14);
		}
	}

	private void drawLegend(GraphicsContext g, double x, double y) {
		g.setFill(Color.web("#ffffffee"));
		g.fillRoundRect(x, y, 140, 236, 8, 8);
		g.setStroke(Palette.GREY_LIGHT);
		g.setLineWidth(1);
		g.strokeRoundRect(x, y, 140, 236, 8, 8);
		g.setTextAlign(TextAlignment.LEFT);
		g.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
		g.setFill(Palette.NAVY);
		g.fillText("Legend", x + 8, y + 16);
		g.setFont(Font.font("Segoe UI", 10));
		double ly = y + 32;
		for (String s : List.of("IDLE", "MOVING", "LOADING", "QUEUED", "UNLOADING", "BROKEN")) {
			g.setFill(Palette.truckStatus(s));
			g.fillRoundRect(x + 8, ly - 8, 16, 10, 3, 3);
			g.setFill(Palette.NAVY);
			g.fillText("truck " + s.toLowerCase(Locale.ROOT), x + 30, ly);
			ly += 15;
		}
		ly += 2;
		g.setFill(Palette.RECYCLABLE);
		g.fillRect(x + 8, ly - 7, 16, 6);
		g.setFill(Palette.NAVY);
		g.fillText("recyclable fill", x + 30, ly);
		ly += 14;
		g.setFill(Palette.RESIDUAL);
		g.fillRect(x + 8, ly - 7, 16, 6);
		g.setFill(Palette.NAVY);
		g.fillText("residual fill", x + 30, ly);
		ly += 16;
		String[][] rings = { { "no request", "idle" }, { "tendering", "OPEN" }, { "assigned", "CONFIRMED" },
				{ "being served", "IN_SERVICE" } };
		for (String[] r : rings) {
			g.setStroke(Palette.requestState(r[1]));
			g.setLineWidth(2.5);
			g.strokeOval(x + 10, ly - 9, 11, 11);
			g.setFill(Palette.NAVY);
			g.fillText(r[0], x + 30, ly);
			ly += 15;
		}
		g.setStroke(Palette.RED);
		g.strokeOval(x + 10, ly - 9, 11, 11);
		g.setFill(Palette.NAVY);
		g.fillText("overflow / urgent", x + 30, ly);
		ly += 15;
		g.setStroke(Palette.BLUE);
		g.setLineDashes(5, 4);
		g.strokeLine(x + 8, ly - 4, x + 24, ly - 4);
		g.setLineDashes((double[]) null);
		g.fillText("remaining route", x + 30, ly);
	}
}

package lk.cleanlanka.mas.sim;

import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import lk.cleanlanka.mas.agents.CleanLankaAgent;
import lk.cleanlanka.mas.agents.FacilityAgent;
import lk.cleanlanka.mas.agents.NeighbourhoodAgent;
import lk.cleanlanka.mas.agents.TruckAgent;

/**
 * Icons for the per-agent MaDKit windows, drawn in code (no image files): a refuse truck,
 * houses with a bin, recycling arrows, a waste-transfer building and a clipboard. Must be
 * called on the JavaFX thread.
 */
final class AgentIcons {

	enum Kind {
		TRUCK("Truck", Color.web("#1f5f8b"), Color.web("#e8f1f8")),
		NEIGHBOURHOOD("Neighbourhood", Color.web("#2e7d5b"), Color.web("#e6f2ec")),
		RECYCLING("Recycling facility", Color.web("#2e7d5b"), Color.web("#e3f3e9")),
		RESIDUAL("Residual-waste facility", Color.web("#5b6770"), Color.web("#eceff1")),
		RECORDER("Monitoring observer", Color.web("#17324d"), Color.web("#e9eef4"));

		final String label;
		final Color main;
		final Color background;

		Kind(String label, Color main, Color background) {
			this.label = label;
			this.main = main;
			this.background = background;
		}
	}

	private AgentIcons() {
	}

	static Kind kindOf(CleanLankaAgent a) {
		if (a instanceof TruckAgent) {
			return Kind.TRUCK;
		}
		if (a instanceof NeighbourhoodAgent) {
			return Kind.NEIGHBOURHOOD;
		}
		if (a instanceof FacilityAgent) {
			return a.roles().contains(CleanLankaOrganization.PROCESSING + "/" + CleanLankaOrganization.RECYCLER)
					? Kind.RECYCLING
					: Kind.RESIDUAL;
		}
		return Kind.RECORDER;
	}

	/** Renders the icon of {@code kind} as a square image of {@code size} pixels. */
	static Image image(Kind kind, double size) {
		Canvas c = new Canvas(size, size);
		GraphicsContext g = c.getGraphicsContext2D();
		g.scale(size / 64.0, size / 64.0); // all drawings use a 64 x 64 design grid
		g.setLineCap(StrokeLineCap.ROUND);
		switch (kind) {
		case TRUCK -> truck(g, kind.main);
		case NEIGHBOURHOOD -> houses(g, kind.main);
		case RECYCLING -> recycling(g, kind.main);
		case RESIDUAL -> residual(g, kind.main);
		case RECORDER -> clipboard(g, kind.main);
		}
		SnapshotParameters p = new SnapshotParameters();
		p.setFill(Color.TRANSPARENT);
		return c.snapshot(p, null);
	}

	private static void truck(GraphicsContext g, Color c) {
		// compactor body
		g.setFill(c);
		g.fillRoundRect(4, 18, 36, 26, 6, 6);
		// cab
		g.fillRoundRect(40, 26, 18, 18, 5, 5);
		g.setFill(Color.web("#cfe3f2"));
		g.fillRoundRect(44, 29, 10, 7, 2, 2); // window
		// body ribs
		g.setStroke(Color.web("#ffffff", 0.55));
		g.setLineWidth(2);
		for (int x = 13; x <= 31; x += 9) {
			g.strokeLine(x, 22, x, 40);
		}
		// chassis and wheels
		g.setFill(Color.web("#17324d"));
		g.fillRect(4, 44, 54, 4);
		for (double x : new double[] { 14, 48 }) {
			g.setFill(Color.web("#17324d"));
			g.fillOval(x - 7, 43, 14, 14);
			g.setFill(Color.web("#c3ccd3"));
			g.fillOval(x - 3, 47, 6, 6);
		}
	}

	private static void houses(GraphicsContext g, Color c) {
		// back house
		g.setFill(c.deriveColor(0, 1, 1.25, 0.85));
		g.fillRect(28, 24, 22, 20);
		g.fillPolygon(new double[] { 25, 39, 53 }, new double[] { 25, 12, 25 }, 3);
		// front house
		g.setFill(c);
		g.fillRect(8, 30, 24, 22);
		g.fillPolygon(new double[] { 4, 20, 36 }, new double[] { 31, 16, 31 }, 3);
		g.setFill(Color.WHITE);
		g.fillRect(17, 40, 7, 12); // door
		g.fillRect(11, 34, 5, 5); // window
		// wheelie bin
		g.setFill(Color.web("#5b6770"));
		g.fillRoundRect(46, 40, 13, 16, 3, 3);
		g.fillRoundRect(44, 37, 17, 4, 2, 2);
		g.setFill(Color.web("#2e7d5b"));
		g.fillRect(49, 45, 7, 2);
		// ground
		g.setStroke(Color.web("#17324d"));
		g.setLineWidth(2);
		g.strokeLine(3, 56, 61, 56);
	}

	private static void recycling(GraphicsContext g, Color c) {
		// three chasing arrows around a circle
		g.setStroke(c);
		g.setFill(c);
		g.setLineWidth(6);
		double cx = 32;
		double cy = 33;
		double r = 19;
		for (int i = 0; i < 3; i++) {
			double start = 90 + i * 120 + 18;
			g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, start, 78, ArcType.OPEN);
			double end = Math.toRadians(start + 78);
			double ax = cx + r * Math.cos(end);
			double ay = cy - r * Math.sin(end);
			// arrow head pointing along the circle (counter-clockwise tangent)
			double tx = -Math.sin(end);
			double ty = -Math.cos(end);
			double nx = Math.cos(end);
			double ny = -Math.sin(end);
			g.fillPolygon(new double[] { ax + tx * 9, ax + nx * 7, ax - nx * 7 },
					new double[] { ay + ty * 9, ay + ny * 7, ay - ny * 7 }, 3);
		}
	}

	private static void residual(GraphicsContext g, Color c) {
		// transfer-station building with chimney and smoke
		g.setFill(c);
		g.fillRect(6, 28, 44, 26);
		g.fillPolygon(new double[] { 6, 20, 20, 34, 34, 50 }, new double[] { 28, 18, 28, 18, 28, 18 }, 6);
		g.fillRect(48, 12, 8, 42); // chimney
		g.setFill(Color.web("#c3ccd3"));
		g.fillOval(46, 2, 10, 8);
		g.fillOval(53, 0, 9, 7);
		// loading door
		g.setFill(Color.web("#eceff1"));
		g.fillRect(14, 38, 18, 16);
		g.setStroke(c);
		g.setLineWidth(1.5);
		for (int y = 42; y <= 52; y += 4) {
			g.strokeLine(14, y, 32, y);
		}
		g.setStroke(Color.web("#17324d"));
		g.setLineWidth(2);
		g.strokeLine(2, 56, 62, 56);
	}

	private static void clipboard(GraphicsContext g, Color c) {
		g.setFill(c);
		g.fillRoundRect(12, 8, 40, 50, 6, 6);
		g.setFill(Color.WHITE);
		g.fillRect(17, 15, 30, 38);
		g.setFill(c);
		g.fillRoundRect(23, 4, 18, 9, 4, 4); // clip
		g.setStroke(Color.web("#2e7d5b"));
		g.setLineWidth(2.5);
		for (int y = 23; y <= 45; y += 7) {
			g.strokeLine(21, y, 25, y + 3);
			g.strokeLine(25, y + 3, 30, y - 3);
			g.setStroke(Color.web("#5b6770"));
			g.strokeLine(33, y, 43, y);
			g.setStroke(Color.web("#2e7d5b"));
		}
	}
}

package lk.cleanlanka.mas.ui;

import java.util.Locale;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.ZoomEvent;
import javafx.scene.layout.Region;

/**
 * Zoom support for the dashboard (presentation only).
 * <p>
 * Trackpad pinch arrives either as a JavaFX {@link ZoomEvent} or, on Windows precision
 * touchpads, as a Ctrl + mouse-wheel {@link ScrollEvent}; both are handled.
 */
final class Zoom {

	private Zoom() {
	}

	// ------------------------------------------------------------------ text panes

	/**
	 * Font zoom for a text-heavy pane (message feed, inspector): pinch, Ctrl+scroll, or
	 * Ctrl+= / Ctrl+- / Ctrl+0 while the pane has focus. All descendants inherit the size.
	 */
	static void installFontZoom(Region target, double baseSize) {
		installFontZoom(target, baseSize, target);
	}

	/**
	 * Same, but gestures on {@code target} only resize {@code styled} (e.g. a table and its
	 * detail text, leaving the filter bar at normal size).
	 */
	static void installFontZoom(Region target, double baseSize, javafx.scene.Node... styled) {
		double[] size = { baseSize };
		Runnable apply = () -> {
			String css = String.format(Locale.ROOT, "-fx-font-size: %.1fpx;", size[0]);
			for (javafx.scene.Node n : styled) {
				n.setStyle(css);
			}
		};
		apply.run();
		target.addEventFilter(ZoomEvent.ZOOM, e -> {
			size[0] = clamp(size[0] * e.getZoomFactor(), 8, 32);
			apply.run();
			e.consume();
		});
		target.addEventFilter(ScrollEvent.SCROLL, e -> {
			if (e.isControlDown() && e.getDeltaY() != 0) {
				size[0] = clamp(size[0] * (e.getDeltaY() > 0 ? 1.08 : 1 / 1.08), 8, 32);
				apply.run();
				e.consume();
			}
		});
		target.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
			if (!e.isShortcutDown()) {
				return;
			}
			if (e.getCode() == KeyCode.EQUALS || e.getCode() == KeyCode.PLUS || e.getCode() == KeyCode.ADD) {
				size[0] = clamp(size[0] * 1.1, 8, 32);
			} else if (e.getCode() == KeyCode.MINUS || e.getCode() == KeyCode.SUBTRACT) {
				size[0] = clamp(size[0] / 1.1, 8, 32);
			} else if (e.getCode() == KeyCode.DIGIT0 || e.getCode() == KeyCode.NUMPAD0) {
				size[0] = baseSize;
			} else {
				return;
			}
			apply.run();
			e.consume();
		});
	}

	private static double clamp(double v, double lo, double hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	// ------------------------------------------------------------------ canvases

	/**
	 * Pan/zoom transform for a canvas view. Pinch or Ctrl+scroll zooms around the pointer;
	 * two-finger scroll or a mouse drag pans; double-click resets. Clicks (no drag) are still
	 * delivered to the view's own handler via {@link #wasDrag()}.
	 */
	static final class Viewport {
		private double scale = 1;
		private double tx;
		private double ty;
		private double pressX;
		private double pressY;
		private double lastX;
		private double lastY;
		private boolean dragged;
		private final Runnable redraw;

		Viewport(Canvas canvas, Runnable redraw) {
			this.redraw = redraw;
			canvas.addEventHandler(ZoomEvent.ZOOM, e -> {
				zoomAt(e.getX(), e.getY(), e.getZoomFactor());
				e.consume();
			});
			canvas.addEventHandler(ScrollEvent.SCROLL, e -> {
				if (e.isControlDown()) {
					if (e.getDeltaY() != 0) {
						zoomAt(e.getX(), e.getY(), e.getDeltaY() > 0 ? 1.1 : 1 / 1.1);
					}
				} else {
					tx += e.getDeltaX();
					ty += e.getDeltaY();
					redraw.run();
				}
				e.consume();
			});
			canvas.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
				pressX = lastX = e.getX();
				pressY = lastY = e.getY();
				dragged = false;
			});
			canvas.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
				if (Math.hypot(e.getX() - pressX, e.getY() - pressY) > 4) {
					dragged = true;
				}
				if (dragged) {
					tx += e.getX() - lastX;
					ty += e.getY() - lastY;
					lastX = e.getX();
					lastY = e.getY();
					redraw.run();
				}
			});
			canvas.addEventFilter(MouseEvent.MOUSE_CLICKED, e -> {
				if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !dragged) {
					reset();
					e.consume();
				}
			});
		}

		private void zoomAt(double px, double py, double factor) {
			double ns = clamp(scale * factor, 0.4, 6);
			double f = ns / scale;
			tx = px - (px - tx) * f;
			ty = py - (py - ty) * f;
			scale = ns;
			redraw.run();
		}

		void reset() {
			scale = 1;
			tx = 0;
			ty = 0;
			redraw.run();
		}

		/** True if the last press turned into a pan (so it should not count as a click). */
		boolean wasDrag() {
			return dragged;
		}

		/** Applies the view transform; call g.restore() after drawing world content. */
		void apply(GraphicsContext g) {
			g.save();
			g.translate(tx, ty);
			g.scale(scale, scale);
		}

		double toWorldX(double screenX) {
			return (screenX - tx) / scale;
		}

		double toWorldY(double screenY) {
			return (screenY - ty) / scale;
		}

		boolean isDefault() {
			return scale == 1 && tx == 0 && ty == 0;
		}
	}
}

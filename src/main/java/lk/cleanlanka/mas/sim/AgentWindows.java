package lk.cleanlanka.mas.sim;

import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import lk.cleanlanka.mas.agents.CleanLankaAgent;
import madkit.gui.FXOutputPane;
import madkit.internal.FXInstance;
import madkit.kernel.FXAgentStage;

/**
 * Optional classic MaDKit view: one MaDKit output window per agent ({@link FXAgentStage}
 * with an {@link FXOutputPane}, the same components {@code Agent.setupDefaultGUI()} uses),
 * shown next to the dashboard. Each window displays what its agent writes to its MaDKit
 * logger: messages sent and received, stale/expired messages, and decisions with reasons.
 * <p>
 * Two deliberate differences from {@code setupDefaultGUI()}, both to protect a running
 * simulation: closing a window only hides it (MaDKit's default kills the agent), and the
 * MaDKit/Agent menu bar (kill, reload, launch, exit kernel...) is replaced by a short note.
 * The windows close automatically when their agent ends (reset or exit).
 */
public final class AgentWindows {

	private static final double W = 380;
	private static final double H = 250;

	private AgentWindows() {
	}

	/** Header with the agent-type icon, name, type and roles (replaces MaDKit's menu bar). */
	private static HBox header(CleanLankaAgent a, AgentIcons.Kind kind) {
		ImageView icon = new ImageView(AgentIcons.image(kind, 48));
		Label name = new Label(a.id() + "  -  " + kind.label);
		name.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: #17324d;");
		Label roles = new Label("roles: " + String.join(", ", a.roles()));
		roles.setStyle("-fx-font-size: 11px; -fx-text-fill: #17324d;");
		Label note = new Label("MaDKit agent output  -  closing this window only hides it");
		note.setStyle("-fx-font-size: 10px; -fx-text-fill: #5b6770;");
		VBox text = new VBox(1, name, roles, note);
		text.setAlignment(Pos.CENTER_LEFT);
		HBox box = new HBox(10, icon, text);
		box.setAlignment(Pos.CENTER_LEFT);
		box.setPadding(new Insets(6, 8, 6, 8));
		box.setBackground(new Background(new BackgroundFill(kind.background, null, null)));
		box.setStyle("-fx-border-color: transparent transparent " + toWeb(kind.main) + " transparent;"
				+ " -fx-border-width: 0 0 2 0;");
		return box;
	}

	private static String toWeb(javafx.scene.paint.Color c) {
		return String.format(java.util.Locale.ROOT, "#%02x%02x%02x", (int) Math.round(c.getRed() * 255),
				(int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
	}

	/**
	 * Closes the given windows synchronously. Called by the session before the MaDKit kernel
	 * exits: MaDKit's kernel shutdown tries to kill every agent still registered with a stage
	 * (FXAgentStage only unregisters in close()), which fails for agents that already ended.
	 */
	public static void close(List<FXAgentStage> stages) {
		if (stages.isEmpty()) {
			return;
		}
		Runnable closeAll = () -> stages.forEach(FXAgentStage::close);
		if (Platform.isFxApplicationThread()) {
			closeAll.run();
			return;
		}
		FutureTask<Void> task = new FutureTask<>(closeAll, null);
		Platform.runLater(task);
		try {
			task.get(10, TimeUnit.SECONDS);
		} catch (Exception e) {
			Thread.currentThread().interrupt();
		}
	}

	/** Opens one window per agent and returns them. Must not be called on the JavaFX thread. */
	public static List<FXAgentStage> open(List<CleanLankaAgent> agents) {
		if (Platform.isFxApplicationThread()) {
			throw new IllegalStateException("AgentWindows.open must not run on the JavaFX thread");
		}
		if (agents.isEmpty()) {
			return List.of();
		}
		List<FXAgentStage> stages = new java.util.ArrayList<>();
		// The dashboard has started JavaFX; tell MaDKit so its FX log handlers are active.
		FXInstance.setStarted(true);
		for (CleanLankaAgent a : agents) {
			a.getLogger().setLevel(Level.INFO);
			a.getLogger().setUseParentHandlers(false); // window only, no console echo
		}
		FutureTask<Void> task = new FutureTask<>(() -> {
			Rectangle2D vb = Screen.getPrimary().getVisualBounds();
			int cols = Math.max(1, (int) (vb.getWidth() / W));
			for (int i = 0; i < agents.size(); i++) {
				CleanLankaAgent a = agents.get(i);
				FXAgentStage stage = new FXAgentStage(a); // MaDKit stage: titled with the agent, auto-closes at agent end
				stage.setOnCloseRequest(e -> {
					// default MaDKit behaviour would kill the agent; here we only hide the window
				});
				FXOutputPane pane = new FXOutputPane(a); // MaDKit output pane bound to the agent's logger
				AgentIcons.Kind kind = AgentIcons.kindOf(a);
				stage.getIcons().setAll(AgentIcons.image(kind, 16), AgentIcons.image(kind, 32),
						AgentIcons.image(kind, 64));
				pane.setTop(header(a, kind));
				pane.setRight(null);
				stage.setScene(new Scene(pane, W, H));
				stage.setX(vb.getMinX() + (i % cols) * W);
				stage.setY(vb.getMinY() + 60 + (i / cols) * (H + 30));
				stage.show();
				stage.toFront(); // never hidden behind the maximised dashboard
				stages.add(stage);
			}
			return null;
		});
		Platform.runLater(task);
		try {
			task.get(30, TimeUnit.SECONDS);
		} catch (java.util.concurrent.ExecutionException e) {
			throw new IllegalStateException("Could not open MaDKit agent windows: " + e.getCause(), e.getCause());
		} catch (Exception e) {
			throw new IllegalStateException("Could not open MaDKit agent windows: " + e, e);
		}
		return List.copyOf(stages);
	}
}

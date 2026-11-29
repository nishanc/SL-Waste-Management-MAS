package lk.cleanlanka.mas.ui;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import javafx.animation.AnimationTimer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import lk.cleanlanka.mas.acl.MessageType;
import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.config.ScenarioLoader;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.MetricSample;
import lk.cleanlanka.mas.record.RunIO;
import lk.cleanlanka.mas.record.RunRecord;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.SimEvent.EventType;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;
import lk.cleanlanka.mas.sim.SimulationSession;
import lk.cleanlanka.mas.sim.UiFrame;
import lk.cleanlanka.mas.sim.UserCommand;

/**
 * JavaFX dashboard of CleanLanka MAS.
 * <p>
 * Threading: the simulation runs on MaDKit's scheduler thread. The {@code WasteViewer}
 * publishes immutable {@link UiFrame}s into a concurrent queue that an
 * {@link AnimationTimer} drains on the JavaFX thread. The UI never touches agent state;
 * controls only send scheduling messages or queue {@link UserCommand}s that the
 * environment applies at the next tick boundary. Session creation, shutdown and export
 * run on a worker thread so the UI stays responsive.
 */
public final class CleanLankaApp extends Application {

	private static final int GRAPH_BUFFER = 3000;
	private static final int EVENT_LOG_MAX = 3000;

	private Stage stage;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "cleanlanka-ui-worker");
		t.setDaemon(true);
		return t;
	});
	private final ConcurrentLinkedQueue<UiFrame> frames = new ConcurrentLinkedQueue<>();
	private volatile SimulationSession session;
	private ScenarioConfig scenarioBase;
	private ScenarioConfig activeConfig;
	private RunRecord replay;
	private int replayTick = -1;
	private final Deque<MessageRecord> recentSent = new ArrayDeque<>();
	private WorldSnapshot current;

	// views
	private final MapView map = new MapView();
	private final CommGraphView graph = new CommGraphView();
	private final MessageFeedPane feed = new MessageFeedPane();
	private final InspectorPane inspector = new InspectorPane();
	private final MetricsPane metrics = new MetricsPane();
	private ExperimentPane experiments;
	private final ListView<String> eventLog = new ListView<>();
	private final CheckBox hideDecisions = new CheckBox("hide agent decision entries");

	// toolbar
	private final ComboBox<String> scenarioBox = new ComboBox<>();
	private final ComboBox<ExperimentPreset> presetBox = new ComboBox<>();
	private final TextField seedField = new TextField();
	private final Button newRunBtn = new Button("New run / Reset");
	private final CheckBox agentWindowsBox = new CheckBox("MaDKit agent windows");
	private final Button startBtn = new Button("Start");
	private final Button pauseBtn = new Button("Pause");
	private final Button stepBtn = new Button("Step");
	private final Slider speed = new Slider(0, 2000, 150);
	private final Label speedLabel = new Label();
	private final Button exportBtn = new Button("Export JSON + CSV");
	private final Button openReplayBtn = new Button("Open replay...");
	private final Label tickLabel = new Label("t = -");
	private final Label modeBadge = new Label("IDLE");
	private final Label runLabel = new Label();

	// disruption controls
	private final ComboBox<String> truckBox = new ComboBox<>();
	private final Spinner<Integer> repairSpinner = new Spinner<>(1, 240, 30, 5);
	private final ComboBox<String> nbhdBox = new ComboBox<>();
	private final Spinner<Integer> urgentR = new Spinner<>(0, 3000, 400, 50);
	private final Spinner<Integer> urgentS = new Spinner<>(0, 3000, 600, 50);
	private final ComboBox<String> facilityBox = new ComboBox<>();
	private final Spinner<Integer> baysSpinner = new Spinner<>(0, 4, 1, 1);
	private final Spinner<Integer> bayDuration = new Spinner<>(1, 240, 40, 5);
	private final Label commandLog = new Label("Commands are applied at the next tick boundary.");
	private final List<Button> liveOnly = new ArrayList<>();

	// graph filters
	private final MenuButton typeFilter = new MenuButton("Message types");
	private final ComboBox<String> graphAgent = new ComboBox<>();
	private final Spinner<Integer> graphWindow = new Spinner<>(1, 60, 5, 1);

	// replay
	private final HBox replayBanner = new HBox(10);
	private final Label replayLabel = new Label();
	private final Slider replaySlider = new Slider(0, 119, 0);
	private final Button replayPlay = new Button("Play");
	private final Timeline replayTimer = new Timeline();

	// status bar
	private final Label statusState = new Label();
	private final Label statusMass = new Label();
	private final Label statusMsgs = new Label();
	private final Label statusHint = new Label();

	public static void launchApp(String[] args) {
		Application.launch(CleanLankaApp.class, args);
	}

	@Override
	public void start(Stage primary) {
		this.stage = primary;
		scenarioBase = ScenarioLoader.loadDefault();
		experiments = new ExperimentPane(this::experimentBase);

		BorderPane root = new BorderPane();
		VBox top = new VBox(header(), toolbar(), replayBanner());
		root.setTop(top);
		root.setLeft(sidePanel());
		root.setCenter(tabs());
		root.setBottom(statusBar());

		javafx.geometry.Rectangle2D vb = javafx.stage.Screen.getPrimary().getVisualBounds();
		Scene scene = new Scene(root, Math.min(1500, vb.getWidth()), Math.min(920, vb.getHeight()));
		scene.getStylesheets().add(getClass().getResource("/ui/cleanlanka.css").toExternalForm());
		primary.setTitle("CleanLanka MAS - multi-agent waste collection (MaDKit " + RunIO.versions().get("madkit")
				+ ")");
		primary.setScene(scene);
		primary.setOnCloseRequest(e -> shutdown());
		primary.setMaximized(true);
		primary.show();

		Zoom.installFontZoom(feed, 12.5, feed.zoomableNodes());
		Zoom.installFontZoom(inspector, 12.5, inspector.zoomableNodes());
		Zoom.installFontZoom(eventLog, 12.5);
		map.setOnSelect(this::selectAgent);
		inspector.setOnSelect(id -> {
			map.setSelected(id);
			if (current != null) {
				map.show(current, false);
			}
		});
		new AnimationTimer() {
			@Override
			public void handle(long now) {
				pulse(now);
			}
		}.start();
		resetFromControls();
		String st = System.getProperty("cleanlanka.uiSelfTest");
		if (st != null) {
			selfTest = new UiSelfTest(this, Path.of(st));
			selfTest.start();
		}
	}

	private UiSelfTest selfTest;

	/**
	 * Scripted GUI exercise (enabled with -Dcleanlanka.uiSelfTest=&lt;dir&gt;). It fires the
	 * real dashboard buttons in sequence, checks the visible state after each action,
	 * saves PNG snapshots of every tab and writes a PASS/FAIL report, then exits.
	 */
	static final class UiSelfTest {
		private final CleanLankaApp app;
		private final Path dir;
		private final List<String> report = new ArrayList<>();
		private int failures;

		UiSelfTest(CleanLankaApp app, Path dir) {
			this.app = app;
			this.dir = dir;
		}

		synchronized void log(String s) {
			report.add(s);
			System.out.println("[ui-selftest] " + s);
		}

		void check(String what, boolean ok) {
			if (!ok) {
				failures++;
			}
			log((ok ? "PASS " : "FAIL ") + what);
		}

		void start() {
			Thread t = new Thread(this::script, "cleanlanka-ui-selftest");
			t.setDaemon(true);
			t.start();
		}

		private <T> T fx(java.util.concurrent.Callable<T> c) {
			java.util.concurrent.FutureTask<T> f = new java.util.concurrent.FutureTask<>(c);
			Platform.runLater(f);
			try {
				return f.get(30, java.util.concurrent.TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}

		private void fxRun(Runnable r) {
			fx(() -> {
				r.run();
				return null;
			});
		}

		private static void sleep(long ms) {
			try {
				Thread.sleep(ms);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		private boolean waitFor(java.util.function.BooleanSupplier cond, long timeoutMs) {
			long end = System.currentTimeMillis() + timeoutMs;
			while (System.currentTimeMillis() < end) {
				if (fx(cond::getAsBoolean)) {
					return true;
				}
				sleep(100);
			}
			return false;
		}

		private int ticks() {
			SimulationSession s = app.session;
			return s == null ? -1 : s.ticksDone();
		}

		private void waitTicks(int n) {
			waitFor(() -> app.current != null && app.current.tick() >= n - 1 && ticks() >= n, 30_000);
		}

		/** Visible MaDKit agent stages (FXAgentStage). */
		private static List<javafx.stage.Stage> agentStages() {
			return javafx.stage.Window.getWindows().stream()
					.filter(w -> w instanceof madkit.kernel.FXAgentStage && w.isShowing())
					.map(w -> (javafx.stage.Stage) w).toList();
		}

		/** Text of the MaDKit output pane of an agent's window. */
		private static String agentLog(String agentId) {
			return agentStages().stream().filter(s -> s.getTitle().equals(agentId)).findFirst()
					.map(s -> s.getScene().getRoot()).filter(r -> r instanceof madkit.gui.FXOutputPane)
					.map(r -> ((madkit.gui.FXOutputPane) r).getTextArea().getText()).orElse("");
		}

		/**
		 * Composite image of all agent windows, made from their scene snapshots (independent of
		 * which application happens to be in front on the desktop).
		 */
		private void screenCapture(String name) {
			fxRun(() -> {
				List<javafx.stage.Stage> stages = agentStages();
				int cols = 4;
				int cw = 380;
				int ch = 280;
				int rows = (stages.size() + cols - 1) / cols;
				java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(cols * cw, rows * ch,
						java.awt.image.BufferedImage.TYPE_INT_RGB);
				java.awt.Graphics2D g = out.createGraphics();
				g.setColor(java.awt.Color.WHITE);
				g.fillRect(0, 0, out.getWidth(), out.getHeight());
				for (int i = 0; i < stages.size(); i++) {
					javafx.stage.Stage s = stages.get(i);
					javafx.scene.image.WritableImage img = s.getScene().snapshot(null);
					int ox = (i % cols) * cw;
					int oy = (i / cols) * ch;
					g.setColor(new java.awt.Color(0x17, 0x32, 0x4d));
					g.fillRect(ox, oy, cw - 4, 22);
					g.setColor(java.awt.Color.WHITE);
					g.drawString("  " + s.getTitle() + "   (MaDKit FXAgentStage)", ox + 4, oy + 15);
					javafx.scene.image.PixelReader pr = img.getPixelReader();
					int w = Math.min((int) img.getWidth(), cw - 4);
					int h = Math.min((int) img.getHeight(), ch - 26);
					for (int y = 0; y < h; y++) {
						for (int x = 0; x < w; x++) {
							out.setRGB(ox + x, oy + 22 + y, pr.getArgb(x, y));
						}
					}
				}
				g.dispose();
				try {
					java.nio.file.Files.createDirectories(dir);
					javax.imageio.ImageIO.write(out, "png", dir.resolve(name + ".png").toFile());
				} catch (java.io.IOException e) {
					log("could not save " + name + ": " + e);
				}
			});
			log("agent windows composite " + name + ".png");
		}

		/** A synthetic trackpad pinch centred on the node. */
		private static javafx.scene.input.ZoomEvent zoom(javafx.scene.Node n, double factor) {
			javafx.geometry.Bounds b = n.getLayoutBounds();
			double x = b.getWidth() / 2;
			double y = b.getHeight() / 2;
			return new javafx.scene.input.ZoomEvent(javafx.scene.input.ZoomEvent.ZOOM, x, y, x, y, false, false,
					false, false, false, false, factor, factor, null);
		}

		private Button live(int i) {
			return app.liveOnly.get(i);
		}

		private void capture(String name, int tab) {
			fxRun(() -> ((TabPane) ((BorderPane) app.stage.getScene().getRoot()).getCenter()).getSelectionModel()
					.select(tab));
			sleep(700);
			fxRun(() -> {
				javafx.scene.image.WritableImage img = app.stage.getScene().snapshot(null);
				int w = (int) img.getWidth();
				int h = (int) img.getHeight();
				java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(w, h,
						java.awt.image.BufferedImage.TYPE_INT_RGB);
				javafx.scene.image.PixelReader pr = img.getPixelReader();
				for (int y = 0; y < h; y++) {
					for (int x = 0; x < w; x++) {
						bi.setRGB(x, y, pr.getArgb(x, y));
					}
				}
				try {
					java.nio.file.Files.createDirectories(dir);
					javax.imageio.ImageIO.write(bi, "png", dir.resolve(name + ".png").toFile());
				} catch (java.io.IOException e) {
					log("could not save " + name + ": " + e);
				}
			});
			log("snapshot " + name + ".png");
		}

		private void script() {
			try {
				check("session created at startup", waitFor(() -> app.session != null, 30_000));
				fxRun(() -> app.speed.setValue(40));
				for (int i = 1; i <= 3; i++) {
					fxRun(() -> app.stepBtn.fire());
					waitTicks(i);
				}
				sleep(400);
				check("Step button advances exactly one tick per press (3 presses -> " + ticks() + ")", ticks() == 3);
				fxRun(() -> app.startBtn.fire());
				waitTicks(30);
				check("Start button runs the simulation (tick " + ticks() + ")", ticks() >= 30);

				fxRun(() -> app.truckBox.setValue("T2"));
				fxRun(() -> live(4).fire());
				waitTicks(ticks() + 2);
				check("Breakdown button: T2 shown BROKEN on the map snapshot", fx(() -> app.current.trucks().stream()
						.anyMatch(t -> t.id().equals("T2") && t.status().equals("BROKEN"))));
				fxRun(() -> app.nbhdBox.setValue("N3"));
				fxRun(() -> live(6).fire());
				waitTicks(ticks() + 2);
				check("Urgent button: URGENT_WASTE_ADDED in the event log", fx(() -> app.eventLog.getItems().stream()
						.anyMatch(s -> s.contains("URGENT_WASTE_ADDED"))));
				check("Urgent button: added waste in the ledger", fx(() -> app.current.ledger().added()[0] > 0));
				fxRun(() -> app.facilityBox.setValue("WF"));
				fxRun(() -> app.baysSpinner.getValueFactory().setValue(1));
				fxRun(() -> live(7).fire());
				waitTicks(ticks() + 2);
				check("Facility button: WF shows 1 available bay", fx(() -> app.current.facilities().stream()
						.anyMatch(f -> f.id().equals("WF") && f.baysAvailable() == 1)));
				fxRun(() -> app.pauseBtn.fire());
				sleep(600);
				int paused = ticks();
				sleep(800);
				check("Pause button stops at a tick boundary (" + paused + " -> " + ticks() + ")",
						paused == ticks());
				check("Message feed holds message records (" + fx(() -> app.feed.recordCount()) + ")",
						fx(() -> app.feed.recordCount() > 0));
				fxRun(() -> app.inspector.select("T2"));
				capture("01-map-communication", 0);

				// Slow presentation speed must not make Pause sluggish.
				check("Delay slider goes up to 2000 ms", fx(() -> app.speed.getMax() == 2000));
				fxRun(() -> app.speed.setValue(2000));
				fxRun(() -> app.startBtn.fire());
				sleep(2500);
				int beforePause = ticks();
				fxRun(() -> app.pauseBtn.fire());
				sleep(400);
				int afterPause = ticks();
				sleep(2500);
				check("Pause takes effect immediately at a 2000 ms delay (" + beforePause + " -> " + afterPause
						+ " -> " + ticks() + ")", afterPause - beforePause <= 1 && ticks() == afterPause);
				fxRun(() -> app.speed.setValue(40));

				// Text zoom (pinch) on the message feed, plus a selected row for the contrast check.
				fxRun(() -> ((TabPane) ((BorderPane) app.stage.getScene().getRoot()).getCenter())
						.getSelectionModel().select(1));
				sleep(500);
				String before = fx(() -> app.feed.contentStyle());
				fxRun(() -> javafx.event.Event.fireEvent(app.feed, zoom(app.feed, 1.4)));
				String after = fx(() -> app.feed.contentStyle());
				check("Pinch zoom enlarges the message feed text (" + before + " -> " + after + ")",
						!before.equals(after));
				fxRun(() -> app.feed.selectRow(6));
				capture("02-message-feed", 1);
				fxRun(() -> javafx.event.Event.fireEvent(app.feed, zoom(app.feed, 1 / 1.4)));

				// Map zoom around its centre.
				fxRun(() -> ((TabPane) ((BorderPane) app.stage.getScene().getRoot()).getCenter())
						.getSelectionModel().select(0));
				sleep(400);
				fxRun(() -> javafx.event.Event.fireEvent(app.map.canvas(), zoom(app.map.canvas(), 1.8)));
				capture("09-map-zoomed", 0);
				fxRun(() -> javafx.event.Event.fireEvent(app.map.canvas(), zoom(app.map.canvas(), 1 / 1.8)));
				capture("03-inspector-T2", 2);
				capture("04-metrics", 3);
				capture("06-event-log", 5);

				fxRun(() -> app.speed.setValue(0));
				fxRun(() -> app.startBtn.fire());
				check("Run completes", waitFor(() -> app.session.isFinished() && app.current != null
						&& app.current.tick() == app.activeConfig.durationMinutes() - 1, 60_000));
				capture("05-finished-map", 0);
				String runId = app.session.runId();
				fxRun(() -> live(3).fire());
				Path runJson = Path.of("runs", runId, "run.json");
				check("Export button writes " + runJson, waitFor(() -> java.nio.file.Files.exists(runJson)
						&& java.nio.file.Files.exists(runJson.resolveSibling("metrics.csv")), 30_000));
				sleep(500);

				RunRecord rec = RunIO.loadJson(runJson);
				fxRun(() -> app.enterReplay(rec));
				fxRun(() -> app.replaySlider.setValue(60));
				sleep(500);
				check("Replay mode is labelled", fx(() -> app.modeBadge.getText().equals("REPLAY")
						&& app.replayBanner.isVisible()));
				check("Replay shows the recorded tick 60", fx(() -> app.current != null && app.current.tick() == 60));
				capture("07-replay-tick60", 0);
				fxRun(() -> app.leaveReplay());
				check("Leaving replay starts a fresh live run", waitFor(() -> app.session != null
						&& !app.session.runId().equals(runId) && app.session.ticksDone() == 0, 30_000));

				fxRun(() -> {
					app.experiments.lookupAll(".combo-box").stream().findFirst().ifPresent(n -> {
						@SuppressWarnings("unchecked")
						ComboBox<ExperimentPreset.Pair> cb = (ComboBox<ExperimentPreset.Pair>) n;
						cb.setValue(ExperimentPreset.Pair.SENSITIVITY);
					});
					app.experiments.lookupAll(".primary-button").stream().findFirst()
							.ifPresent(b -> ((Button) b).fire());
				});
				check("Paired experiment (sensitivity) completes",
						waitFor(() -> app.experiments.describe().get(0).equals("Sensitivity to initial conditions"),
								120_000));
				capture("08-experiment-sensitivity", 4);

				// Optional classic MaDKit per-agent windows next to the dashboard.
				fxRun(() -> app.agentWindowsBox.setSelected(true));
				fxRun(() -> app.newRunBtn.fire());
				int expectedWindows = 10; // recorder + 4 neighbourhoods + 3 trucks + 2 facilities
				boolean opened = waitFor(() -> agentStages().size() == expectedWindows, 30_000);
				check("MaDKit agent windows open, one per application agent (" + fx(() -> agentStages().size())
						+ ")", opened);
				check("Every agent window shows its agent-type icon (header + title bar)",
						fx(() -> agentStages().stream().allMatch(s -> s.getIcons().size() == 3
								&& s.getScene().getRoot().lookup(".image-view") != null)));
				waitFor(() -> app.session != null && app.session.ticksDone() == 0, 10_000);
				for (int i = 1; i <= 3; i++) {
					fxRun(() -> app.stepBtn.fire());
					waitTicks(i);
				}
				sleep(800);
				String t1log = fx(() -> agentLog("T1"));
				check("T1's MaDKit window shows its sends, receipts and decisions",
						t1log.contains("SENT to") && t1log.contains("RECEIVED from") && t1log.contains("DECISION"));
				check("N1's MaDKit window shows the award it sent", fx(() -> agentLog("N1")).contains("AWARD"));
				screenCapture("10-madkit-agent-windows");
				fxRun(() -> {
					javafx.stage.Stage st = agentStages().stream().filter(s -> s.getTitle().equals("T1")).findFirst()
							.orElseThrow();
					javafx.event.Event.fireEvent(st,
							new javafx.stage.WindowEvent(st, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
				});
				sleep(500);
				fxRun(() -> app.stepBtn.fire());
				waitTicks(4);
				check("Closing an agent window hides it but keeps the agent running", fx(() -> app.session.launcher()
						.appAgents().stream().filter(a -> a.id().equals("T1")).findFirst().orElseThrow().isAlive())
						&& ticks() == 4);
				// Toggling the checkbox acts immediately on the current run (no reset needed).
				String sameRun = fx(() -> app.session.runId());
				fxRun(() -> app.agentWindowsBox.fire()); // untick
				check("Unticking closes the agent windows immediately (same run)",
						waitFor(() -> agentStages().isEmpty(), 10_000) && fx(() -> app.session.runId()).equals(sameRun));
				fxRun(() -> app.agentWindowsBox.fire()); // tick again
				check("Ticking opens the agent windows immediately for the running simulation",
						waitFor(() -> agentStages().size() == expectedWindows, 30_000)
								&& fx(() -> app.session.runId()).equals(sameRun));
				fxRun(() -> app.stepBtn.fire());
				waitTicks(5);
				sleep(800);
				check("Re-opened windows log from the current tick (T1 shows t4)", fx(() -> agentLog("T1")).contains("t4"));

				fxRun(() -> app.agentWindowsBox.setSelected(false));
				fxRun(() -> app.newRunBtn.fire());
				check("Agent windows close when their agents end (reset without the option)",
						waitFor(() -> agentStages().isEmpty(), 30_000));
			} catch (Exception e) {
				failures++;
				log("FAIL exception " + e);
			}
			log(failures == 0 ? "UI SELF-TEST PASSED" : "UI SELF-TEST FAILED (" + failures + ")");
			try {
				java.nio.file.Files.createDirectories(dir);
				java.nio.file.Files.write(dir.resolve("ui-selftest-report.txt"), report);
			} catch (java.io.IOException e) {
				System.err.println(e);
			}
			Platform.runLater(app::shutdown);
		}
	}

	// ====================================================================== layout

	private HBox header() {
		Label title = new Label("CleanLanka MAS");
		title.getStyleClass().add("title");
		Label sub = new Label("Municipal waste collection & recycling - MaDKit agents, FIPA-ACL negotiation");
		sub.getStyleClass().add("subtitle");
		modeBadge.getStyleClass().addAll("mode-badge", "mode-idle");
		tickLabel.getStyleClass().add("tick");
		runLabel.getStyleClass().add("subtitle");
		Region spacer = new Region();
		HBox.setHgrow(spacer, Priority.ALWAYS);
		HBox h = new HBox(14, title, sub, spacer, runLabel, modeBadge, tickLabel);
		h.setAlignment(Pos.CENTER_LEFT);
		h.getStyleClass().add("header");
		return h;
	}

	private javafx.scene.layout.FlowPane toolbar() {
		scenarioBox.getItems().addAll(ScenarioLoader.BUNDLED);
		scenarioBox.setValue(ScenarioLoader.BUNDLED.get(0));
		scenarioBox.setOnAction(e -> {
			String v = scenarioBox.getValue();
			if (v != null && ScenarioLoader.BUNDLED.contains(v)) {
				scenarioBase = ScenarioLoader.loadBundled(v);
				seedField.setText(Long.toString(scenarioBase.seed()));
			}
		});
		Button loadScenario = new Button("Load scenario JSON...");
		loadScenario.setOnAction(e -> loadScenarioFile());
		presetBox.getItems().addAll(ExperimentPreset.values());
		presetBox.setValue(ExperimentPreset.B_COORDINATED);
		presetBox.setTooltip(new Tooltip("Experiment preset applied to the scenario (A-F)"));
		seedField.setText(Long.toString(scenarioBase.seed()));
		seedField.setPrefColumnCount(6);
		newRunBtn.getStyleClass().add("primary-button");
		newRunBtn.setOnAction(e -> resetFromControls());
		startBtn.getStyleClass().add("green-button");
		startBtn.setOnAction(e -> withSession(SimulationSession::run));
		pauseBtn.setOnAction(e -> withSession(SimulationSession::pause));
		stepBtn.setOnAction(e -> withSession(SimulationSession::step));
		speed.setPrefWidth(220);
		speed.setBlockIncrement(50);
		speed.setTooltip(new Tooltip("Presentation delay after each simulated minute (0 - 2000 ms). "
				+ "It never changes the results."));
		speed.valueProperty().addListener((o, a, b) -> applySpeed());
		applySpeed();
		exportBtn.setOnAction(e -> exportLive());
		openReplayBtn.setOnAction(e -> openReplay());
		liveOnly.addAll(List.of(startBtn, pauseBtn, stepBtn, exportBtn));
		agentWindowsBox.setTooltip(new Tooltip("Open MaDKit's classic per-agent output windows (one per agent) "
				+ "showing each agent's sends, receipts and decisions. Opens/closes immediately for the current run "
				+ "and stays on for later runs."));
		agentWindowsBox.setOnAction(e -> applyAgentWindows(agentWindowsBox.isSelected()));
		HBox setup = new HBox(6, new Label("Scenario:"), scenarioBox, loadScenario, new Label("Preset:"), presetBox,
				new Label("Seed:"), seedField, newRunBtn, agentWindowsBox);
		HBox run = new HBox(6, startBtn, pauseBtn, stepBtn, new Label("Delay per tick:"), speed, speedLabel);
		HBox files = new HBox(6, exportBtn, openReplayBtn);
		for (HBox h : List.of(setup, run, files)) {
			h.setAlignment(Pos.CENTER_LEFT);
		}
		javafx.scene.layout.FlowPane bar = new javafx.scene.layout.FlowPane(14, 6, setup,
				new Separator(Orientation.VERTICAL), run, new Separator(Orientation.VERTICAL), files);
		bar.setAlignment(Pos.CENTER_LEFT);
		presetBox.setPrefWidth(250);
		scenarioBox.setPrefWidth(180);
		bar.getStyleClass().add("controls");
		return bar;
	}

	private HBox replayBanner() {
		replayBanner.getStyleClass().add("replay-banner");
		replayBanner.setAlignment(Pos.CENTER_LEFT);
		replaySlider.setPrefWidth(420);
		replaySlider.setMajorTickUnit(10);
		replaySlider.setShowTickMarks(true);
		replaySlider.setShowTickLabels(true);
		replaySlider.setSnapToTicks(false);
		replaySlider.valueProperty().addListener((o, a, b) -> setReplayTick((int) Math.round(b.doubleValue())));
		replayTimer.setCycleCount(Timeline.INDEFINITE);
		replayTimer.getKeyFrames().add(new KeyFrame(Duration.millis(250), e -> {
			if (replay != null && replaySlider.getValue() < replaySlider.getMax()) {
				replaySlider.setValue(replaySlider.getValue() + 1);
			} else {
				replayTimer.stop();
				replayPlay.setText("Play");
			}
		}));
		replayPlay.setOnAction(e -> {
			if (replayTimer.getStatus() == javafx.animation.Animation.Status.RUNNING) {
				replayTimer.stop();
				replayPlay.setText("Play");
			} else {
				replayTimer.play();
				replayPlay.setText("Pause");
			}
		});
		Button back = new Button("Leave replay (back to live)");
		back.setOnAction(e -> leaveReplay());
		replayBanner.getChildren().addAll(replayLabel, replayPlay, replaySlider, back);
		replayBanner.setVisible(false);
		replayBanner.setManaged(false);
		return replayBanner;
	}

	private ScrollPane sidePanel() {
		Button breakBtn = new Button("Break down truck");
		breakBtn.getStyleClass().add("danger-button");
		breakBtn.setOnAction(e -> submit(new UserCommand.Breakdown(truckBox.getValue(), repairSpinner.getValue(),
				"dashboard")));
		Button repairBtn = new Button("Repair now");
		repairBtn.setOnAction(e -> submit(new UserCommand.RepairNow(truckBox.getValue(), "dashboard")));
		VBox breakdown = box("Truck breakdown", new HBox(6, new Label("Truck"), truckBox),
				new HBox(6, new Label("Repair (min)"), repairSpinner), new HBox(6, breakBtn, repairBtn),
				hint("Stops the truck; it cancels its commitments by ACL message, keeps its load, and declines work "
						+ "until repaired."));

		Button urgentBtn = new Button("Raise urgent request");
		urgentBtn.getStyleClass().add("amber-button");
		urgentBtn.setOnAction(e -> submit(new UserCommand.UrgentRequest(nbhdBox.getValue(), urgentR.getValue(),
				urgentS.getValue(), "dashboard")));
		urgentR.setPrefWidth(90);
		urgentS.setPrefWidth(90);
		VBox urgent = box("Urgent collection request", new HBox(6, new Label("Neighbourhood"), nbhdBox),
				new HBox(6, new Label("+Recyclable kg"), urgentR), new HBox(6, new Label("+Residual kg"), urgentS),
				urgentBtn, hint("Adds waste (counted in the mass-balance ledger) and raises urgency to URGENT."));

		Button bayBtn = new Button("Apply bay reduction");
		bayBtn.getStyleClass().add("primary-button");
		bayBtn.setOnAction(e -> submit(new UserCommand.FacilityBays(facilityBox.getValue(), baysSpinner.getValue(),
				bayDuration.getValue(), "dashboard")));
		VBox facility = box("Facility disruption", new HBox(6, new Label("Facility"), facilityBox),
				new HBox(6, new Label("Bays"), baysSpinner), new HBox(6, new Label("For (min)"), bayDuration), bayBtn,
				hint("Unloadings in progress are not interrupted; the facility re-plans its reservations."));
		liveOnly.addAll(List.of(breakBtn, repairBtn, urgentBtn, bayBtn));
		for (Spinner<Integer> s : List.of(repairSpinner, urgentR, urgentS, baysSpinner, bayDuration)) {
			s.setEditable(true);
			s.setPrefWidth(90);
		}
		commandLog.setWrapText(true);
		commandLog.getStyleClass().add("hint");
		VBox side = new VBox(10, breakdown, urgent, facility, commandLog);
		side.getStyleClass().add("side-panel");
		side.setPrefWidth(270);
		ScrollPane sp = new ScrollPane(side);
		sp.setFitToWidth(true);
		sp.setPrefWidth(285);
		return sp;
	}

	private static VBox box(String title, javafx.scene.Node... nodes) {
		Label t = new Label(title);
		t.getStyleClass().add("section-title");
		VBox v = new VBox(6);
		v.getChildren().add(t);
		v.getChildren().addAll(nodes);
		v.getStyleClass().add("section-box");
		return v;
	}

	private static Label hint(String text) {
		Label l = new Label(text);
		l.setWrapText(true);
		l.getStyleClass().add("hint");
		return l;
	}

	private TabPane tabs() {
		// communication graph filters
		for (MessageType t : MessageType.values()) {
			CheckMenuItem mi = new CheckMenuItem(t.name());
			mi.setSelected(true);
			mi.setOnAction(e -> applyGraphFilter());
			typeFilter.getItems().add(mi);
		}
		graphAgent.getItems().add("(all agents)");
		graphAgent.setValue("(all agents)");
		graphAgent.setOnAction(e -> graph.setAgentFilter("(all agents)".equals(graphAgent.getValue()) ? null
				: graphAgent.getValue()));
		graphWindow.valueProperty().addListener((o, a, b) -> graph.setWindowTicks(b));
		graphWindow.setPrefWidth(70);
		HBox gf = new HBox(8, new Label("Communication graph:"), typeFilter, new Label("Agent:"), graphAgent,
				new Label("Window (ticks):"), graphWindow);
		gf.setAlignment(Pos.CENTER_LEFT);
		gf.setPadding(new Insets(4, 6, 4, 6));
		BorderPane graphPane = new BorderPane(graph);
		graphPane.setTop(gf);
		SplitPane live = new SplitPane(map, graphPane);
		live.setDividerPositions(0.58);

		eventLog.getStyleClass().add("mono");
		hideDecisions.setSelected(false);
		BorderPane events = new BorderPane(eventLog);
		HBox evTop = new HBox(8, new Label("Ordered domain events (newest last)"), hideDecisions);
		evTop.setPadding(new Insets(6));
		events.setTop(evTop);

		TabPane tp = new TabPane(new Tab("Map & communication", live), new Tab("Message feed", feed),
				new Tab("Agent inspector", inspector), new Tab("Metrics", metrics), new Tab("Experiments", experiments),
				new Tab("Event log", events));
		tp.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
		return tp;
	}

	private HBox statusBar() {
		statusHint.setText("Click a truck, neighbourhood or facility on the map to inspect it.");
		HBox s = new HBox(18, statusState, statusMsgs, statusMass, statusHint);
		s.getStyleClass().add("status-bar");
		return s;
	}

	// ====================================================================== live session

	private ScenarioConfig experimentBase() {
		return scenarioBase.withSeed(parseSeed());
	}

	private long parseSeed() {
		try {
			return Long.parseLong(seedField.getText().trim());
		} catch (NumberFormatException e) {
			return scenarioBase.seed();
		}
	}

	private void resetFromControls() {
		ExperimentPreset p = presetBox.getValue();
		ScenarioConfig cfg;
		try {
			cfg = p.apply(scenarioBase.withSeed(parseSeed()));
		} catch (RuntimeException ex) {
			alert("Invalid scenario: " + ex.getMessage());
			return;
		}
		leaveReplayView();
		startNewSession(cfg, p.code + "_" + p.name());
	}

	private void startNewSession(ScenarioConfig cfg, String label) {
		SimulationSession old = session;
		session = null;
		frames.clear();
		setControlsEnabled(false);
		clearViews(cfg);
		setMode("STARTING", "mode-idle");
		int delay = (int) speed.getValue();
		boolean windows = agentWindowsBox.isSelected();
		worker.submit(() -> {
			if (old != null) {
				old.close();
			}
			try {
				SimulationSession s = SimulationSession.create(cfg, label, frames::add, windows);
				s.setDelayMillis(delay);
				Platform.runLater(() -> {
					session = s;
					activeConfig = cfg;
					runLabel.setText(s.runId());
					setMode("LIVE", "mode-live");
					setControlsEnabled(true);
					commandLog.setText("New run ready (" + cfg.mode() + ", seed " + cfg.seed()
							+ "). Press Start or Step." + (windows ? " MaDKit agent windows opened." : ""));
				});
			} catch (RuntimeException ex) {
				Platform.runLater(() -> alert("Could not start the simulation: " + ex));
			}
		});
	}

	private void clearViews(ScenarioConfig cfg) {
		activeConfig = cfg;
		current = null;
		recentSent.clear();
		map.setConfig(cfg);
		feed.clear();
		metrics.clear();
		metrics.setDuration(cfg.durationMinutes());
		eventLog.getItems().clear();
		inspector.show(null);
		graph.update(List.of(), null, 0);
		tickLabel.setText("t = 0 / " + cfg.durationMinutes() + " min");
		statusMass.setText("Mass-balance error: -");
		statusMsgs.setText("ACL messages sent: 0");
		truckBox.getItems().setAll(cfg.trucks().stream().map(ScenarioConfig.TruckConfig::id).toList());
		truckBox.setValue(truckBox.getItems().isEmpty() ? null : truckBox.getItems().get(0));
		nbhdBox.getItems().setAll(cfg.neighbourhoods().stream().map(ScenarioConfig.NeighbourhoodConfig::id).toList());
		nbhdBox.setValue(nbhdBox.getItems().isEmpty() ? null : nbhdBox.getItems().get(0));
		facilityBox.getItems().setAll(cfg.facilities().stream().map(ScenarioConfig.FacilityConfig::id).toList());
		facilityBox.setValue(facilityBox.getItems().isEmpty() ? null : facilityBox.getItems().get(0));
		List<String> ids = new ArrayList<>();
		cfg.neighbourhoods().forEach(n -> ids.add(n.id()));
		cfg.trucks().forEach(t -> ids.add(t.id()));
		cfg.facilities().forEach(f -> ids.add(f.id()));
		ids.addAll(List.of("RECORDER", "VIEWER"));
		feed.setAgents(ids);
		graphAgent.getItems().setAll("(all agents)");
		graphAgent.getItems().addAll(ids);
		graphAgent.setValue("(all agents)");
	}

	private void withSession(java.util.function.Consumer<SimulationSession> action) {
		SimulationSession s = session;
		if (s != null && !s.isClosed()) {
			action.accept(s);
		}
	}

	private void submit(UserCommand c) {
		SimulationSession s = session;
		if (s == null || replay != null) {
			return;
		}
		s.submit(c);
		commandLog.setText("Queued: " + c.describe() + " - applied at the start of tick " + s.ticksDone() + ".");
	}

	/** Opens or closes the MaDKit agent windows of the current run (on the worker thread). */
	private void applyAgentWindows(boolean on) {
		SimulationSession s = session;
		if (s == null || replay != null) {
			commandLog.setText(on ? "MaDKit agent windows will open with the next live run."
					: "MaDKit agent windows off.");
			return;
		}
		commandLog.setText(on ? "Opening MaDKit agent windows..." : "Closing MaDKit agent windows...");
		worker.submit(() -> {
			try {
				int n = s.setAgentWindows(on);
				Platform.runLater(() -> commandLog.setText(on
						? "Opened " + n + " MaDKit agent windows (they log from tick " + s.ticksDone()
								+ " onwards; minimise the ones you don't need)."
						: "MaDKit agent windows closed."));
			} catch (RuntimeException ex) {
				Platform.runLater(() -> {
					agentWindowsBox.setSelected(false);
					alert("Could not open the MaDKit agent windows:\n" + ex.getMessage());
				});
			}
		});
	}

	private void applySpeed() {
		int v = (int) speed.getValue();
		speedLabel.setText(v + " ms");
		map.setTransitionMillis(Math.min(v, 300));
		withSession(s -> s.setDelayMillis(v));
	}

	private void setControlsEnabled(boolean on) {
		liveOnly.forEach(b -> b.setDisable(!on));
		newRunBtn.setDisable(!on && session == null && activeConfig == null);
	}

	private void setMode(String text, String style) {
		modeBadge.setText(text);
		modeBadge.getStyleClass().removeIf(s -> s.startsWith("mode-") && !s.equals("mode-badge"));
		modeBadge.getStyleClass().add(style);
	}

	private void selectAgent(String id) {
		inspector.select(id);
		map.setSelected(id);
		if (current != null) {
			map.show(current, false);
		}
	}

	/** Called on every JavaFX pulse: drains frames published by the MaDKit viewer. */
	private void pulse(long now) {
		SimulationSession s = session;
		WorldSnapshot latest = null;
		List<MessageRecord> newMsgs = new ArrayList<>();
		List<SimEvent> newEvents = new ArrayList<>();
		List<MetricSample> newMetrics = new ArrayList<>();
		UiFrame f;
		while ((f = frames.poll()) != null) {
			if (s == null || !f.runId().equals(s.runId()) || replay != null) {
				continue; // frame of a previous run, or replay mode active
			}
			newMsgs.addAll(f.newMessages());
			newEvents.addAll(f.newEvents());
			newMetrics.add(f.snapshot().metrics());
			latest = f.snapshot();
		}
		if (latest != null) {
			feed.add(newMsgs);
			appendEvents(newEvents);
			newMetrics.forEach(metrics::add);
			for (MessageRecord m : newMsgs) {
				if (m.status() == Status.SENT || m.status() == Status.SEND_FAILED) {
					recentSent.addLast(m);
				}
			}
			while (recentSent.size() > GRAPH_BUFFER) {
				recentSent.removeFirst();
			}
			showSnapshot(latest, true);
		}
		map.animate(now);
		if (s != null && replay == null) {
			SimulationSession.State st = s.state();
			statusState.setText("State: " + st + "  |  ticks done " + s.ticksDone() + "/" + s.config().durationMinutes()
					+ "  |  mode " + s.config().mode());
			if (st == SimulationSession.State.FINISHED) {
				setMode("LIVE - FINISHED", "mode-live");
			}
		}
	}

	private void showSnapshot(WorldSnapshot s, boolean animate) {
		current = s;
		map.show(s, animate);
		graph.update(List.copyOf(recentSent), s, s.tick());
		inspector.show(s);
		int duration = activeConfig == null ? 120 : activeConfig.durationMinutes();
		tickLabel.setText("t = " + s.tick() + " / " + duration + " min");
		MetricSample m = s.metrics();
		statusMass.setText(String.format(Locale.ROOT, "Mass-balance error: %.4f kg", m.massBalanceErrorKg()));
		statusMsgs.setText("ACL messages sent: " + m.messagesSent() + "  |  broken trucks: " + m.brokenTrucks());
	}

	private void appendEvents(List<SimEvent> evs) {
		boolean hide = hideDecisions.isSelected();
		List<String> lines = evs.stream()
				.filter(e -> e.type() != EventType.WASTE_GENERATED && !(hide && e.type() == EventType.DECISION))
				.map(e -> String.format(Locale.ROOT, "t%-4d #%-6d %-22s %s", e.tick(), e.seq(), e.type(), e.text()))
				.collect(Collectors.toList());
		eventLog.getItems().addAll(lines);
		int over = eventLog.getItems().size() - EVENT_LOG_MAX;
		if (over > 0) {
			eventLog.getItems().remove(0, over);
		}
		if (!lines.isEmpty()) {
			eventLog.scrollTo(eventLog.getItems().size() - 1);
		}
	}

	private void applyGraphFilter() {
		Set<String> types = typeFilter.getItems().stream().map(i -> (CheckMenuItem) i)
				.filter(CheckMenuItem::isSelected).map(CheckMenuItem::getText).collect(Collectors.toSet());
		graph.setTypeFilter(types, types.size() == MessageType.values().length);
	}

	private void exportLive() {
		SimulationSession s = session;
		if (s == null) {
			return;
		}
		worker.submit(() -> {
			try {
				RunRecord r = s.toRecord();
				Path dir = Path.of("runs", r.runId());
				List<Path> files = RunIO.exportAll(r, dir);
				Platform.runLater(() -> alert("Exported " + files.size() + " files (run.json + CSV) to\n"
						+ dir.toAbsolutePath() + "\n\nThe run is recorded up to tick " + (r.lastTick())
						+ ". Use 'Open replay...' to replay it."));
			} catch (Exception ex) {
				Platform.runLater(() -> alert("Export failed: " + ex.getMessage()));
			}
		});
	}

	private void loadScenarioFile() {
		FileChooser fc = new FileChooser();
		fc.setTitle("Open scenario JSON");
		fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Scenario JSON", "*.json"));
		File f = fc.showOpenDialog(stage);
		if (f == null) {
			return;
		}
		try {
			scenarioBase = ScenarioLoader.loadFile(f.toPath());
			if (!scenarioBox.getItems().contains(f.getName())) {
				scenarioBox.getItems().add(f.getName());
			}
			scenarioBox.setValue(f.getName());
			seedField.setText(Long.toString(scenarioBase.seed()));
			commandLog.setText("Loaded scenario " + scenarioBase.name() + ". Press New run.");
		} catch (Exception ex) {
			alert("Cannot load scenario: " + ex.getMessage());
		}
	}

	// ====================================================================== replay

	private void openReplay() {
		FileChooser fc = new FileChooser();
		fc.setTitle("Open recorded run (run.json)");
		fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Run record", "run.json", "*.json"));
		File runs = new File("runs");
		if (runs.isDirectory()) {
			fc.setInitialDirectory(runs);
		}
		File f = fc.showOpenDialog(stage);
		if (f == null) {
			return;
		}
		worker.submit(() -> {
			try {
				RunRecord r = RunIO.loadJson(f.toPath());
				Platform.runLater(() -> enterReplay(r));
			} catch (Exception ex) {
				Platform.runLater(() -> alert("Cannot load run: " + ex.getMessage()));
			}
		});
	}

	private void enterReplay(RunRecord r) {
		withSession(SimulationSession::pause);
		replay = r;
		replayTick = -1;
		clearViews(r.scenario());
		setMode("REPLAY", "mode-replay");
		runLabel.setText(r.runId());
		replayLabel.setText("REPLAY of recorded run " + r.runId() + " (" + r.label() + ") - showing recorded "
				+ "states and messages; no agent decision is re-executed.");
		replayBanner.setVisible(true);
		replayBanner.setManaged(true);
		liveOnly.forEach(b -> b.setDisable(true));
		replaySlider.setMax(Math.max(0, r.lastTick()));
		replaySlider.setValue(0);
		setReplayTick(0);
		statusState.setText("State: REPLAY  |  " + r.snapshots().size() + " recorded ticks, " + r.events().size()
				+ " events, " + r.messages().size() + " message records");
	}

	private void setReplayTick(int t) {
		if (replay == null || t == replayTick) {
			return;
		}
		WorldSnapshot s = replay.snapshotAt(t);
		if (s == null) {
			return;
		}
		int prev = replayTick;
		replayTick = t;
		List<MessageRecord> upTo = replay.messages().stream().filter(m -> m.tick() <= t).toList();
		if (t == prev + 1) {
			feed.add(replay.messages().stream().filter(m -> m.tick() == t).toList());
			replay.metrics().stream().filter(m -> m.tick() == t).forEach(metrics::add);
			appendEvents(replay.events().stream().filter(e -> e.tick() == t).toList());
		} else {
			feed.setAll(upTo);
			metrics.setAll(replay.metrics().stream().filter(m -> m.tick() <= t).toList());
			eventLog.getItems().clear();
			appendEvents(replay.events().stream().filter(e -> e.tick() <= t).toList());
		}
		recentSent.clear();
		upTo.stream().filter(m -> m.status() == Status.SENT || m.status() == Status.SEND_FAILED)
				.forEach(recentSent::addLast);
		while (recentSent.size() > GRAPH_BUFFER) {
			recentSent.removeFirst();
		}
		showSnapshot(s, t == prev + 1);
	}

	private void leaveReplayView() {
		replayTimer.stop();
		replayPlay.setText("Play");
		replay = null;
		replayBanner.setVisible(false);
		replayBanner.setManaged(false);
	}

	private void leaveReplay() {
		leaveReplayView();
		resetFromControls();
	}

	// ====================================================================== misc

	private void alert(String text) {
		if (selfTest != null) {
			selfTest.log("ALERT " + text.replace('\n', ' '));
			return;
		}
		Alert a = new Alert(Alert.AlertType.INFORMATION, text);
		a.setHeaderText(null);
		a.initOwner(stage);
		a.showAndWait();
	}

	private void shutdown() {
		replayTimer.stop();
		SimulationSession s = session;
		session = null;
		if (s != null) {
			s.close();
		}
		worker.shutdownNow();
		Platform.exit();
		System.exit(0);
	}

	@Override
	public void stop() {
		SimulationSession s = session;
		if (s != null) {
			s.close();
		}
	}
}

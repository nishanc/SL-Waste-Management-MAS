package lk.cleanlanka.mas.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import lk.cleanlanka.mas.config.ExperimentPreset;
import lk.cleanlanka.mas.config.ScenarioConfig;
import lk.cleanlanka.mas.experiment.ExperimentRunner;
import lk.cleanlanka.mas.experiment.PairedComparison;
import lk.cleanlanka.mas.experiment.PairedComparison.MetricRow;
import lk.cleanlanka.mas.record.MetricSample;
import lk.cleanlanka.mas.record.RunIO;
import lk.cleanlanka.mas.record.RunRecord;

/**
 * Paired experiments. Both runs use the same base scenario and seed (therefore the same
 * external workload); each runs headless in its own MaDKit kernel on a background thread.
 * Charts plot both runs on the same axes.
 */
final class ExperimentPane extends BorderPane {

	private final ComboBox<ExperimentPreset.Pair> pair = new ComboBox<>();
	private final Button run = new Button("Run paired experiment");
	private final Button export = new Button("Export comparison");
	private final ProgressIndicator progress = new ProgressIndicator();
	private final Label title = new Label("Choose a pair and run it");
	private final Label config = new Label();
	private final Label caveat = new Label();
	private final TableView<MetricRow> table = new TableView<>();
	private final GridPane charts = new GridPane();
	private final TextArea report = new TextArea();
	private final Supplier<ScenarioConfig> baseScenario;
	private ExperimentRunner.PairResult last;

	ExperimentPane(Supplier<ScenarioConfig> baseScenario) {
		this.baseScenario = baseScenario;
		pair.getItems().addAll(ExperimentPreset.Pair.values());
		pair.setValue(ExperimentPreset.Pair.BASELINE_VS_COORDINATED);
		progress.setVisible(false);
		progress.setPrefSize(22, 22);
		run.getStyleClass().add("primary-button");
		export.setDisable(true);
		run.setOnAction(e -> runPair());
		export.setOnAction(e -> exportPair());
		HBox top = new HBox(10, new Label("Pair:"), pair, run, progress, export,
				new Label("Uses the scenario and seed selected in the toolbar."));
		top.setPadding(new Insets(6));
		top.getStyleClass().add("controls");
		setTop(top);

		title.getStyleClass().add("sensitivity-title");
		config.setWrapText(true);
		caveat.setWrapText(true);
		caveat.getStyleClass().add("caveat");
		caveat.setVisible(false);
		table.getColumns().add(col("Metric", 190, MetricRow::metric));
		table.getColumns().add(col("Unit", 60, MetricRow::unit));
		table.getColumns().add(col("Left", 90, r -> f(r.left())));
		table.getColumns().add(col("Right", 90, r -> f(r.right())));
		table.getColumns().add(col("Delta (R-L)", 100, r -> String.format(Locale.ROOT, "%+.1f", r.delta())));
		table.setPrefHeight(470);
		table.setPrefWidth(540);
		charts.setHgap(6);
		charts.setVgap(6);
		report.setEditable(false);
		report.getStyleClass().add("mono");
		report.setPrefRowCount(22);
		HBox middle = new HBox(8, table, charts);
		VBox body = new VBox(8, title, config, caveat, middle, new Label("Detailed comparison"), report);
		body.setPadding(new Insets(8));
		ScrollPane sp = new ScrollPane(body);
		sp.setFitToWidth(true);
		setCenter(sp);
	}

	private static String f(double v) {
		return String.format(Locale.ROOT, "%.1f", v);
	}

	private static TableColumn<MetricRow, String> col(String name, double w,
			java.util.function.Function<MetricRow, String> fn) {
		TableColumn<MetricRow, String> c = new TableColumn<>(name);
		c.setPrefWidth(w);
		c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(fn.apply(cd.getValue())));
		return c;
	}

	private void runPair() {
		ExperimentPreset.Pair p = pair.getValue();
		ScenarioConfig base = baseScenario.get();
		run.setDisable(true);
		export.setDisable(true);
		progress.setVisible(true);
		title.setText("Running " + p.label() + " ...");
		Thread t = new Thread(() -> {
			try {
				ExperimentRunner.PairResult r = ExperimentRunner.runPairWithRecords(base, p);
				Platform.runLater(() -> show(r));
			} catch (Exception ex) {
				Platform.runLater(() -> {
					title.setText("Experiment failed: " + ex.getMessage());
					run.setDisable(false);
					progress.setVisible(false);
				});
			}
		}, "cleanlanka-experiment");
		t.setDaemon(true);
		t.start();
	}

	private void show(ExperimentPreset.Pair p, PairedComparison c) {
		boolean sens = p == ExperimentPreset.Pair.SENSITIVITY;
		title.setText(sens ? "Sensitivity to initial conditions" : c.title());
		config.setText("Left = " + c.leftLabel() + "    Right = " + c.rightLabel() + "\nConfiguration differences: "
				+ String.join("  |  ", c.configDifferences()) + "\nIdentical external workload: " + c.sameWorkload()
				+ "    First divergence tick: " + (c.firstDivergenceTick() < 0 ? "none" : c.firstDivergenceTick()));
		caveat.setText(c.caveat());
		caveat.setVisible(true);
		table.getItems().setAll(c.metrics());
		report.setText(c.toText());
	}

	private void show(ExperimentRunner.PairResult r) {
		last = r;
		show(r.pair(), r.comparison());
		charts.getChildren().clear();
		addChart(0, 0, "Uncollected waste in neighbourhoods (kg)", MetricSample::uncollectedTotalKg);
		addChart(1, 0, "Collected onto trucks (kg)", MetricSample::collectedTotalKg);
		addChart(0, 1, "Outstanding requests", m -> m.outstandingRequests());
		addChart(1, 1, "Trucks queued at facilities", m -> m.totalQueue());
		addChart(0, 2, "Overflow (kg)", MetricSample::overflowKg);
		addChart(1, 2, "Total travel (km)", MetricSample::totalTravelKm);
		run.setDisable(false);
		export.setDisable(false);
		progress.setVisible(false);
	}

	/** One chart, both runs, therefore identical axes by construction. */
	private void addChart(int col, int row, String name, ToDoubleFunction<MetricSample> f) {
		NumberAxis x = new NumberAxis(0, last.left().scenario().durationMinutes(), 20);
		x.setAutoRanging(false);
		NumberAxis y = new NumberAxis();
		y.setForceZeroInRange(true);
		LineChart<Number, Number> c = new LineChart<>(x, y);
		c.setTitle(name);
		c.setCreateSymbols(false);
		c.setAnimated(false);
		c.setPrefSize(330, 210);
		c.getData().add(series(last.pair().left.code + " (left)", last.left(), f));
		c.getData().add(series(last.pair().right.code + " (right)", last.right(), f));
		charts.add(c, col, row);
	}

	private static XYChart.Series<Number, Number> series(String name, RunRecord r, ToDoubleFunction<MetricSample> f) {
		XYChart.Series<Number, Number> s = new XYChart.Series<>();
		s.setName(name);
		for (MetricSample m : r.metrics()) {
			s.getData().add(new XYChart.Data<>(m.tick(), f.applyAsDouble(m)));
		}
		return s;
	}

	private void exportPair() {
		if (last == null) {
			return;
		}
		ExperimentRunner.PairResult r = last;
		Path dir = Path.of("runs", "compare-" + r.pair().name() + "-seed" + r.left().scenario().seed());
		try {
			RunIO.exportAll(r.left(), dir.resolve("left-" + r.pair().left.code.replace("+", "plus")));
			RunIO.exportAll(r.right(), dir.resolve("right-" + r.pair().right.code.replace("+", "plus")));
			Files.writeString(dir.resolve("comparison.txt"), r.comparison().toText());
			info("Comparison exported to\n" + dir.toAbsolutePath());
		} catch (Exception e) {
			info("Export failed: " + e.getMessage());
		}
	}

	private static void info(String text) {
		Alert a = new Alert(Alert.AlertType.INFORMATION, text);
		a.setHeaderText(null);
		a.showAndWait();
	}

	List<String> describe() {
		return List.of(title.getText());
	}
}

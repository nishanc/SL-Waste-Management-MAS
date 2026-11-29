package lk.cleanlanka.mas.ui;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import lk.cleanlanka.mas.record.MetricSample;

/**
 * Live (or replayed) metric charts. Definitions: docs/METRICS.md. "Delivered" is a
 * facility receipt and is not presented as proof of recycling.
 */
final class MetricsPane extends BorderPane {

	private final Map<String, XYChart.Series<Number, Number>> series = new HashMap<>();
	private final Map<String, LineChart<Number, Number>> charts = new HashMap<>();
	private final GridPane grid = new GridPane();
	private final FlowPane summary = new FlowPane(18, 4);
	private int duration = 120;

	MetricsPane() {
		grid.setHgap(6);
		grid.setVgap(6);
		grid.setPadding(new Insets(6));
		for (int i = 0; i < 2; i++) {
			ColumnConstraints cc = new ColumnConstraints();
			cc.setPercentWidth(50);
			cc.setHgrow(Priority.ALWAYS);
			grid.getColumnConstraints().add(cc);
		}
		String[][] defs = { { "collected", "Collected onto trucks, cumulative (kg)" },
				{ "delivered", "Delivered to facilities, cumulative (kg) - receipt, not proof of recycling" },
				{ "uncollected", "Waste in neighbourhoods and overflow (kg)" },
				{ "requests", "Requests: outstanding count, oldest age and mean wait (min)" },
				{ "travel", "Travel distance per truck (km)" }, { "util", "Truck utilisation (% busy)" },
				{ "queues", "Facility queue length (trucks waiting)" },
				{ "ontrucks", "Waste on trucks incl. broken trucks (kg)" } };
		for (int i = 0; i < defs.length; i++) {
			LineChart<Number, Number> c = chart(defs[i][1]);
			charts.put(defs[i][0], c);
			grid.add(c, i % 2, i / 2);
		}
		summary.setPadding(new Insets(6, 10, 6, 10));
		summary.getStyleClass().add("controls");
		setTop(summary);
		ScrollPane sp = new ScrollPane(grid);
		sp.setFitToWidth(true);
		setCenter(sp);
	}

	void setDuration(int minutes) {
		duration = minutes;
		charts.values().forEach(c -> {
			NumberAxis x = (NumberAxis) c.getXAxis();
			x.setUpperBound(minutes);
			x.setTickUnit(Math.max(10, minutes / 12));
		});
	}

	private LineChart<Number, Number> chart(String title) {
		NumberAxis x = new NumberAxis(0, duration, 10);
		x.setLabel("tick (minute)");
		x.setAutoRanging(false);
		NumberAxis y = new NumberAxis();
		y.setForceZeroInRange(true);
		LineChart<Number, Number> c = new LineChart<>(x, y);
		c.setTitle(title);
		c.setCreateSymbols(false);
		c.setAnimated(false);
		c.setPrefHeight(230);
		c.setMinHeight(200);
		c.setLegendVisible(true);
		return c;
	}

	private XYChart.Series<Number, Number> s(String chart, String name) {
		return series.computeIfAbsent(chart + "|" + name, k -> {
			XYChart.Series<Number, Number> ser = new XYChart.Series<>();
			ser.setName(name);
			charts.get(chart).getData().add(ser);
			return ser;
		});
	}

	void clear() {
		series.clear();
		charts.values().forEach(c -> c.getData().clear());
		summary.getChildren().clear();
	}

	void setAll(List<MetricSample> samples) {
		clear();
		samples.forEach(this::add);
	}

	void add(MetricSample m) {
		int t = m.tick();
		point("collected", "Recyclable", t, m.collectedRecyclableKg());
		point("collected", "Residual", t, m.collectedResidualKg());
		m.deliveredByFacilityKg().forEach((f, v) -> point("delivered", f, t, v));
		point("uncollected", "In neighbourhoods", t, m.uncollectedTotalKg());
		point("uncollected", "Overflow", t, m.overflowKg());
		point("requests", "Outstanding", t, m.outstandingRequests());
		point("requests", "Oldest age (min)", t, m.oldestOutstandingAgeMin());
		point("requests", "Mean wait (min)", t, m.meanWaitMin());
		m.travelKmByTruck().forEach((k, v) -> point("travel", k, t, v));
		m.utilisationByTruck().forEach((k, v) -> point("util", k, t, 100 * v));
		m.facilityQueue().forEach((k, v) -> point("queues", k, t, v));
		point("ontrucks", "On trucks", t, m.onTrucksKg());
		updateSummary(m);
	}

	private void point(String chart, String name, int t, double v) {
		s(chart, name).getData().add(new XYChart.Data<>(t, v));
	}

	private void updateSummary(MetricSample m) {
		summary.getChildren().setAll(
				lbl("Tick %d", m.tick()),
				lbl("Collected %.0f kg (R %.0f / W %.0f)", m.collectedTotalKg(), m.collectedRecyclableKg(),
						m.collectedResidualKg()),
				lbl("Delivered %.0f kg", m.deliveredTotalKg()),
				lbl("Uncollected %.0f kg", m.uncollectedTotalKg()),
				lbl("Overflow %.0f kg (%d nbhd), exposure %.0f kg-min", m.overflowKg(), m.overflowingNeighbourhoods(),
						m.cumulativeOverflowKgMinutes()),
				lbl("Served %d, mean wait %.1f min, max %d", m.servedRequests(), m.meanWaitMin(), m.maxWaitMin()),
				lbl("Outstanding %d (oldest %d min), unserved %d", m.outstandingRequests(), m.oldestOutstandingAgeMin(),
						m.unservedRequests()),
				lbl("Travel %.1f km", m.totalTravelKm()),
				lbl("Mass-balance error %.4f kg", m.massBalanceErrorKg()));
	}

	private static Label lbl(String fmt, Object... args) {
		return new Label(String.format(Locale.ROOT, fmt, args));
	}
}

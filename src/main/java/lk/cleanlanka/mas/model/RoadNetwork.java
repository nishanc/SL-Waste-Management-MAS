package lk.cleanlanka.mas.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;

/**
 * Static road graph shared by all agents as explicit common knowledge (the council map).
 * Distances are kilometres. Shortest paths use Dijkstra with deterministic tie-breaks on
 * node identifiers.
 */
public final class RoadNetwork {

	public record Node(String id, String label, String kind, double x, double y) {
	}

	public record Edge(String from, String to, double km) {
	}

	public record Path(List<String> nodes, double km) {
	}

	private final Map<String, Node> nodes = new LinkedHashMap<>();
	private final List<Edge> edges;
	private final Map<String, List<Edge>> adjacency = new TreeMap<>();
	private final Map<String, Map<String, Path>> allPairs = new HashMap<>();

	public RoadNetwork(List<Node> nodeList, List<Edge> edgeList) {
		for (Node n : nodeList) {
			if (nodes.put(n.id(), n) != null) {
				throw new IllegalArgumentException("Duplicate node " + n.id());
			}
			adjacency.put(n.id(), new ArrayList<>());
		}
		List<Edge> both = new ArrayList<>();
		for (Edge e : edgeList) {
			if (!nodes.containsKey(e.from()) || !nodes.containsKey(e.to())) {
				throw new IllegalArgumentException("Road references unknown node: " + e);
			}
			if (e.km() <= 0) {
				throw new IllegalArgumentException("Road length must be positive: " + e);
			}
			adjacency.get(e.from()).add(e);
			Edge rev = new Edge(e.to(), e.from(), e.km());
			adjacency.get(e.to()).add(rev);
			both.add(e);
		}
		adjacency.values().forEach(l -> l.sort(Comparator.comparing(Edge::to)));
		edges = Collections.unmodifiableList(both);
		for (String id : nodes.keySet()) {
			allPairs.put(id, dijkstra(id));
		}
		for (String id : nodes.keySet()) {
			if (allPairs.get(id).size() != nodes.size()) {
				throw new IllegalArgumentException("Road network is not connected (from " + id + ")");
			}
		}
	}

	private Map<String, Path> dijkstra(String source) {
		Map<String, Double> dist = new HashMap<>();
		Map<String, String> prev = new HashMap<>();
		record QItem(double d, String id) {
		}
		PriorityQueue<QItem> pq = new PriorityQueue<>(
				Comparator.comparingDouble(QItem::d).thenComparing(QItem::id));
		dist.put(source, 0.0);
		pq.add(new QItem(0, source));
		while (!pq.isEmpty()) {
			QItem q = pq.poll();
			if (q.d() > dist.getOrDefault(q.id(), Double.MAX_VALUE) + 1e-12) {
				continue;
			}
			for (Edge e : adjacency.get(q.id())) {
				double nd = q.d() + e.km();
				double old = dist.getOrDefault(e.to(), Double.MAX_VALUE);
				if (nd < old - 1e-12) {
					dist.put(e.to(), nd);
					prev.put(e.to(), q.id());
					pq.add(new QItem(nd, e.to()));
				}
			}
		}
		Map<String, Path> result = new HashMap<>();
		for (Map.Entry<String, Double> en : dist.entrySet()) {
			List<String> p = new ArrayList<>();
			String cur = en.getKey();
			while (cur != null) {
				p.add(cur);
				cur = prev.get(cur);
			}
			Collections.reverse(p);
			result.put(en.getKey(), new Path(List.copyOf(p), en.getValue()));
		}
		return result;
	}

	public Path path(String from, String to) {
		Path p = allPairs.getOrDefault(from, Map.of()).get(to);
		if (p == null) {
			throw new IllegalArgumentException("No path " + from + " -> " + to);
		}
		return p;
	}

	public double km(String from, String to) {
		return path(from, to).km();
	}

	public double edgeKm(String a, String b) {
		for (Edge e : adjacency.getOrDefault(a, List.of())) {
			if (e.to().equals(b)) {
				return e.km();
			}
		}
		throw new IllegalArgumentException("No road " + a + " - " + b);
	}

	public Node node(String id) {
		Node n = nodes.get(id);
		if (n == null) {
			throw new IllegalArgumentException("Unknown node " + id);
		}
		return n;
	}

	public boolean hasNode(String id) {
		return nodes.containsKey(id);
	}

	public Collection<Node> nodes() {
		return Collections.unmodifiableCollection(nodes.values());
	}

	/** Each undirected road once, as configured. */
	public List<Edge> edges() {
		return edges;
	}
}

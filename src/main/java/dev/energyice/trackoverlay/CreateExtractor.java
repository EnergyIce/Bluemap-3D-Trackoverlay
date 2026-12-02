package dev.energyice.trackoverlay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;

import dev.energyice.trackoverlay.model.Snapshots;
import dev.energyice.trackoverlay.model.Snapshots.LiveLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackPath;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Reads Create's global railway state. Must be called on the server thread.
 */
public final class CreateExtractor {

	/**
	 * 16 colors for {@link Train#mapColorIndex}, roughly matching the train sprites of Create's own map integrations.
	 */
	private static final int[] TRAIN_COLORS = {
		0xE0484A, 0xF08A3A, 0xF2C84B, 0x8BC34A,
		0x2EAD5B, 0x2BB3A8, 0x3FA7E0, 0x3D6FD8,
		0x7B5BD6, 0xB25BD6, 0xE05BA8, 0x9C6B4A,
		0xE8E8E8, 0x9AA0A6, 0x5F6368, 0x2B2B2B,
	};

	private CreateExtractor() {}

	/**
	 * A cheap fingerprint of the graph topology. When it changes, the track geometry is re-extracted.
	 */
	public static long trackSignature() {
		long sig = 1;
		for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
			long g = graph.id.hashCode();
			g = g * 31 + graph.getChecksum();
			g = g * 31 + graph.getNodes().size();
			int edges = 0;
			for (TrackNodeLocation loc : graph.getNodes()) {
				Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(graph.locateNode(loc));
				if (conns != null)
					edges += conns.size();
			}
			g = g * 31 + edges;
			g = g * 31 + (graph.color == null ? 0 : graph.color.getRGB());
			sig += g * 0x9E3779B97F4A7C15L; // order independent
		}
		return sig;
	}

	// ------------------------------------------------------------------------------------------------------------
	// Track geometry
	// ------------------------------------------------------------------------------------------------------------

	/**
	 * @param colorOverride fixed RGB color for every network, or {@code null} to use each network's own color
	 */
	public static Map<String, TrackLayer> extractTracks(double sampleSpacing, Integer colorOverride) {
		Map<String, List<TrackPath>> byDim = new HashMap<>();

		for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
			int color = networkColor(graph, colorOverride);
			String graphId = shortId(graph.id);

			// collect each undirected edge once, keyed by node identity
			Map<TrackNode, List<TrackEdge>> adjacency = new IdentityHashMap<>();
			List<TrackEdge> edges = new ArrayList<>();
			for (TrackNodeLocation loc : graph.getNodes()) {
				TrackNode node = graph.locateNode(loc);
				Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(node);
				if (node == null || conns == null)
					continue;
				for (Map.Entry<TrackNode, TrackEdge> entry : conns.entrySet()) {
					TrackEdge edge = entry.getValue();
					if (edge.isInterDimensional())
						continue;
					if (node.getNetId() >= entry.getKey().getNetId())
						continue; // the reverse direction is stored as well
					edges.add(edge);
					adjacency.computeIfAbsent(edge.node1, n -> new ArrayList<>()).add(edge);
					adjacency.computeIfAbsent(edge.node2, n -> new ArrayList<>()).add(edge);
				}
			}

			// merge edges into junction-free chains
			Set<TrackEdge> visited = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
			int chainIndex = 0;
			for (TrackEdge start : edges) {
				if (visited.contains(start))
					continue;
				Deque<Oriented> chain = new ArrayDeque<>();
				chain.add(new Oriented(start, false));
				visited.add(start);
				extend(chain, start.node2, start, adjacency, visited, true);
				extend(chain, start.node1, start, adjacency, visited, false);

				TrackPath path = samplePath(graph, graphId + "-" + chainIndex++, graphId, color, chain, sampleSpacing);
				if (path != null)
					byDim.computeIfAbsent(dimensionOf(start.node1), d -> new ArrayList<>()).add(path);
			}
		}

		Map<String, TrackLayer> result = new LinkedHashMap<>();
		byDim.forEach((dim, paths) -> result.put(dim, new TrackLayer(List.copyOf(paths))));
		return result;
	}

	/** An edge plus whether it is walked from node2 to node1. */
	private record Oriented(TrackEdge edge, boolean reversed) {
		TrackNode from() {
			return reversed ? edge.node2 : edge.node1;
		}

		TrackNode to() {
			return reversed ? edge.node1 : edge.node2;
		}
	}

	private static void extend(Deque<Oriented> chain, TrackNode at, TrackEdge previous,
							   Map<TrackNode, List<TrackEdge>> adjacency, Set<TrackEdge> visited, boolean forward) {
		while (true) {
			List<TrackEdge> here = adjacency.get(at);
			if (here == null || here.size() != 2)
				return; // dead end or junction
			TrackEdge next = here.get(0) == previous ? here.get(1) : here.get(0);
			if (visited.contains(next))
				return; // loop closed
			visited.add(next);
			boolean nextStartsHere = next.node1 == at;
			if (forward) {
				chain.addLast(new Oriented(next, !nextStartsHere));
			} else {
				chain.addFirst(new Oriented(next, nextStartsHere));
			}
			at = nextStartsHere ? next.node2 : next.node1;
			previous = next;
		}
	}

	private static TrackPath samplePath(TrackGraph graph, String id, String graphId, int color, Collection<Oriented> chain,
										double spacing) {
		List<Vec3> points = new ArrayList<>();
		List<Vec3> normals = new ArrayList<>();
		double length = 0;

		for (Oriented o : chain) {
			TrackEdge edge = o.edge();
			double edgeLength = edge.getLength();
			length += edgeLength;
			int segments = edge.isTurn() ? Math.max(2, (int) Math.ceil(edgeLength / spacing)) : 1;
			for (int i = 0; i <= segments; i++) {
				if (i == 0 && !points.isEmpty())
					continue; // shared with the previous edge
				double t = (double) i / segments;
				if (o.reversed())
					t = 1 - t;
				points.add(edge.getPosition(graph, t));
				Vec3 normal = edge.getNormal(graph, t);
				normals.add(normal == null ? new Vec3(0, 1, 0) : normal);
			}
		}

		if (points.size() < 2)
			return null;
		return new TrackPath(id, graphId, color, flatten(points), flatten(normals), length);
	}

	// ------------------------------------------------------------------------------------------------------------
	// Live state
	// ------------------------------------------------------------------------------------------------------------

	public static Map<String, LiveLayer> extractLive(Integer colorOverride) {
		Map<String, List<Snapshots.Train>> trains = new HashMap<>();
		Map<String, List<Snapshots.Signal>> signals = new HashMap<>();
		Map<String, List<Snapshots.Station>> stations = new HashMap<>();

		for (Train train : Create.RAILWAYS.trains.values()) {
			if (train.invalid)
				continue;
			String dim = null;
			List<Snapshots.Carriage> carriages = new ArrayList<>();
			for (Carriage carriage : train.carriages) {
				TravellingPoint lead = carriage.getLeadingPoint();
				TravellingPoint trail = carriage.getTrailingPoint();
				Vec3 front = pointPosition(lead, train.graph);
				Vec3 back = pointPosition(trail, train.graph);
				if (front == null || back == null)
					continue;
				String carriageDim = dimensionOf(lead.node1);
				if (dim == null)
					dim = carriageDim;
				if (!carriageDim.equals(dim))
					continue; // part of the train is on the other side of a portal
				carriages.add(new Snapshots.Carriage(xyz(front), xyz(back)));
			}
			if (dim == null || carriages.isEmpty())
				continue;

			GlobalStation current = train.getCurrentStation();
			GlobalStation destination = train.navigation == null ? null : train.navigation.destination;
			trains.computeIfAbsent(dim, d -> new ArrayList<>()).add(new Snapshots.Train(
				train.id.toString(),
				train.name == null ? "Train" : train.name.getString(),
				TRAIN_COLORS[Math.floorMod(train.mapColorIndex, TRAIN_COLORS.length)],
				train.speed * 20, // blocks per tick -> blocks per second
				train.derailed,
				destination == null ? null : destination.name,
				current == null ? null : current.name,
				List.copyOf(carriages)));
		}

		for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
			String graphId = shortId(graph.id);
			int color = networkColor(graph, colorOverride);

			for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
				Located loc = locate(graph, station);
				if (loc == null)
					continue;
				Train present = station.getPresentTrain();
				stations.computeIfAbsent(loc.dimension, d -> new ArrayList<>()).add(new Snapshots.Station(
					station.id.toString(), station.name, graphId, color, loc.pos.x, loc.pos.y, loc.pos.z,
					present == null || present.name == null ? null : present.name.getString()));
			}

			for (SignalBoundary signal : graph.getPoints(EdgePointType.SIGNAL)) {
				Located loc = locate(graph, signal);
				if (loc == null)
					continue;
				String[] states = {
					String.valueOf(signal.cachedStates.getFirst()),
					String.valueOf(signal.cachedStates.getSecond())
				};
				signals.computeIfAbsent(loc.dimension, d -> new ArrayList<>()).add(new Snapshots.Signal(
					signal.id.toString(), loc.pos.x, loc.pos.y, loc.pos.z, loc.dir.x, loc.dir.z, states));
			}
		}

		Map<String, LiveLayer> result = new HashMap<>();
		Set<String> dims = new java.util.HashSet<>();
		dims.addAll(trains.keySet());
		dims.addAll(signals.keySet());
		dims.addAll(stations.keySet());
		for (String dim : dims)
			result.put(dim, new LiveLayer(
				List.copyOf(trains.getOrDefault(dim, List.of())),
				List.copyOf(signals.getOrDefault(dim, List.of())),
				List.copyOf(stations.getOrDefault(dim, List.of()))));
		return result;
	}

	private record Located(String dimension, Vec3 pos, Vec3 dir) {}

	private static Located locate(TrackGraph graph, TrackEdgePoint point) {
		if (point.edgeLocation == null)
			return null;
		TrackNode n1 = graph.locateNode(point.edgeLocation.getFirst());
		TrackNode n2 = graph.locateNode(point.edgeLocation.getSecond());
		if (n1 == null || n2 == null)
			return null;
		Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(n1);
		TrackEdge edge = conns == null ? null : conns.get(n2);
		if (edge == null)
			return null;
		double length = edge.getLength();
		double t = length <= 0 ? 0 : point.getLocationOn(edge) / length;
		Vec3 pos = edge.getPosition(graph, t);
		Vec3 dir = edge.getDirectionAt(t);
		return new Located(dimensionOf(n1), pos, dir == null ? Vec3.ZERO : dir);
	}

	/** Rail-level position of a bogey point (Create adds one block of normal offset for the bogey anchor). */
	private static Vec3 pointPosition(TravellingPoint point, TrackGraph graph) {
		if (point == null || point.edge == null || point.node1 == null)
			return null;
		double length = point.edge.getLength();
		double t = length <= 0 ? 0 : point.position / length;
		return point.edge.getPosition(graph, t);
	}

	// ------------------------------------------------------------------------------------------------------------

	private static int networkColor(TrackGraph graph, Integer colorOverride) {
		if (colorOverride != null)
			return colorOverride;
		return graph.color == null ? 0x7C57D4 : graph.color.getRGB() & 0xFFFFFF;
	}

	private static String dimensionOf(TrackNode node) {
		ResourceKey<Level> dim = node.getLocation().getDimension();
		return dim == null ? "minecraft:overworld" : dim.location().toString();
	}

	private static String shortId(UUID id) {
		return id.toString().substring(0, 8);
	}

	private static double[] xyz(Vec3 v) {
		return new double[] { v.x, v.y, v.z };
	}

	private static double[] flatten(List<Vec3> list) {
		double[] out = new double[list.size() * 3];
		for (int i = 0; i < list.size(); i++) {
			Vec3 v = list.get(i);
			out[i * 3] = v.x;
			out[i * 3 + 1] = v.y;
			out[i * 3 + 2] = v.z;
		}
		return out;
	}
}

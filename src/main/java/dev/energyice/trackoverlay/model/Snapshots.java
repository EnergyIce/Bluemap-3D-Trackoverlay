package dev.energyice.trackoverlay.model;

import java.util.List;
import java.util.Map;

/**
 * Immutable, Minecraft-free copies of Create's railway state. They are captured on the server thread and can then
 * be handed to other threads (BlueMap marker updates, JSON writing) safely.
 */
public final class Snapshots {

	private Snapshots() {}

	/**
	 * A chain of track edges without junctions, sampled into points.
	 *
	 * @param points  flattened xyz coordinates, rail level
	 * @param normals flattened xyz "up" vectors per point (non-vertical on banked curves)
	 */
	public record TrackPath(String id, String graphId, int color, double[] points, double[] normals, double length) {

		public int pointCount() {
			return points.length / 3;
		}
	}

	public record Station(String id, String name, String graphId, int color, double x, double y, double z,
						  String presentTrain) {}

	/**
	 * @param states signal state per direction (RED, YELLOW, GREEN, INVALID)
	 */
	public record Signal(String id, double x, double y, double z, double dirX, double dirZ, String[] states) {}

	/**
	 * Bogey positions of one carriage, front to back, rail level.
	 */
	public record Carriage(double[] front, double[] back) {}

	public record Train(String id, String name, int color, double speed, boolean derailed, String destination,
						String currentStation, List<Carriage> carriages) {}

	/** Static-ish geometry for one dimension. */
	public record TrackLayer(List<TrackPath> paths) {}

	/** Fast-changing state for one dimension (stations live here because names and present trains change). */
	public record LiveLayer(List<Train> trains, List<Signal> signals, List<Station> stations) {}

	/** Track geometry of every dimension, keyed by dimension id (e.g. {@code minecraft:overworld}). */
	public record TrackSnapshot(long version, Map<String, TrackLayer> dimensions) {}

	public record LiveSnapshot(long timestamp, Map<String, LiveLayer> dimensions) {}
}

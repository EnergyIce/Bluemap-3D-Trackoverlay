/*
 * BlueMap Create Track Overlay - 3D layer
 *
 * Loaded into the BlueMap webapp by the bluemap_trackoverlay mod. It reads the JSON files the mod writes into
 * assets/bluemap_trackoverlay/data/<mapId>/ and renders Create's track graph as real 3D geometry (rails, sleepers,
 * signals and moving train bodies) in the perspective and free-flight views. In the flat view, and when zoomed far
 * out, it hands over to the flat marker overlay (BlueMap line markers) that the mod pushes through the marker API.
 *
 * Optional settings can be provided before this script loads:
 *   window.CreateTrackOverlay = { railColor: "#b8b8b8", far: 800, ... }
 */
(function () {
	"use strict";

	const BASE = "assets/bluemap_trackoverlay/";
	const TRACK_SET = "create-tracks";
	const TRAIN_SET = "create-trains";

	const CONFIG = Object.assign({
		liveInterval: 1000,      // ms between live.json polls
		far: 700,                // camera distance above which the flat line markers take over in 3D views
		railColor: "network",    // "network" (tinted by network color) or any CSS color
		sleeperColor: "#6b4f3a",
		gauge: 0.44,             // distance of each rail from the track center
		railWidth: 0.12,
		railHeight: 0.12,
		sleeperSpacing: 0.6,
		sleeperLength: 1.3,      // across the track
		sleeperWidth: 0.28,      // along the track
		sleeperHeight: 0.12,
		baseOffset: 0.02,        // lift above the track position to avoid z-fighting with the rendered blocks
		carriageWidth: 2.0,
		carriageHeight: 2.2,
		carriageOverhang: 1.0,
		signals: true,
		trains: true,
		chunkSize: 256,
	}, window.CreateTrackOverlay || {});

	const SIGNAL_COLORS = {RED: "#ff3b30", YELLOW: "#ffcc00", GREEN: "#34c759"};
	const LIGHT = normalize3([0.35, 1.0, 0.25]);

	function normalize3(v) {
		const l = Math.hypot(v[0], v[1], v[2]) || 1;
		return [v[0] / l, v[1] / l, v[2] / l];
	}

	function shade(nx, ny, nz) {
		return 0.5 + 0.5 * Math.max(0, nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2]);
	}

	function noPick(object) {
		object.traverse(o => o.raycast = () => {});
		return object;
	}

	/** Collects quads with baked lighting into flat arrays, relative to an origin. */
	class GeometryBuilder {
		constructor(origin) {
			this.origin = origin;
			this.positions = [];
			this.colors = [];
			this.indices = [];
		}

		get vertexCount() {
			return this.positions.length / 3;
		}

		/** a,b,c,d counter-clockwise corners (world space), n face normal, rgb base color */
		quad(a, b, c, d, n, rgb) {
			const s = shade(n[0], n[1], n[2]);
			const i = this.vertexCount;
			for (const p of [a, b, c, d]) {
				this.positions.push(p[0] - this.origin[0], p[1] - this.origin[1], p[2] - this.origin[2]);
				this.colors.push(rgb[0] * s, rgb[1] * s, rgb[2] * s);
			}
			this.indices.push(i, i + 1, i + 2, i, i + 2, i + 3);
		}

		/** Oriented box without bottom face. center at the bottom middle; t along, u up, s side (unit vectors). */
		box(center, t, u, s, length, height, width, rgb) {
			const hl = length / 2, hw = width / 2;
			const corner = (a, b, c) => [
				center[0] + t[0] * a + u[0] * b + s[0] * c,
				center[1] + t[1] * a + u[1] * b + s[1] * c,
				center[2] + t[2] * a + u[2] * b + s[2] * c,
			];
			const p000 = corner(-hl, 0, -hw), p100 = corner(hl, 0, -hw), p010 = corner(-hl, height, -hw), p110 = corner(hl, height, -hw);
			const p001 = corner(-hl, 0, hw), p101 = corner(hl, 0, hw), p011 = corner(-hl, height, hw), p111 = corner(hl, height, hw);
			const neg = v => [-v[0], -v[1], -v[2]];
			this.quad(p010, p011, p111, p110, u, rgb);        // top
			this.quad(p001, p101, p111, p011, s, rgb);        // side +
			this.quad(p100, p000, p010, p110, neg(s), rgb);   // side -
			this.quad(p101, p100, p110, p111, t, rgb);        // front
			this.quad(p000, p001, p011, p010, neg(t), rgb);   // back
		}

		build(THREE) {
			const geometry = new THREE.BufferGeometry();
			geometry.setAttribute("position", new THREE.Float32BufferAttribute(this.positions, 3));
			geometry.setAttribute("color", new THREE.Float32BufferAttribute(this.colors, 3));
			geometry.setIndex(this.vertexCount > 65535
				? new THREE.Uint32BufferAttribute(this.indices, 1)
				: new THREE.Uint16BufferAttribute(this.indices, 1));
			geometry.computeBoundingSphere();
			return geometry;
		}
	}

	class TrackOverlay3D {

		constructor(app) {
			this.app = app;
			this.viewer = app.mapViewer;
			this.THREE = window.BlueMap.Three;
			const THREE = this.THREE;

			this.trackGroup = new THREE.Group();
			this.trackGroup.name = "create-track-overlay-3d";
			this.signalGroup = new THREE.Group();
			this.trackGroup.add(this.signalGroup);
			this.trainGroup = new THREE.Group();
			this.trainGroup.name = "create-train-overlay-3d";

			this.trackMaterial = new THREE.MeshBasicMaterial({vertexColors: true, side: THREE.DoubleSide});
			this.trainGeometry = this.createUnitCarriage();
			this.trainMaterials = new Map();

			this.mapId = null;
			this.trackVersion = null;
			this.signalKey = "";
			this.trains = new Map();     // id -> {meshes: [], from: [], to: [], start}
			this.active3d = false;
			this.fetching = false;

			this.app.events.addEventListener("bluemapRenderFrame", () => this.onFrame());
			this.app.events.addEventListener("bluemapMapChanged", () => this.reset());

			setInterval(() => this.poll(), CONFIG.liveInterval);
			setInterval(() => this.syncVisibility(), 250);
			this.poll();
		}

		// ------------------------------------------------------------------------------------------------------
		// Data
		// ------------------------------------------------------------------------------------------------------

		dataUrl(file) {
			return `${BASE}data/${encodeURIComponent(this.mapId)}/${file}?t=${Date.now()}`;
		}

		async fetchJson(file) {
			const response = await fetch(this.dataUrl(file), {cache: "no-store"});
			if (!response.ok) throw new Error(`${file}: HTTP ${response.status}`);
			return response.json();
		}

		reset() {
			this.clearGroup(this.trackGroup, [this.signalGroup]);
			this.clearGroup(this.signalGroup);
			for (const id of [...this.trains.keys()]) this.removeTrain(id);
			this.mapId = null;
			this.trackVersion = null;
			this.signalKey = "";
		}

		async poll() {
			const map = this.viewer.map;
			if (!map || this.fetching) return;
			if (this.mapId !== map.data.id) {
				this.reset();
				this.mapId = map.data.id;
			}

			this.fetching = true;
			const mapId = this.mapId;
			try {
				const live = await this.fetchJson("live.json");
				if (mapId !== this.mapId) return;
				if (live.trackVersion !== this.trackVersion) {
					const tracks = await this.fetchJson("tracks.json");
					if (mapId !== this.mapId) return;
					this.buildTracks(tracks);
					this.trackVersion = live.trackVersion;
				}
				if (CONFIG.signals) this.updateSignals(live.signals || []);
				if (CONFIG.trains) this.updateTrains(live.trains || []);
				this.viewer.redraw();
			} catch (e) {
				// no data for this map (yet), or the server is not running the mod
			} finally {
				this.fetching = false;
			}
		}

		// ------------------------------------------------------------------------------------------------------
		// Tracks
		// ------------------------------------------------------------------------------------------------------

		buildTracks(data) {
			const THREE = this.THREE;
			this.clearGroup(this.trackGroup, [this.signalGroup]);

			const sleeperRgb = new THREE.Color(CONFIG.sleeperColor).toArray();
			const fixedRail = CONFIG.railColor !== "network" ? new THREE.Color(CONFIG.railColor).toArray() : null;
			const steel = new THREE.Color("#a7a9ac");
			const chunks = new Map();

			for (const path of data.paths || []) {
				const pts = path.points;
				if (!pts || pts.length < 6) continue;
				const cx = Math.floor(pts[0] / CONFIG.chunkSize), cz = Math.floor(pts[2] / CONFIG.chunkSize);
				const key = cx + "," + cz;
				let builder = chunks.get(key);
				if (!builder) {
					builder = new GeometryBuilder([cx * CONFIG.chunkSize, Math.round(pts[1]), cz * CONFIG.chunkSize]);
					chunks.set(key, builder);
				}
				const railRgb = fixedRail || steel.clone().lerp(new THREE.Color(path.color), 0.45).toArray();
				this.addTrackPath(builder, pts, path.normals, railRgb, sleeperRgb);
			}

			for (const builder of chunks.values()) {
				const mesh = new THREE.Mesh(builder.build(THREE), this.trackMaterial);
				mesh.position.set(builder.origin[0], builder.origin[1], builder.origin[2]);
				mesh.matrixAutoUpdate = false;
				mesh.updateMatrix();
				this.trackGroup.add(noPick(mesh));
			}
		}

		addTrackPath(builder, pts, normals, railRgb, sleeperRgb) {
			const n = pts.length / 3;
			const P = i => [pts[i * 3], pts[i * 3 + 1] + CONFIG.baseOffset, pts[i * 3 + 2]];
			const frames = [];
			for (let i = 0; i < n; i++) {
				const a = P(Math.max(0, i - 1)), b = P(Math.min(n - 1, i + 1));
				const t = normalize3([b[0] - a[0], b[1] - a[1], b[2] - a[2]]);
				let u = normals ? normalize3([normals[i * 3], normals[i * 3 + 1], normals[i * 3 + 2]]) : [0, 1, 0];
				// side = t x u, then re-orthogonalize up
				let s = normalize3([t[1] * u[2] - t[2] * u[1], t[2] * u[0] - t[0] * u[2], t[0] * u[1] - t[1] * u[0]]);
				u = normalize3([s[1] * t[2] - s[2] * t[1], s[2] * t[0] - s[0] * t[2], s[0] * t[1] - s[1] * t[0]]);
				frames.push({p: P(i), t, u, s});
			}

			// rails: extruded box profile along the path
			const H = CONFIG.sleeperHeight, h = CONFIG.railHeight, hw = CONFIG.railWidth / 2;
			for (const side of [-1, 1]) {
				const off = side * CONFIG.gauge;
				const at = (f, so, uo) => [
					f.p[0] + f.s[0] * so + f.u[0] * uo,
					f.p[1] + f.s[1] * so + f.u[1] * uo,
					f.p[2] + f.s[2] * so + f.u[2] * uo,
				];
				for (let i = 0; i < n - 1; i++) {
					const f0 = frames[i], f1 = frames[i + 1];
					const top0a = at(f0, off - hw, H + h), top0b = at(f0, off + hw, H + h);
					const top1a = at(f1, off - hw, H + h), top1b = at(f1, off + hw, H + h);
					const bot0a = at(f0, off - hw, H), bot0b = at(f0, off + hw, H);
					const bot1a = at(f1, off - hw, H), bot1b = at(f1, off + hw, H);
					builder.quad(top0a, top0b, top1b, top1a, f0.u, railRgb);
					builder.quad(bot0b, bot1b, top1b, top0b, f0.s, railRgb);
					builder.quad(bot1a, bot0a, top0a, top1a, [-f0.s[0], -f0.s[1], -f0.s[2]], railRgb);
				}
			}

			// sleepers: evenly spaced along the arc length
			let carry = CONFIG.sleeperSpacing / 2;
			for (let i = 0; i < n - 1; i++) {
				const f0 = frames[i], f1 = frames[i + 1];
				const seg = Math.hypot(f1.p[0] - f0.p[0], f1.p[1] - f0.p[1], f1.p[2] - f0.p[2]);
				let d = carry;
				while (d <= seg) {
					const k = seg > 0 ? d / seg : 0;
					const lerp = (a, b) => [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k];
					const t = normalize3(lerp(f0.t, f1.t)), u = normalize3(lerp(f0.u, f1.u)), s = normalize3(lerp(f0.s, f1.s));
					builder.box(lerp(f0.p, f1.p), t, u, s, CONFIG.sleeperWidth, CONFIG.sleeperHeight, CONFIG.sleeperLength, sleeperRgb);
					d += CONFIG.sleeperSpacing;
				}
				carry = d - seg;
			}
		}

		// ------------------------------------------------------------------------------------------------------
		// Signals
		// ------------------------------------------------------------------------------------------------------

		updateSignals(signals) {
			const key = signals.map(s => s.id + s.states.join()).join("|");
			if (key === this.signalKey) return;
			this.signalKey = key;
			this.clearGroup(this.signalGroup);
			if (signals.length === 0) return;

			const THREE = this.THREE;
			const origin = signals[0].pos.map(Math.round);
			const builder = new GeometryBuilder(origin);
			const pole = new THREE.Color("#3a3f44").toArray();
			const up = [0, 1, 0];

			for (const signal of signals) {
				const [x, y, z] = signal.pos;
				const t = normalize3([signal.dir[0], 0, signal.dir[1]]);
				if (!isFinite(t[0]) || (t[0] === 0 && t[2] === 0)) continue;
				const s = [-t[2], 0, t[0]];
				signal.states.forEach((state, i) => {
					const color = SIGNAL_COLORS[state];
					if (!color) return;
					const side = i === 0 ? 1 : -1;
					const base = [x + s[0] * side * 1.1, y, z + s[2] * side * 1.1];
					builder.box(base, t, up, s, 0.15, 2.2, 0.15, pole);
					builder.box([base[0], y + 2.2, base[2]], t, up, s, 0.4, 0.55, 0.4, new THREE.Color(color).toArray());
				});
			}

			const mesh = new THREE.Mesh(builder.build(THREE), this.trackMaterial);
			mesh.position.set(origin[0], origin[1], origin[2]);
			this.signalGroup.add(noPick(mesh));
		}

		// ------------------------------------------------------------------------------------------------------
		// Trains
		// ------------------------------------------------------------------------------------------------------

		createUnitCarriage() {
			// a 1x1x1 box from y=0..1, centered on x/z, with baked shading; colored by the material
			const builder = new GeometryBuilder([0, 0, 0]);
			const white = [1, 1, 1];
			builder.box([0, 0, 0], [1, 0, 0], [0, 1, 0], [0, 0, 1], 1, 1, 1, white);
			return builder.build(this.THREE);
		}

		trainMaterial(color) {
			let material = this.trainMaterials.get(color);
			if (!material) {
				material = new this.THREE.MeshBasicMaterial({
					vertexColors: true,
					side: this.THREE.DoubleSide,
					color: new this.THREE.Color(color),
				});
				this.trainMaterials.set(color, material);
			}
			return material;
		}

		updateTrains(list) {
			const now = performance.now();
			const seen = new Set();
			for (const data of list) {
				seen.add(data.id);
				let train = this.trains.get(data.id);
				if (!train) {
					train = {meshes: [], from: null, to: null, start: now};
					this.trains.set(data.id, train);
				}
				const target = data.carriages.map(c => c.slice());
				const current = train.to ? this.interpolate(train, now) : target;
				train.from = current.length === target.length ? current : target;
				train.to = target;
				train.start = now;

				const material = this.trainMaterial(data.color);
				while (train.meshes.length < target.length) {
					const mesh = noPick(new this.THREE.Mesh(this.trainGeometry, material));
					train.meshes.push(mesh);
					this.trainGroup.add(mesh);
				}
				while (train.meshes.length > target.length) this.trainGroup.remove(train.meshes.pop());
				for (const mesh of train.meshes) mesh.material = material;
			}
			for (const id of [...this.trains.keys()]) if (!seen.has(id)) this.removeTrain(id);
			this.placeTrains(now);
		}

		removeTrain(id) {
			const train = this.trains.get(id);
			if (!train) return;
			for (const mesh of train.meshes) this.trainGroup.remove(mesh);
			this.trains.delete(id);
		}

		interpolate(train, now) {
			const k = Math.min(1, (now - train.start) / CONFIG.liveInterval);
			return train.to.map((c, i) => {
				const f = train.from[i] || c;
				return c.map((v, j) => f[j] + (v - f[j]) * k);
			});
		}

		placeTrains(now) {
			const THREE = this.THREE;
			const X = new THREE.Vector3(1, 0, 0), dir = new THREE.Vector3();
			let moving = false;
			for (const train of this.trains.values()) {
				const carriages = this.interpolate(train, now);
				if (now - train.start < CONFIG.liveInterval) moving = true;
				carriages.forEach((c, i) => {
					const mesh = train.meshes[i];
					if (!mesh) return;
					dir.set(c[0] - c[3], c[1] - c[4], c[2] - c[5]);
					const span = dir.length();
					if (span > 1e-4) dir.divideScalar(span); else dir.set(1, 0, 0);
					mesh.position.set((c[0] + c[3]) / 2, (c[1] + c[4]) / 2 + 0.45, (c[2] + c[5]) / 2);
					mesh.quaternion.setFromUnitVectors(X, dir);
					mesh.scale.set(Math.max(1.5, span + 2 * CONFIG.carriageOverhang), CONFIG.carriageHeight, CONFIG.carriageWidth);
				});
			}
			return moving;
		}

		// ------------------------------------------------------------------------------------------------------
		// Rendering / view handling
		// ------------------------------------------------------------------------------------------------------

		onFrame() {
			if (this.trains.size === 0 || !this.active3d) return;
			if (this.placeTrains(performance.now())) this.viewer.redraw();
		}

		/** Parent our groups to the server marker sets, so the marker menu toggles both overlays together. */
		attach(group, setId) {
			const root = this.viewer.markers;
			const target = root.markerSets.get(setId) || root;
			if (group.parent !== target) {
				if (group.parent) group.parent.remove(group);
				target.add(group);
			}
		}

		syncVisibility() {
			if (!this.viewer.map) return;
			this.attach(this.trackGroup, TRACK_SET);
			this.attach(this.trainGroup, TRAIN_SET);

			const state = this.app.appState.controls.state;
			const distance = this.viewer.controlsManager.distance;
			const show3d = state !== "flat" && (state === "free" || distance < CONFIG.far);
			const changed = show3d !== this.active3d;
			this.active3d = show3d;

			this.trackGroup.visible = show3d;
			this.trainGroup.visible = show3d && CONFIG.trains;

			// line markers of the flat overlay are drawn without depth test: hide them while the 3D overlay is shown
			for (const setId of [TRACK_SET, TRAIN_SET]) {
				const set = this.viewer.markers.markerSets.get(setId);
				if (!set) continue;
				for (const marker of set.markers.values()) {
					if (marker.data && marker.data.type === "line" && marker.visible === show3d) {
						marker.visible = !show3d;
					}
				}
			}
			if (changed) this.viewer.redraw();
		}

		clearGroup(group, keep = []) {
			for (const child of [...group.children]) {
				if (keep.includes(child)) continue;
				group.remove(child);
				if (child.geometry && child.geometry !== this.trainGeometry) child.geometry.dispose();
			}
		}
	}

	function boot(attempt = 0) {
		const app = window.bluemap;
		if (app && app.mapViewer && app.mapViewer.markers && window.BlueMap && window.BlueMap.Three) {
			window.createTrackOverlay = new TrackOverlay3D(app);
			return;
		}
		if (attempt < 240) setTimeout(() => boot(attempt + 1), 250);
		else console.warn("[Create Track Overlay] BlueMap webapp not found, 3D overlay disabled.");
	}

	boot();
})();

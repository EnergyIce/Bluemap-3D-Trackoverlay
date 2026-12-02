/*
 * BlueMap Create Track Overlay - web layers
 *
 * Loaded into the BlueMap webapp by the bluemap_trackoverlay mod. It reads the JSON files the mod writes into
 * assets/bluemap_trackoverlay/data/<mapId>/ and draws Create's track graph in the style of Create's own train map on
 * Xaero's / JourneyMap: every element in its assigned color with a raised, darker side face and a border in a deep
 * shade of the same color (never black).
 *
 *  - flat view:        pixel-art tiles (one texel per half block by default), pixel sprites for trains and signals
 *  - perspective/free: a 3D interpretation - colored track beds with borders, rails, sleepers, outlined train cars
 *  - zoomed far out:   the BlueMap line markers the mod pushes (border line + main line) take over
 *
 * Optional settings can be provided before this script loads:
 *   window.CreateTrackOverlay = { pixelScale: 2, flatFar: 1000, far: 700, ... }
 */
(function () {
	"use strict";

	const BASE = "assets/bluemap_trackoverlay/";
	const TRACK_SET = "create-tracks";
	const TRAIN_SET = "create-trains";
	const BORDER_SUFFIX = "-border";

	const CONFIG = Object.assign({
		liveInterval: 1000,      // ms between live.json polls
		flatFar: 1000,           // flat view: camera distance above which the line markers take over
		far: 700,                // 3D views: camera distance above which the line markers take over
		pixelScale: 2,           // flat view: map pixels per block
		tileBlocks: 128,         // flat view: blocks per texture tile
		signals: true,
		trains: true,
		// 3D look
		bedWidth: 1.0,
		borderWidth: 0.28,
		railGauge: 0.3,
		sleeperSpacing: 0.6,
		carriageWidth: 1.9,
		carriageHeight: 2.0,
		carriageOverhang: 1.0,
	}, window.CreateTrackOverlay || {});

	const SIGNAL_COLORS = {RED: "#e8413c", YELLOW: "#f2c230", GREEN: "#3cc25a"};

	// ----------------------------------------------------------------------------------------------------------
	// Colors - mirrors dev.energyice.trackoverlay.model.Palette
	// ----------------------------------------------------------------------------------------------------------

	function hexToRgb(hex) {
		const v = parseInt(String(hex).replace("#", ""), 16);
		return [(v >> 16) & 255, (v >> 8) & 255, v & 255];
	}

	function rgbToHsl([r, g, b]) {
		r /= 255; g /= 255; b /= 255;
		const max = Math.max(r, g, b), min = Math.min(r, g, b);
		let h = 0, s = 0;
		const l = (max + min) / 2;
		if (max !== min) {
			const d = max - min;
			s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
			if (max === r) h = (g - b) / d + (g < b ? 6 : 0);
			else if (max === g) h = (b - r) / d + 2;
			else h = (r - g) / d + 4;
			h /= 6;
		}
		return [h, s, l];
	}

	function hslToRgb(h, s, l) {
		l = Math.min(1, Math.max(0, l));
		s = Math.min(1, Math.max(0, s));
		if (s === 0) return [l, l, l].map(v => Math.round(v * 255));
		const hue = (p, q, t) => {
			if (t < 0) t += 1;
			if (t > 1) t -= 1;
			if (t < 1 / 6) return p + (q - p) * 6 * t;
			if (t < 1 / 2) return q;
			if (t < 2 / 3) return p + (q - p) * (2 / 3 - t) * 6;
			return p;
		};
		const q = l < 0.5 ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
		return [hue(p, q, h + 1 / 3), hue(p, q, h), hue(p, q, h - 1 / 3)].map(v => Math.round(v * 255));
	}

	const paletteCache = new Map();

	/** main, light, side, shadow, outline as [r,g,b] (0-255) and as css strings */
	function palette(hex) {
		let p = paletteCache.get(hex);
		if (p) return p;
		const main = hexToRgb(hex);
		const [h, s, l] = rgbToHsl(main);
		p = {
			main,
			light: hslToRgb(h, s, l + (1 - l) * 0.35),
			side: hslToRgb(h, s, l * 0.70),
			shadow: hslToRgb(h, s, l * 0.55),
			outline: hslToRgb(h, s * 0.85, Math.max(0.08, l * 0.38)),
		};
		p.css = {};
		for (const k of ["main", "light", "side", "shadow", "outline"]) p.css[k] = `rgb(${p[k].join(",")})`;
		paletteCache.set(hex, p);
		return p;
	}

	function noPick(object) {
		object.traverse(o => o.raycast = () => {});
		return object;
	}

	function normalize3(v) {
		const l = Math.hypot(v[0], v[1], v[2]) || 1;
		return [v[0] / l, v[1] / l, v[2] / l];
	}

	// ----------------------------------------------------------------------------------------------------------
	// Flat view: pixel-art track raster (after Create's TrainMapManager, with colored borders)
	// ----------------------------------------------------------------------------------------------------------

	const EMPTY = 0, OUTLINE = 1, SIDE = 2, CORE = 3;

	class PixelRaster {

		constructor(scale, tileBlocks) {
			this.s = scale;
			this.N = tileBlocks * scale;
			this.tiles = new Map();
			this.palettes = [];
			this.paletteIds = new Map();
		}

		paletteId(hex) {
			let id = this.paletteIds.get(hex);
			if (id === undefined) {
				id = this.palettes.length;
				this.palettes.push(palette(hex));
				this.paletteIds.set(hex, id);
			}
			return id;
		}

		tile(cx, cz, create) {
			const tx = Math.floor(cx / this.N), tz = Math.floor(cz / this.N);
			const key = tx + "," + tz;
			let t = this.tiles.get(key);
			if (!t && create) {
				const n = this.N * this.N;
				t = {
					tx, tz, maxY: -Infinity,
					kind: new Uint8Array(n), pal: new Uint16Array(n), height: new Float32Array(n),
					owner: new Uint32Array(n), shade: new Uint8Array(n),
				};
				this.tiles.set(key, t);
			}
			return t;
		}

		index(t, cx, cz) {
			return (cz - t.tz * this.N) * this.N + (cx - t.tx * this.N);
		}

		/** Rasterizes one path. Paths must be drawn from low to high. */
		drawPath(pathNo, points, paletteId) {
			const s = this.s, key = (x, z) => x * 4194304 + z; // exact for |coords| < 2^21
			const unkey = k => {
				const z = ((k % 4194304) + 4194304) % 4194304;
				const zz = z >= 2097152 ? z - 4194304 : z;
				return [Math.round((k - zz) / 4194304), zz];
			};

			// core: a block-wide brush along the line (Bresenham in map-pixel space)
			const core = new Map();
			const n = points.length / 3;
			const cell = i => [Math.floor((points[i * 3] - 0.5) * s), points[i * 3 + 1], Math.floor((points[i * 3 + 2] - 0.5) * s)];
			let [x0, y0, z0] = cell(0);
			const stamp = (x, z, y) => {
				for (let dx = 0; dx < s; dx++) for (let dz = 0; dz < s; dz++) {
					const k = key(x + dx, z + dz);
					const prev = core.get(k);
					if (prev === undefined || y > prev) core.set(k, y);
				}
			};
			stamp(x0, z0, y0);
			for (let i = 1; i < n; i++) {
				const [x1, y1, z1] = cell(i);
				const dx = Math.abs(x1 - x0), dz = Math.abs(z1 - z0), sx = x0 < x1 ? 1 : -1, sz = z0 < z1 ? 1 : -1;
				const steps = Math.max(dx, dz) || 1;
				let err = dx - dz, x = x0, z = z0, step = 0;
				while (x !== x1 || z !== z1) {
					const e2 = 2 * err;
					if (e2 > -dz) { err -= dz; x += sx; }
					if (e2 < dx) { err += dx; z += sz; }
					step++;
					stamp(x, z, y0 + (y1 - y0) * Math.min(1, step / steps));
				}
				x0 = x1; y0 = y1; z0 = z1;
			}

			// side: the darker face below (south of) the surface, which gives the raised look
			const sideDepth = Math.max(1, Math.round(s / 2));
			const side = new Map();
			for (const [k, y] of core) {
				const [x, z] = unkey(k);
				for (let d = 1; d <= sideDepth; d++) {
					const kk = key(x, z + d);
					if (!core.has(kk) && !side.has(kk)) side.set(kk, y);
				}
			}

			// outline: a ring around surface and side, in a deep shade of the same color
			const ring = Math.max(1, Math.round(s / 2));
			const outline = new Map();
			for (const source of [core, side]) for (const [k, y] of source) {
				const [x, z] = unkey(k);
				for (let dx = -ring; dx <= ring; dx++) for (let dz = -ring; dz <= ring; dz++) {
					if (Math.abs(dx) + Math.abs(dz) > ring) continue;
					const kk = key(x + dx, z + dz);
					if (!core.has(kk) && !side.has(kk) && !outline.has(kk)) outline.set(kk, y);
				}
			}

			const collisions = [];
			const owner = pathNo + 1;
			const write = (k, kind, y) => {
				const [x, z] = unkey(k);
				const t = this.tile(x, z, true), i = this.index(t, x, z);
				const existing = t.kind[i], eh = t.height[i];
				let ok;
				if (existing === EMPTY) ok = true;
				else if (t.owner[i] === owner) ok = kind > existing;
				else if (y > eh + 1.5) { // passing over a lower track: bridge
					ok = true;
					if (existing >= SIDE) collisions.push([x, z, y]);
				} else if (y < eh - 1.5) ok = false;
				else ok = kind > existing; // same level: junctions merge, borders never cover surfaces
				if (!ok) return;
				t.kind[i] = kind; t.height[i] = y; t.pal[i] = paletteId; t.owner[i] = owner; t.shade[i] = 0;
				if (y > t.maxY) t.maxY = y;
			};
			for (const [k, y] of outline) write(k, OUTLINE, y);
			for (const [k, y] of side) write(k, SIDE, y);
			for (const [k, y] of core) write(k, CORE, y);

			// shadow under bridges
			const r = s + 1;
			for (const [x, z, y] of collisions) {
				for (let dx = -r; dx <= r; dx++) for (let dz = -r; dz <= r; dz++) {
					const t = this.tile(x + dx, z + dz, false);
					if (!t) continue;
					const i = this.index(t, x + dx, z + dz);
					if (t.kind[i] >= SIDE && t.height[i] < y - 1.5) t.shade[i] = 1;
				}
			}
		}

		toCanvas(t) {
			const canvas = document.createElement("canvas");
			canvas.width = canvas.height = this.N;
			const ctx = canvas.getContext("2d");
			const image = ctx.createImageData(this.N, this.N);
			const d = image.data;
			for (let i = 0; i < t.kind.length; i++) {
				const kind = t.kind[i];
				if (kind === EMPTY) continue;
				const p = this.palettes[t.pal[i]];
				const shaded = t.shade[i] === 1;
				const c = kind === OUTLINE ? p.outline
					: kind === SIDE ? (shaded ? p.shadow : p.side)
						: (shaded ? p.side : p.main);
				d[i * 4] = c[0]; d[i * 4 + 1] = c[1]; d[i * 4 + 2] = c[2]; d[i * 4 + 3] = 255;
			}
			ctx.putImageData(image, 0, 0);
			return canvas;
		}
	}

	// ----------------------------------------------------------------------------------------------------------
	// Flat view: pixel sprites
	// ----------------------------------------------------------------------------------------------------------

	/** Draws cells {x, z, color} into a canvas, returns the canvas and the pixel position of cell (0,0). */
	function spriteCanvas(cells) {
		let minX = Infinity, minZ = Infinity, maxX = -Infinity, maxZ = -Infinity;
		for (const c of cells.values()) {
			minX = Math.min(minX, c.x); maxX = Math.max(maxX, c.x);
			minZ = Math.min(minZ, c.z); maxZ = Math.max(maxZ, c.z);
		}
		const canvas = document.createElement("canvas");
		canvas.width = maxX - minX + 1;
		canvas.height = maxZ - minZ + 1;
		const ctx = canvas.getContext("2d");
		const image = ctx.createImageData(canvas.width, canvas.height);
		for (const c of cells.values()) {
			const i = ((c.z - minZ) * canvas.width + (c.x - minX)) * 4;
			image.data[i] = c.color[0]; image.data[i + 1] = c.color[1]; image.data[i + 2] = c.color[2]; image.data[i + 3] = 255;
		}
		ctx.putImageData(image, 0, 0);
		return {canvas, originX: -minX, originZ: -minZ};
	}

	function withOutline(cells, color) {
		const out = new Map(cells);
		for (const c of cells.values()) for (let dx = -1; dx <= 1; dx++) for (let dz = -1; dz <= 1; dz++) {
			const k = (c.x + dx) + "," + (c.z + dz);
			if (!out.has(k)) out.set(k, {x: c.x + dx, z: c.z + dz, color});
		}
		return out;
	}

	/**
	 * A carriage seen from above at an oblique angle, like Create's map sprites: a light roof, a body in the train
	 * color with a row of windows, a darker bottom edge and a border in a deep shade of the train color.
	 * The footprint is centered on the cell corner (0,0); the body is extruded towards -z (up on screen).
	 */
	function carriageSprite(p, angle, lengthCells, widthCells, heightCells) {
		const dx = Math.cos(angle), dz = Math.sin(angle);
		const hl = lengthCells / 2, hw = widthCells / 2, R = Math.ceil(hl + hw) + 1;
		const footprint = new Set();
		for (let x = -R; x <= R; x++) for (let z = -R; z <= R; z++) {
			const cx = x + 0.5, cz = z + 0.5;
			if (Math.abs(cx * dx + cz * dz) <= hl && Math.abs(-cx * dz + cz * dx) <= hw) footprint.add(x + "," + z);
		}
		const cells = new Map();
		const top = new Set([...footprint].map(k => {
			const [x, z] = k.split(",").map(Number);
			return x + "," + (z - heightCells);
		}));
		for (let v = heightCells; v >= 0; v--) {
			for (const k of footprint) {
				const [x, z] = k.split(",").map(Number);
				const zz = z - v, kk = x + "," + zz;
				if (cells.has(kk)) continue;
				let color;
				if (top.has(kk)) color = p.light;
				else {
					// depth below the roof edge
					let depth = 1;
					while (depth < heightCells && !top.has(x + "," + (zz - depth))) depth++;
					if (depth >= heightCells || v === 0) color = p.side;
					else color = (depth === 1 && ((x & 1) === 0)) ? p.light : p.main;
				}
				cells.set(kk, {x, z: zz, color});
			}
		}
		return spriteCanvas(withOutline(cells, p.outline));
	}

	/** A square lamp centered on the cell corner (0,0). */
	function lampSprite(p, size) {
		const cells = new Map(), lo = -Math.floor(size / 2), hi = lo + size - 1;
		for (let x = lo; x <= hi; x++) for (let z = lo; z <= hi; z++) {
			const color = (x === lo && z === lo && size > 1) ? p.light : (z === hi && size > 1 ? p.side : p.main);
			cells.set(x + "," + z, {x, z, color});
		}
		return spriteCanvas(withOutline(cells, p.outline));
	}

	// ----------------------------------------------------------------------------------------------------------
	// 3D view: geometry helpers
	// ----------------------------------------------------------------------------------------------------------

	/** Collects colored quads (flat palette colors, no lighting) relative to an origin. */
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

		quad(a, b, c, d, color) {
			const i = this.vertexCount;
			for (const p of [a, b, c, d]) {
				this.positions.push(p[0] - this.origin[0], p[1] - this.origin[1], p[2] - this.origin[2]);
				this.colors.push(color[0], color[1], color[2]);
			}
			this.indices.push(i, i + 1, i + 2, i, i + 2, i + 3);
		}

		/** Oriented box without bottom face; center at the bottom middle; t along, u up, s side (unit vectors). */
		box(center, t, u, s, length, height, width, top, sides, ends = sides) {
			const hl = length / 2, hw = width / 2;
			const corner = (a, b, c) => [
				center[0] + t[0] * a + u[0] * b + s[0] * c,
				center[1] + t[1] * a + u[1] * b + s[1] * c,
				center[2] + t[2] * a + u[2] * b + s[2] * c,
			];
			const p000 = corner(-hl, 0, -hw), p100 = corner(hl, 0, -hw), p010 = corner(-hl, height, -hw), p110 = corner(hl, height, -hw);
			const p001 = corner(-hl, 0, hw), p101 = corner(hl, 0, hw), p011 = corner(-hl, height, hw), p111 = corner(hl, height, hw);
			this.quad(p010, p011, p111, p110, top);
			this.quad(p001, p101, p111, p011, sides);
			this.quad(p100, p000, p010, p110, sides);
			this.quad(p101, p100, p110, p111, ends);
			this.quad(p000, p001, p011, p010, ends);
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

	// ----------------------------------------------------------------------------------------------------------

	class TrackOverlay {

		constructor(app) {
			this.app = app;
			this.viewer = app.mapViewer;
			const THREE = this.THREE = window.BlueMap.Three;

			this.trackGroup = new THREE.Group();
			this.trackGroup.name = "create-track-overlay";
			this.flatTracks = new THREE.Group();
			this.flatSignals = new THREE.Group();
			this.solidTracks = new THREE.Group();
			this.solidSignals = new THREE.Group();
			this.trackGroup.add(this.flatTracks, this.flatSignals, this.solidTracks, this.solidSignals);

			this.trainGroup = new THREE.Group();
			this.trainGroup.name = "create-train-overlay";
			this.flatTrains = new THREE.Group();
			this.solidTrains = new THREE.Group();
			this.trainGroup.add(this.flatTrains, this.solidTrains);

			this.vertexMaterial = new THREE.MeshBasicMaterial({vertexColors: true, side: THREE.DoubleSide});
			this.plane = new THREE.PlaneGeometry(1, 1).rotateX(-Math.PI / 2);
			this.spriteCache = new Map();
			this.carCache = new Map();

			this.mapId = null;
			this.trackVersion = null;
			this.signalKey = "";
			this.trains = new Map(); // id -> {data, from, to, start, flat: [], solid: []}
			this.mode = "none";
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

		async fetchJson(file) {
			const url = `${BASE}data/${encodeURIComponent(this.mapId)}/${file}?t=${Date.now()}`;
			const response = await fetch(url, {cache: "no-store"});
			if (!response.ok) throw new Error(`${file}: HTTP ${response.status}`);
			return response.json();
		}

		reset() {
			for (const g of [this.flatTracks, this.flatSignals, this.solidTracks, this.solidSignals]) this.clear(g);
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
					this.buildFlatTracks(tracks.paths || []);
					this.buildSolidTracks(tracks.paths || []);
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

		pixelTexture(canvas) {
			const THREE = this.THREE;
			const texture = new THREE.CanvasTexture(canvas);
			texture.magFilter = THREE.NearestFilter;
			texture.minFilter = THREE.LinearMipmapLinearFilter;
			texture.generateMipmaps = true;
			if ("colorSpace" in texture) texture.colorSpace = THREE.SRGBColorSpace;
			return texture;
		}

		spriteMaterial(canvas) {
			return new this.THREE.MeshBasicMaterial({
				map: this.pixelTexture(canvas), transparent: true, depthTest: false, depthWrite: false,
			});
		}

		buildFlatTracks(paths) {
			const THREE = this.THREE;
			this.clear(this.flatTracks);
			const raster = new PixelRaster(CONFIG.pixelScale, CONFIG.tileBlocks);
			const sorted = paths.filter(p => p.points && p.points.length >= 6).map(p => {
				let y = 0;
				for (let i = 1; i < p.points.length; i += 3) y += p.points[i];
				return {p, y: y / (p.points.length / 3)};
			}).sort((a, b) => a.y - b.y);
			sorted.forEach(({p}, i) => raster.drawPath(i, p.points, raster.paletteId(p.color)));

			const s = raster.s, size = CONFIG.tileBlocks;
			for (const t of raster.tiles.values()) {
				const mesh = new THREE.Mesh(this.plane, this.spriteMaterial(raster.toCanvas(t)));
				// cell i covers world [i / s + 0.5, (i + 1) / s + 0.5)
				mesh.position.set(t.tx * size + size / 2 + 0.5, t.maxY + 1, t.tz * size + size / 2 + 0.5);
				mesh.scale.set(size, 1, size);
				mesh.renderOrder = 10;
				mesh.userData.ownsMaterial = true;
				this.flatTracks.add(noPick(mesh));
			}
		}

		buildSolidTracks(paths) {
			const THREE = this.THREE;
			this.clear(this.solidTracks);
			const chunks = new Map(), chunkSize = 256;

			for (const path of paths) {
				const pts = path.points;
				if (!pts || pts.length < 6) continue;
				const cx = Math.floor(pts[0] / chunkSize), cz = Math.floor(pts[2] / chunkSize);
				const key = cx + "," + cz;
				let builder = chunks.get(key);
				if (!builder) {
					builder = new GeometryBuilder([cx * chunkSize, Math.round(pts[1]), cz * chunkSize]);
					chunks.set(key, builder);
				}
				this.addSolidPath(builder, pts, path.normals, palette(path.color));
			}

			for (const builder of chunks.values()) {
				const mesh = new THREE.Mesh(builder.build(THREE), this.vertexMaterial);
				mesh.position.set(builder.origin[0], builder.origin[1], builder.origin[2]);
				this.solidTracks.add(noPick(mesh));
			}
		}

		linear(rgb) {
			return new this.THREE.Color(`rgb(${rgb.join(",")})`).toArray();
		}

		/**
		 * 3D interpretation of the map style: a track bed in the network color raised on a wider border plate in the
		 * deep shade, sleepers in the side shade and rails in the light shade.
		 */
		addSolidPath(builder, pts, normals, p) {
			const main = this.linear(p.main), light = this.linear(p.light), side = this.linear(p.side),
				outline = this.linear(p.outline);
			const n = pts.length / 3;
			const P = i => [pts[i * 3], pts[i * 3 + 1] + 0.02, pts[i * 3 + 2]];
			const frames = [];
			for (let i = 0; i < n; i++) {
				const a = P(Math.max(0, i - 1)), b = P(Math.min(n - 1, i + 1));
				const t = normalize3([b[0] - a[0], b[1] - a[1], b[2] - a[2]]);
				let u = normals ? normalize3([normals[i * 3], normals[i * 3 + 1], normals[i * 3 + 2]]) : [0, 1, 0];
				const s = normalize3([t[1] * u[2] - t[2] * u[1], t[2] * u[0] - t[0] * u[2], t[0] * u[1] - t[1] * u[0]]);
				u = normalize3([s[1] * t[2] - s[2] * t[1], s[2] * t[0] - s[0] * t[2], s[0] * t[1] - s[1] * t[0]]);
				frames.push({p: P(i), t, u, s});
			}
			const at = (f, so, uo) => [
				f.p[0] + f.s[0] * so + f.u[0] * uo,
				f.p[1] + f.s[1] * so + f.u[1] * uo,
				f.p[2] + f.s[2] * so + f.u[2] * uo,
			];
			const neg = v => [-v[0], -v[1], -v[2]];

			/** extrudes a box profile [w0..w1] x [h0..h1] along the path */
			const strip = (w0, w1, h0, h1, top, walls) => {
				for (let i = 0; i < n - 1; i++) {
					const f0 = frames[i], f1 = frames[i + 1];
					builder.quad(at(f0, w0, h1), at(f0, w1, h1), at(f1, w1, h1), at(f1, w0, h1), top);
					builder.quad(at(f0, w1, h0), at(f1, w1, h0), at(f1, w1, h1), at(f0, w1, h1), walls);
					builder.quad(at(f1, w0, h0), at(f0, w0, h0), at(f0, w0, h1), at(f1, w0, h1), walls);
				}
			};

			const hw = CONFIG.bedWidth / 2, bw = hw + CONFIG.borderWidth, g = CONFIG.railGauge;
			strip(-bw, bw, 0, 0.06, outline, outline);      // border plate
			strip(-hw, hw, 0.06, 0.2, main, side);          // raised bed
			strip(-g - 0.05, -g + 0.05, 0.2, 0.3, light, main); // rails
			strip(g - 0.05, g + 0.05, 0.2, 0.3, light, main);

			// sleepers
			let carry = CONFIG.sleeperSpacing / 2;
			for (let i = 0; i < n - 1; i++) {
				const f0 = frames[i], f1 = frames[i + 1];
				const seg = Math.hypot(f1.p[0] - f0.p[0], f1.p[1] - f0.p[1], f1.p[2] - f0.p[2]);
				let d = carry;
				while (d <= seg) {
					const k = seg > 0 ? d / seg : 0;
					const lerp = (a, b) => [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k];
					const t = normalize3(lerp(f0.t, f1.t)), u = normalize3(lerp(f0.u, f1.u)), s = normalize3(lerp(f0.s, f1.s));
					const c = lerp(f0.p, f1.p);
					builder.box([c[0] + u[0] * 0.2, c[1] + u[1] * 0.2, c[2] + u[2] * 0.2], t, u, s, 0.22, 0.05, CONFIG.bedWidth * 0.9, side, outline);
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
			this.clear(this.flatSignals);
			this.clear(this.solidSignals);
			if (signals.length === 0) return;

			const THREE = this.THREE, s = CONFIG.pixelScale;
			const origin = signals[0].pos.map(Math.round);
			const builder = new GeometryBuilder(origin);
			const up = [0, 1, 0];

			for (const signal of signals) {
				const [x, y, z] = signal.pos;
				const t = normalize3([signal.dir[0], 0, signal.dir[1]]);
				if (t[0] === 0 && t[2] === 0) continue;
				const sv = [-t[2], 0, t[0]];
				signal.states.forEach((state, i) => {
					const color = SIGNAL_COLORS[state];
					if (!color) return;
					const p = palette(color);
					const side = i === 0 ? 1 : -1;
					const bx = x + sv[0] * side * 1.3, bz = z + sv[2] * side * 1.3;

					// flat: pixel lamp
					const sprite = this.sprite("lamp|" + color, () => lampSprite(p, Math.max(1, s)));
					const mesh = this.spriteMesh(sprite, bx, y + 1.2, bz, 15);
					this.flatSignals.add(mesh);

					// 3D: post + lamp head
					builder.box([bx, y, bz], t, up, sv, 0.16, 2.2, 0.16, this.linear(p.outline), this.linear(p.outline));
					builder.box([bx, y + 2.2, bz], t, up, sv, 0.45, 0.55, 0.45, this.linear(p.light), this.linear(p.main), this.linear(p.side));
					builder.box([bx, y + 2.75, bz], t, up, sv, 0.55, 0.08, 0.55, this.linear(p.outline), this.linear(p.outline));
				});
			}

			const mesh = new THREE.Mesh(builder.build(THREE), this.vertexMaterial);
			mesh.position.set(origin[0], origin[1], origin[2]);
			this.solidSignals.add(noPick(mesh));
		}

		// ------------------------------------------------------------------------------------------------------
		// Trains
		// ------------------------------------------------------------------------------------------------------

		sprite(key, create) {
			let entry = this.spriteCache.get(key);
			if (!entry) {
				const {canvas, originX, originZ} = create();
				entry = {material: this.spriteMaterial(canvas), w: canvas.width, h: canvas.height, originX, originZ};
				this.spriteCache.set(key, entry);
			}
			return entry;
		}

		/** A plane showing the sprite so that its cell corner (0,0) lands on world (x, z). */
		spriteMesh(sprite, x, y, z, renderOrder, mesh = null) {
			const s = CONFIG.pixelScale;
			if (!mesh) mesh = noPick(new this.THREE.Mesh(this.plane, sprite.material));
			mesh.material = sprite.material;
			mesh.scale.set(sprite.w / s, 1, sprite.h / s);
			mesh.position.set(
				x + (sprite.w / 2 - sprite.originX) / s,
				y,
				z + (sprite.h / 2 - sprite.originZ) / s);
			mesh.renderOrder = renderOrder;
			return mesh;
		}

		/** Car body for the 3D view: palette faces, windows and an outline in the deep shade of the train color. */
		solidCar(color, length) {
			const key = color + "|" + length;
			let car = this.carCache.get(key);
			if (car) return car;
			const THREE = this.THREE, p = palette(color);
			const W = CONFIG.carriageWidth, H = CONFIG.carriageHeight;
			const b = new GeometryBuilder([0, 0, 0]);
			const X = [1, 0, 0], U = [0, 1, 0], S = [0, 0, 1];
			b.box([0, 0, 0], X, U, S, length, H * 0.25, W, this.linear(p.side), this.linear(p.side));
			b.box([0, H * 0.25, 0], X, U, S, length, H * 0.75, W, this.linear(p.light), this.linear(p.main), this.linear(p.side));
			// windows on both long sides
			const win = this.linear(p.light), count = Math.max(1, Math.floor(length / 1.1));
			for (let i = 0; i < count; i++) {
				const cx = -length / 2 + (i + 0.5) * (length / count), hx = Math.min(0.35, length / count / 2 - 0.1);
				for (const sz of [W / 2 + 0.01, -W / 2 - 0.01]) {
					const y0 = H * 0.5, y1 = H * 0.8;
					b.quad([cx - hx, y0, sz], [cx + hx, y0, sz], [cx + hx, y1, sz], [cx - hx, y1, sz], win);
				}
			}
			const body = new THREE.Mesh(b.build(THREE), this.vertexMaterial);
			const edges = new THREE.LineSegments(
				new THREE.EdgesGeometry(new THREE.BoxGeometry(length, H, W).translate(0, H / 2, 0)),
				new THREE.LineBasicMaterial({color: new THREE.Color(p.css.outline)}));
			const belt = new THREE.LineSegments(
				new THREE.EdgesGeometry(new THREE.BoxGeometry(length, 0.001, W).translate(0, H * 0.25, 0)),
				edges.material);
			car = {body: body.geometry, edges: edges.geometry, belt: belt.geometry, lineMaterial: edges.material};
			this.carCache.set(key, car);
			return car;
		}

		updateTrains(list) {
			const now = performance.now();
			const seen = new Set();
			for (const data of list) {
				seen.add(data.id);
				let train = this.trains.get(data.id);
				if (!train) {
					train = {data, from: null, to: null, start: now, flat: [], solid: []};
					this.trains.set(data.id, train);
				}
				const target = data.carriages.map(c => c.slice());
				const current = train.to ? this.interpolate(train, now) : target;
				train.from = current.length === target.length ? current : target;
				train.to = target;
				train.start = now;
				train.data = data;
			}
			for (const id of [...this.trains.keys()]) if (!seen.has(id)) this.removeTrain(id);
			this.placeTrains(now);
		}

		removeTrain(id) {
			const train = this.trains.get(id);
			if (!train) return;
			for (const m of train.flat) this.flatTrains.remove(m);
			for (const g of train.solid) this.solidTrains.remove(g);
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
			const THREE = this.THREE, s = CONFIG.pixelScale;
			const flat = this.mode === "flat", solid = this.mode === "solid";
			let moving = false;
			for (const train of this.trains.values()) {
				const p = palette(train.data.color);
				const carriages = this.interpolate(train, now);
				if (now - train.start < CONFIG.liveInterval || train.data.derailed) moving = true;

				// keep the object pools in sync with the carriage count
				while (train.flat.length > carriages.length) this.flatTrains.remove(train.flat.pop());
				while (train.solid.length > carriages.length) this.solidTrains.remove(train.solid.pop());

				carriages.forEach((c, i) => {
					const dx = c[0] - c[3], dy = c[1] - c[4], dz = c[2] - c[5];
					const span = Math.hypot(dx, dy, dz);
					const length = Math.max(1.5, span + 2 * CONFIG.carriageOverhang);
					const mx = (c[0] + c[3]) / 2, my = (c[1] + c[4]) / 2, mz = (c[2] + c[5]) / 2;

					if (flat) {
						let angle = Math.atan2(dz, dx);
						if (train.data.derailed) angle += (Math.floor(now / 300) + i * 3) * (i % 2 ? 1 : -1) * Math.PI / 8;
						const steps = 16, idx = ((Math.round(angle / (2 * Math.PI) * steps) % steps) + steps) % steps;
						const lengthCells = Math.round(length * s);
						const sprite = this.sprite(`car|${train.data.color}|${idx}|${lengthCells}`, () =>
							carriageSprite(p, idx / steps * 2 * Math.PI, lengthCells, Math.round(1.5 * s), Math.max(2, Math.round(1.5 * s))));
						if (!train.flat[i]) {
							train.flat[i] = this.spriteMesh(sprite, mx, my + 3, mz, 20);
							this.flatTrains.add(train.flat[i]);
						}
						// later rows overlap earlier ones, like a y-sorted sprite map
						this.spriteMesh(sprite, mx, my + 3, mz, 20 + (mz % 100000) / 100000, train.flat[i]);
					}

					if (solid) {
						const lengthKey = Math.round(length * 4) / 4;
						let group = train.solid[i];
						if (!group || group.userData.key !== train.data.color + "|" + lengthKey) {
							if (group) this.solidTrains.remove(group);
							const car = this.solidCar(train.data.color, lengthKey);
							group = new THREE.Group();
							group.userData.key = train.data.color + "|" + lengthKey;
							group.add(new THREE.Mesh(car.body, this.vertexMaterial));
							group.add(new THREE.LineSegments(car.edges, car.lineMaterial));
							group.add(new THREE.LineSegments(car.belt, car.lineMaterial));
							noPick(group);
							train.solid[i] = group;
							this.solidTrains.add(group);
						}
						const dir = new THREE.Vector3(dx, dy, dz);
						if (span > 1e-4) dir.divideScalar(span); else dir.set(1, 0, 0);
						group.position.set(mx, my + 0.35, mz);
						group.quaternion.setFromUnitVectors(new THREE.Vector3(1, 0, 0), dir);
					}
				});
			}
			return moving;
		}

		// ------------------------------------------------------------------------------------------------------
		// Rendering / view handling
		// ------------------------------------------------------------------------------------------------------

		onFrame() {
			if (this.trains.size === 0 || this.mode === "lines") return;
			if (this.placeTrains(performance.now())) this.viewer.redraw();
		}

		/** Parent our groups to the server marker sets, so the marker menu toggles markers and layers together. */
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
			let mode;
			if (state === "flat") mode = distance < CONFIG.flatFar ? "flat" : "lines";
			else mode = (state === "free" || distance < CONFIG.far) ? "solid" : "lines";
			const changed = mode !== this.mode;
			this.mode = mode;

			this.flatTracks.visible = this.flatSignals.visible = this.flatTrains.visible = mode === "flat";
			this.solidTracks.visible = this.solidSignals.visible = this.solidTrains.visible = mode === "solid";
			this.flatSignals.visible &&= CONFIG.signals;
			this.solidSignals.visible &&= CONFIG.signals;
			this.flatTrains.visible &&= CONFIG.trains;
			this.solidTrains.visible &&= CONFIG.trains;

			// line markers: only while zoomed out; border lines are drawn below their main line
			const showLines = mode === "lines";
			[TRACK_SET, TRAIN_SET].forEach((setId, setNo) => {
				const set = this.viewer.markers.markerSets.get(setId);
				if (!set) return;
				for (const marker of set.markers.values()) {
					if (!marker.data || marker.data.type !== "line") continue;
					if (marker.visible !== showLines) marker.visible = showLines;
					const order = 1 + setNo * 2 + (marker.data.id.endsWith(BORDER_SUFFIX) ? 0 : 1);
					if (marker.userData.ctoOrder !== order) {
						marker.userData.ctoOrder = order;
						marker.traverse(o => o.renderOrder = order);
					}
				}
			});

			if (changed) {
				this.placeTrains(performance.now());
				this.viewer.redraw();
			}
		}

		clear(group) {
			for (const child of [...group.children]) {
				group.remove(child);
				if (child.geometry && child.geometry !== this.plane) child.geometry.dispose();
				if (child.userData.ownsMaterial) {
					child.material.map.dispose();
					child.material.dispose();
				}
			}
		}
	}

	function boot(attempt = 0) {
		const app = window.bluemap;
		if (app && app.mapViewer && app.mapViewer.markers && window.BlueMap && window.BlueMap.Three) {
			window.createTrackOverlay = new TrackOverlay(app);
			return;
		}
		if (attempt < 240) setTimeout(() => boot(attempt + 1), 250);
		else console.warn("[Create Track Overlay] BlueMap webapp not found, overlay disabled.");
	}

	boot();
})();

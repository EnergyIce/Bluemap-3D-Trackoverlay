package dev.energyice.trackoverlay.model;

import java.util.Locale;

/**
 * Derives the shades used by the map style from one assigned color, keeping its hue. Mirrors {@code palette()} in
 * trackoverlay.js so markers and the web layers match.
 *
 * <ul>
 * <li>{@code main} - the assigned color, track surface / train side</li>
 * <li>{@code light} - highlights, train roofs</li>
 * <li>{@code side} - the darker "south face" that gives the raised look</li>
 * <li>{@code shadow} - used where a higher track passes over a lower one</li>
 * <li>{@code outline} - the border, a deep shade of the same hue instead of black</li>
 * </ul>
 */
public record Palette(int main, int light, int side, int shadow, int outline) {

	public static Palette of(int rgb) {
		float[] hsl = toHsl(rgb & 0xFFFFFF);
		float h = hsl[0], s = hsl[1], l = hsl[2];
		return new Palette(
			rgb & 0xFFFFFF,
			fromHsl(h, s, l + (1 - l) * 0.35f),
			fromHsl(h, s, l * 0.70f),
			fromHsl(h, s, l * 0.55f),
			fromHsl(h, s * 0.85f, Math.max(0.08f, l * 0.38f)));
	}

	public static String css(int rgb) {
		return String.format(Locale.ROOT, "#%06x", rgb & 0xFFFFFF);
	}

	/** Visible for tests. */
	public static float[] toHslForTest(int rgb) {
		return toHsl(rgb);
	}

	static float[] toHsl(int rgb) {
		float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
		float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
		float l = (max + min) / 2, h = 0, s = 0;
		if (max != min) {
			float d = max - min;
			s = l > 0.5f ? d / (2 - max - min) : d / (max + min);
			if (max == r)
				h = (g - b) / d + (g < b ? 6 : 0);
			else if (max == g)
				h = (b - r) / d + 2;
			else
				h = (r - g) / d + 4;
			h /= 6;
		}
		return new float[] { h, s, l };
	}

	static int fromHsl(float h, float s, float l) {
		l = Math.max(0, Math.min(1, l));
		s = Math.max(0, Math.min(1, s));
		float r, g, b;
		if (s == 0) {
			r = g = b = l;
		} else {
			float q = l < 0.5f ? l * (1 + s) : l + s - l * s;
			float p = 2 * l - q;
			r = hue(p, q, h + 1 / 3f);
			g = hue(p, q, h);
			b = hue(p, q, h - 1 / 3f);
		}
		return (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
	}

	private static float hue(float p, float q, float t) {
		if (t < 0)
			t += 1;
		if (t > 1)
			t -= 1;
		if (t < 1 / 6f)
			return p + (q - p) * 6 * t;
		if (t < 1 / 2f)
			return q;
		if (t < 2 / 3f)
			return p + (q - p) * (2 / 3f - t) * 6;
		return p;
	}
}

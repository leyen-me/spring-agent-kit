package io.github.springagentkit.ui;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Derives light/dark UI accent palettes from a configured brand accent.
 *
 * <p>Mix weights follow the built-in styling: light tint is 12% accent mixed
 * with white, dark accent is 55% accent mixed with white, dark tint is 20%
 * accent mixed with the dark background {@code #191c1a}, and the secondary
 * brand shade is 70% accent mixed with black.</p>
 */
final class ThemePalette {

	private static final Pattern HEX = Pattern.compile("#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})");

	private static final String WHITE = "#ffffff";

	private static final String BLACK = "#000000";

	private static final String DARK_BACKGROUND = "#191c1a";

	private static final double LIGHT_TINT_ACCENT_WEIGHT = 0.12;

	private static final double DARK_ACCENT_WEIGHT = 0.55;

	private static final double DARK_TINT_ACCENT_WEIGHT = 0.20;

	private static final double BRAND_DARK_ACCENT_WEIGHT = 0.70;

	record Palette(String accent, String tint, String darkAccent, String darkTint, String brandA, String brandB) {

		String css() {
			return ":root { --accent: " + this.accent + "; --tint: " + this.tint + "; --brand-a: " + this.brandA
					+ "; --brand-b: " + this.brandB + "; }\n"
					+ ":root[data-theme=dark] { --accent: " + this.darkAccent + "; --tint: " + this.darkTint + "; }";
		}

	}

	private ThemePalette() {
	}

	static Palette fromAccent(String accent) {
		String base = normalizeHex(accent);
		return new Palette(base, mix(base, WHITE, LIGHT_TINT_ACCENT_WEIGHT),
				mix(base, WHITE, DARK_ACCENT_WEIGHT), mix(base, DARK_BACKGROUND, DARK_TINT_ACCENT_WEIGHT), base,
				mix(base, BLACK, BRAND_DARK_ACCENT_WEIGHT));
	}

	static String normalizeHex(String color) {
		if (color == null || !HEX.matcher(color.strip()).matches()) {
			throw new IllegalArgumentException("Color must be a 3- or 6-digit hex value such as #2563eb or #fff");
		}
		String value = color.strip();
		if (value.length() == 4) {
			char r = value.charAt(1);
			char g = value.charAt(2);
			char b = value.charAt(3);
			value = "#" + r + r + g + g + b + b;
		}
		return value.toLowerCase(Locale.ROOT);
	}

	/**
	 * Mixes two normalized hex colors, where {@code weightA == 1} returns the
	 * first color and {@code weightA == 0} returns the second color.
	 */
	static String mix(String colorA, String colorB, double weightA) {
		if (weightA < 0 || weightA > 1) {
			throw new IllegalArgumentException("Mix weight must be between 0 and 1");
		}
		String a = normalizeHex(colorA);
		String b = normalizeHex(colorB);
		int r = channel(a, 1, b, weightA);
		int g = channel(a, 3, b, weightA);
		int bl = channel(a, 5, b, weightA);
		return String.format(Locale.ROOT, "#%02x%02x%02x", r, g, bl);
	}

	private static int channel(String a, int offset, String b, double weightA) {
		int left = Integer.parseInt(a.substring(offset, offset + 2), 16);
		int right = Integer.parseInt(b.substring(offset, offset + 2), 16);
		long mixed = Math.round(left * weightA + right * (1 - weightA));
		return (int) Math.max(0, Math.min(255, mixed));
	}

}

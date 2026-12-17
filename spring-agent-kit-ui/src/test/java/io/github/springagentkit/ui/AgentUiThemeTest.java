package io.github.springagentkit.ui;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentUiThemeTest {

	@Test
	void validatesAndNormalizesAccentColor() {
		var properties = new AgentUiProperties();
		assertThat(properties.getAccentColor()).isNull();
		properties.setAccentColor(null);
		assertThat(properties.getAccentColor()).isNull();
		properties.setAccentColor("");
		assertThat(properties.getAccentColor()).isNull();
		properties.setAccentColor("   ");
		assertThat(properties.getAccentColor()).isNull();

		properties.setAccentColor(" #AbC ");
		assertThat(properties.getAccentColor()).isEqualTo("#aabbcc");
		properties.setAccentColor(" #2563EB ");
		assertThat(properties.getAccentColor()).isEqualTo("#2563eb");

		for (String invalid : List.of("blue", "#12", "#1234", "#12345", "#1234567", "#gggggg", "rgb(0,0,0)")) {
			assertThatThrownBy(() -> properties.setAccentColor(invalid))
					.isInstanceOf(IllegalArgumentException.class)
					.hasMessageContaining("spring-agent-kit.ui.accent-color");
		}
	}

	@Test
	void derivesLightAndDarkPaletteWithDocumentedWeights() {
		var blue = ThemePalette.fromAccent("#2563eb");
		assertThat(blue.accent()).isEqualTo("#2563eb");
		assertThat(blue.tint()).isEqualTo("#e5ecfd");
		assertThat(blue.darkAccent()).isEqualTo("#87a9f4");
		assertThat(blue.darkTint()).isEqualTo("#1b2a44");
		assertThat(blue.brandA()).isEqualTo("#2563eb");
		assertThat(blue.brandB()).isEqualTo("#1a45a5");
		assertThat(blue.css()).isEqualTo(
				":root { --accent: #2563eb; --tint: #e5ecfd; --brand-a: #2563eb; --brand-b: #1a45a5; }\n"
						+ ":root[data-theme=dark] { --accent: #87a9f4; --tint: #1b2a44; }");

		assertThat(ThemePalette.mix("#000000", "#ffffff", 0.5)).isEqualTo("#808080");
		assertThat(ThemePalette.fromAccent("#dc2626").brandB()).isEqualTo("#9a1b1b");
		assertThat(ThemePalette.fromAccent("#08674e").brandB()).isEqualTo("#064837");
		for (String color : List.of("#2563eb", "#08674e", "#dc2626")) {
			var palette = ThemePalette.fromAccent(color);
			assertThat(palette.accent()).isEqualTo(color);
			assertThat(palette.brandA()).isEqualTo(color);
			assertThat(List.of(palette.tint(), palette.darkAccent(), palette.darkTint(), palette.brandA(),
					palette.brandB())).allMatch(value -> value.matches("#[0-9a-f]{6}"));
			assertThat(palette.css()).contains("--brand-a: " + palette.brandA(), "--brand-b: " + palette.brandB());
		}
	}

}

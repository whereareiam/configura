package me.whereareiam.configura;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.exception.ConfigException;
import me.whereareiam.configura.feature.ConfiguraFeature;
import me.whereareiam.configura.merge.MergeBehavior;
import me.whereareiam.configura.type.UnknownFieldPolicy;
import me.whereareiam.configura.type.merge.WhenPresent;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UnknownNamesIntegrationTest {
	private final Configura configura = refusing().build();

	@TempDir
	Path directory;

	private Path file;

	@BeforeEach
	void setUp() {
		file = directory.resolve("settings.yml");
	}

	@Test
	void refusesANestedNameAndLeavesTheFileAsItWas() throws Exception {
		String content = "# ours\nkeep: {player: 60d}\n";

		assertRefused(content, "keep.player");
	}

	@Test
	void refusesATopLevelNameAndLeavesTheFileAsItWas() throws Exception {
		assertRefused("kep:\n  players: 60d\n", "kep");
	}

	@Test
	void refusesAnUnknownNameWithoutAValue() throws Exception {
		assertRefused("keep:\n  player:\n", "keep.player");
	}

	@Test
	void namesEveryPlaceInListsMapsAndSectionsKeptAsWritten() throws Exception {
		assertRefused("""
				servers:
				  - host: a
				  - hots: b
				named:
				  lobby: {port: 1, prot: 2}
				grouped:
				  eu: [{host: c}, {hsot: d}]
				kept: {hosst: e}
				""", "servers[1].hots, named.lobby.prot, grouped.eu[1].hsot, kept.hosst");
	}

	@Test
	void refusesBytesStreamsAndLayeredFiles() throws Exception {
		byte[] bytes = "keep: {player: 60d}\n".getBytes(StandardCharsets.UTF_8);
		Files.write(file, bytes);

		assertNames("keep.player", () -> configura.read(bytes, Settings.class));
		assertNames("keep.player", () -> configura.read(new ByteArrayInputStream(bytes), Settings.class));
		assertNames("keep.player", () -> configura.merge(file, new Settings()));
		assertNames("keep.player", () -> configura.merge(List.of(directory.resolve("missing.yml"), file), new Settings()));
	}

	@Test
	void writesNoNewRecordOfDefaultsForARefusedFile() throws Exception {
		Files.writeString(file, "kep: {}\n");

		assertThrows(ConfigException.class, () -> refusing().trackDefaults().build().update(file, Settings.class));

		assertFalse(Files.exists(directory.resolve(".configura")));
	}

	@Test
	void takesKnownNamesAndTheFileItWroteItself() throws Exception {
		Files.writeString(file, "keep: {players: 60d}\nnamed: {anything: {port: 1}}\n");

		assertEquals(Duration.ofDays(60), configura.update(file, Settings.class).keep.players);
		String written = Files.readString(file);

		assertEquals(Duration.ofDays(60), configura.read(file, Settings.class).keep.players);
		configura.update(file, Settings.class);
		assertEquals(written, Files.readString(file));
	}

	@Test
	void takesAnEmptyAndAMissingFile() throws Exception {
		assertDoesNotThrow(() -> configura.update(file, Settings.class));

		Files.writeString(file, "");
		assertDoesNotThrow(() -> configura.update(file, Settings.class));
	}

	@Test
	void takesAnyNameWhereUnknownFieldsArePreserved() throws Exception {
		Files.writeString(file, "extras: {own: {deep: 1}}\nopen: {own: 1}\n");

		configura.update(file, Settings.class);

		assertEquals(1, configura.readNode(file).at("/extras/own/deep").asInt());
		assertEquals(1, configura.readNode(file).at("/open/own").asInt());
	}

	@Test
	void takesReservedKeysAtTheTopAlone() throws Exception {
		Configura marked = refusing().feature(new Marker()).build();
		Files.writeString(file, "_marker: 3\n");
		marked.update(file, Settings.class);
		assertEquals(3, marked.readNode(file).path("_marker").asInt());

		Files.writeString(file, "keep: {_marker: 3}\n");
		assertNames("keep._marker", () -> marked.update(file, Settings.class));
	}

	@Test
	void losesNoNameJacksonKnowsInAnotherWay() throws Exception {
		Files.writeString(file, """
				kebab: {long-name: a}
				renamed: {new: b}
				any: {free: c}
				flat: {host: d}
				custom: {whatever: e}
				""");

		for (int round = 0; round < 2; round++) {
			Mapped mapped = configura.update(file, Mapped.class);

			assertEquals("a", mapped.kebab.longName);
			assertEquals("b", mapped.renamed.old);
			assertEquals("c", mapped.any.values.get("free"));
			assertEquals("d", mapped.flat.server.host);
			assertEquals("e", mapped.custom);
			Files.writeString(file, Files.readString(file).replaceAll("custom: .*", "custom: {whatever: e}"));
		}
	}

	@Test
	void refusesNamesTheMergeOrJacksonWouldPassOver() throws Exception {
		for (Map.Entry<String, String> document : Map.of(
				"renamed: {old: b}\n", "renamed.old",
				"flat: {hots: d}\n", "flat.hots",
				"kebab: {hidden: d}\n", "kebab.hidden"
		).entrySet()) {
			Files.writeString(file, document.getKey());

			assertNames(document.getValue(), () -> configura.update(file, Mapped.class));
			assertNames(document.getValue(), () -> configura.read(file, Mapped.class));
		}
	}

	@Test
	void takesAnAliasAndNamesAPlaceBelowItAsTheFileDoes() throws Exception {
		Files.writeString(file, "renamed: {former: b}\n");
		assertEquals("b", configura.read(file, Mapped.class).renamed.old);
		assertEquals("b", configura.update(file, Mapped.class).renamed.old);
		assertEquals("b", configura.readNode(file).at("/renamed/new").asText());

		assertRefused("storage: {player: 60d}\n", "storage.player");
	}

	@Test
	void refusesAnAliasBesideTheOwnNameInsteadOfDroppingIt() throws Exception {
		String content = "storage: {players: 1d}\nkeep: {players: 2d}\n";

		assertRefused(content, "storage (also written as keep)");

		Files.writeString(file, content);
		assertNames("storage (also written as keep)", () -> configura.merge(List.of(file), new Settings()));
	}

	@Test
	void takesAnAliasOverTheOwnNameInAnotherFile() throws Exception {
		Path above = directory.resolve("above.yml");
		Files.writeString(file, "keep: {players: 1d}\n");
		Files.writeString(above, "storage: {players: 2d}\n");

		assertEquals(Duration.ofDays(2), configura.merge(List.of(file, above), new Settings()).keep.players);
	}

	@Test
	void dropsUnknownNamesUnlessToldOtherwise() throws Exception {
		Files.writeString(file, "keep: {player: 60d}\n");

		assertEquals(Duration.ofDays(30), Config.yaml().update(file, Settings.class).keep.players);
		assertFalse(Files.readString(file).contains("player:"));
	}

	private void assertRefused(String content, String places) throws IOException {
		Files.writeString(file, content);

		assertNames(places, () -> configura.read(file, Settings.class));
		assertNames(places, () -> configura.update(file, Settings.class));
		assertEquals(content, Files.readString(file));
	}

	private static void assertNames(String places, org.junit.jupiter.api.function.Executable reading) {
		ConfigException failure = assertThrows(ConfigException.class, reading);

		assertEquals(places, failure.getMessage().substring(failure.getMessage().lastIndexOf(": ") + 2));
	}

	private static Configura.Builder refusing() {
		return Configura.builder().mergeBehavior(MergeBehavior.builder()
				.unknownFields(UnknownFieldPolicy.REJECT)
				.build());
	}

	public static class Settings {
		@JsonAlias("storage")
		public Keep keep = new Keep();
		public List<Server> servers = List.of(new Server());
		public Map<String, Server> named = new LinkedHashMap<>();
		public Map<String, List<Server>> grouped = new LinkedHashMap<>();

		@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
		public Server kept = new Server();

		@PreserveUnknownFields
		public Keep extras = new Keep();
		public Open open = new Open();

		public boolean isEmptyKeep() {
			return keep == null;
		}
	}

	public static class Keep {
		public Duration players = Duration.ofDays(30);
	}

	public static class Server {
		public String host;
		public int port = 25565;
	}

	@PreserveUnknownFields
	public static class Open {
		public String known;
	}

	public static class Mapped {
		public Kebab kebab;
		public Renamed renamed;
		public Any any;
		public Flat flat;

		@JsonDeserialize(using = FirstValue.class)
		public String custom;
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class Kebab {
		public String longName;

		@JsonIgnore
		public String hidden;
	}

	public static class Renamed {
		@JsonProperty("new")
		@JsonAlias("former")
		public String old;
	}

	public static class Any {
		private final Map<String, String> values = new LinkedHashMap<>();

		@JsonAnySetter
		public void put(String name, String value) {
			values.put(name, value);
		}

		@JsonAnyGetter
		public Map<String, String> values() {
			return values;
		}
	}

	public static class Flat {
		@JsonUnwrapped
		public Server server;
	}

	public static final class FirstValue extends JsonDeserializer<String> {
		@Override
		public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
			JsonNode node = parser.readValueAsTree();
			return node.isObject() ? node.elements().next().asText() : node.asText();
		}
	}

	private static final class Marker implements ConfiguraFeature {
		@Override
		public @NotNull Set<String> reservedKeys() {
			return Set.of("_marker");
		}
	}
}

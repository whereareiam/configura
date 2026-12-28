package me.whereareiam.configura.merge;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.type.Format;
import me.whereareiam.configura.type.UnknownFieldPolicy;
import me.whereareiam.configura.type.merge.WhenPresent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AliasIntegrationTest {
	private final Configura configura = Configura.builder().build();

	@TempDir
	Path directory;

	private Path file;

	@BeforeEach
	void setUp() {
		file = directory.resolve("settings.yml");
	}

	@Test
	void updateKeepsTheValueAndWritesItUnderTheOwnName() throws Exception {
		Files.writeString(file, "former: mine\n");

		assertEquals("mine", configura.update(file, Settings.class).name);

		JsonNode written = configura.readNode(file);
		assertEquals("mine", written.path("name").asText());
		assertFalse(written.has("former"));
		assertEquals("mine", configura.update(file, Settings.class).name);
	}

	@Test
	void updateKeepsTheValueInJson() throws Exception {
		Configura json = Configura.builder().format(Format.JSON).build();
		Path target = directory.resolve("settings.json");
		Files.writeString(target, "{\"former\": \"mine\"}");

		assertEquals("mine", json.update(target, Settings.class).name);
		assertEquals("mine", json.readNode(target).path("name").asText());
	}

	@Test
	void mergeKeepsTheValueAndLeavesTheFileAsItWas() throws Exception {
		Files.writeString(file, "former: mine\nformerSection: {host: a}\n");

		Settings merged = configura.merge(file, new Settings());

		assertEquals("mine", merged.name);
		assertEquals("a", merged.section.address);
		assertEquals(1, merged.section.port);
		assertEquals("former: mine\nformerSection: {host: a}\n", Files.readString(file));
	}

	@Test
	void updateKeepsValuesInNestedSectionsMapsAndLists() throws Exception {
		Files.writeString(file, """
				formerSection: {host: a}
				named:
				  lobby: {host: b}
				servers: [{host: c}]
				keyed: [{key: own, host: d}, {key: preset, host: e}]
				kept: {host: f}
				open: {host: g, other: 1}
				""");

		Settings settings = configura.update(file, Settings.class);

		assertEquals("a", settings.section.address);
		assertEquals("b", settings.named.get("lobby").address);
		assertEquals("c", settings.servers.get(0).address);
		assertEquals(List.of("d", "e"), settings.keyed.stream().map(server -> server.address).toList());
		assertEquals("f", settings.kept.address);
		assertEquals("g", settings.open.address);

		JsonNode written = configura.readNode(file);
		for (String place : List.of("/section", "/named/lobby", "/servers/0", "/keyed/0", "/kept", "/open")) {
			assertTrue(written.at(place).has("address"), place);
			assertFalse(written.at(place).has("host"), place);
		}
		assertEquals(1, written.at("/section/port").asInt());
		assertEquals(2, written.at("/keyed/1/port").asInt());
		assertFalse(written.at("/kept").has("port"));
		assertEquals(1, written.at("/open/other").asInt());
	}

	@Test
	void updateWritesTheNameJacksonGivesTheProperty() throws Exception {
		Files.writeString(file, "older: mine\n");

		assertEquals("mine", configura.update(file, Settings.class).renamed);
		assertEquals("mine", configura.readNode(file).path("new-name").asText());
	}

	@Test
	void keepsAnExplicitNull() throws Exception {
		Files.writeString(file, "former:\n");

		assertNull(configura.update(file, Settings.class).name);
		assertTrue(configura.readNode(file).path("name").isNull());
	}

	@Test
	void theOwnNameWinsWhereverItStands() throws Exception {
		for (String content : List.of("former: alias\nname: own\n", "name: own\nformer: alias\n")) {
			Files.writeString(file, content);

			assertEquals("own", configura.read(file, Settings.class).name);
			assertEquals("own", configura.read(content.getBytes(StandardCharsets.UTF_8), Settings.class).name);
			assertEquals("own", configura.merge(file, new Settings()).name);
			assertEquals("own", configura.update(file, Settings.class).name);
			assertFalse(configura.readNode(file).has("former"));
		}
	}

	@Test
	void theFirstDeclaredOfSeveralAliasesWins() throws Exception {
		Files.writeString(file, "oldest: b\nformer: a\n");

		assertEquals("a", configura.update(file, Settings.class).name);
	}

	@Test
	void anAliasIsMovedAlsoWhereUnknownFieldsArePreserved() throws Exception {
		Configura preserving = Configura.builder()
				.mergeBehavior(MergeBehavior.builder().unknownFields(UnknownFieldPolicy.PRESERVE).build())
				.build();
		Files.writeString(file, "former: mine\nunknown: 1\n");

		assertEquals("mine", preserving.update(file, Settings.class).name);

		JsonNode written = preserving.readNode(file);
		assertFalse(written.has("former"));
		assertEquals(1, written.path("unknown").asInt());
	}

	@Test
	void theFileAboveWinsWhicheverNameItUses() throws Exception {
		Path above = directory.resolve("above.yml");
		Files.writeString(file, "name: low\nsection: {address: low, port: 7}\n");
		Files.writeString(above, "former: high\nformerSection: {host: high}\n");

		for (List<Path> files : List.of(List.of(file, above), List.of(above, file))) {
			String expected = files.get(1).equals(above) ? "high" : "low";
			Settings merged = configura.merge(files, new Settings());

			assertEquals(expected, merged.name);
			assertEquals(expected, merged.section.address);
			assertEquals(7, merged.section.port);
		}
	}

	@Test
	void aTrackedValueUnderAnAliasIsKept() throws Exception {
		Configura tracking = Configura.builder().trackDefaults().build();
		tracking.update(file, Settings.class);
		Files.writeString(file, "former: mine\n");

		for (int round = 0; round < 2; round++)
			assertEquals("mine", tracking.update(file, Settings.class).name);
	}

	@Test
	void readsAnAliasOfAnUnwrappedSection() throws Exception {
		assertEquals("a", configura.read("host: a\n".getBytes(StandardCharsets.UTF_8), Flat.class).server.address);
	}

	public static class Settings {
		@JsonAlias({"former", "oldest"})
		public String name = "default";

		@JsonProperty("new-name")
		@JsonAlias("older")
		public String renamed = "default";

		@JsonAlias("formerSection")
		public Server section = new Server();
		public Map<String, Server> named = new LinkedHashMap<>();
		public List<Server> servers = List.of(new Server());

		@Merge(key = "id")
		public List<Server> keyed = List.of(new Server("preset", 2));

		@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
		public Server kept = new Server();

		@PreserveUnknownFields
		public Server open = new Server();
	}

	public static class Server {
		@JsonAlias("key")
		public String id;

		@JsonAlias("host")
		public String address = "localhost";
		public int port = 1;

		public Server() {
		}

		Server(String id, int port) {
			this.id = id;
			this.port = port;
		}
	}

	public static class Flat {
		@JsonUnwrapped
		public Server server;
	}
}

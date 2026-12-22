package me.whereareiam.configura.merge;

import com.fasterxml.jackson.databind.JsonNode;
import me.whereareiam.configura.Config;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.exception.ConfigException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Merges a shared file and a tenant's own over it into one model. */
class LayeredFilesIntegrationTest {
	private final Configura configura = Config.yaml();

	@TempDir
	Path directory;

	@Test
	void aHigherFile_ChangesOnlyWhatItWrites() throws IOException {
		write("shared", "name: shared\nsection:\n  host: example.com\n  port: 1\n");
		write("own", "section:\n  port: 2\n");

		Settings settings = merge();

		assertEquals("shared", settings.name);
		assertEquals("example.com", settings.section.host);
		assertEquals(2, settings.section.port);
	}

	@Test
	void aFalseAndAZeroOfALowerFile_AreWrittenValues() throws IOException {
		write("shared", "enabled: false\nsection:\n  port: 0\n");
		write("own", "name: own\n");

		Settings settings = merge();

		assertFalse(settings.enabled);
		assertEquals(0, settings.section.port);
	}

	@Test
	void whatNoFileHas_TakesTheModelsValue() throws IOException {
		write("own", "name: own\n");

		Settings settings = merge();

		assertEquals("own", settings.name);
		assertTrue(settings.enabled);
		assertEquals("localhost", settings.section.host);
	}

	@Test
	void maps_AreCombined_AndLists_AreTakenWhole() throws IOException {
		write("shared", "lines: {join: hello, leave: bye}\nnames: [a, b]\n");
		write("own", "lines: {join: welcome}\nnames: [c]\n");

		Settings settings = merge();

		assertEquals(Map.of("join", "welcome", "leave", "bye"), settings.lines);
		assertEquals(List.of("c"), settings.names);
	}

	@Test
	void anExplicitNull_ClearsALowerValue() throws IOException {
		write("shared", "name: shared\n");
		write("own", "name: null\n");

		assertNull(merge().name);
	}

	@Test
	void anEmptyFile_AddsNothing_AndNothingIsWritten() throws IOException {
		write("shared", "name: shared\n");
		write("own", "");

		assertEquals("shared", merge().name);
		assertEquals("", Files.readString(directory.resolve("own.yml")));
		try (var files = Files.list(directory)) {
			assertEquals(2, files.count());
		}
	}

	@Test
	void aFileThatCannotBeRead_IsReported() throws IOException {
		write("own", "name: [\n");

		assertThrows(ConfigException.class, this::merge);
	}

	@Test
	void readNode_GivesTheCombinedDocument() throws IOException {
		write("shared", "a: {b: 1, c: 2}\n");
		write("own", "a: {c: 3}\nd: 4\n");

		JsonNode document = configura.readNode(files());

		assertEquals(1, document.at("/a/b").asInt());
		assertEquals(3, document.at("/a/c").asInt());
		assertEquals(4, document.path("d").asInt());
		assertTrue(configura.readNode(List.of(directory.resolve("missing"))).isEmpty());
	}

	private Settings merge() {
		return configura.merge(files(), new Settings());
	}

	private List<Path> files() {
		return List.of(directory.resolve("shared"), directory.resolve("own"));
	}

	private void write(String name, String content) throws IOException {
		Files.writeString(directory.resolve(name + ".yml"), content);
	}

	public static final class Settings {
		public String name = "default";
		public boolean enabled = true;
		public Section section = new Section();
		public Map<String, String> lines = Map.of();
		public List<String> names = List.of();
	}

	public static final class Section {
		public String host = "localhost";
		public int port = 8080;
	}
}

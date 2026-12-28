package me.whereareiam.configura.merge;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.exception.ConfigException;
import me.whereareiam.configura.type.UnknownFieldPolicy;
import me.whereareiam.configura.type.merge.UnknownEntries;
import me.whereareiam.configura.type.merge.WhenAbsent;
import me.whereareiam.configura.type.merge.WhenPresent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every name Jackson gives a property is the property's name for the merge and the defaults too. */
class JacksonNamesIntegrationTest {
	private final Configura configura = Configura.builder().build();

	@TempDir
	Path directory;

	private Path file;

	@BeforeEach
	void setUp() {
		file = directory.resolve("settings.yml");
	}

	@Test
	void aNamingStrategyLosesNoValue() throws Exception {
		Files.writeString(file, """
				long-name: mine
				null-section: {inner-host: a}
				set-section: {inner-host: b}
				by-name: {lobby: {inner-host: c}}
				""");

		assertNamed(configura.merge(file, new Named()));
		assertNamed(configura.update(file, Named.class));
		assertNamed(configura.update(file, Named.class));

		JsonNode written = configura.readNode(file);
		assertEquals("mine", written.path("long-name").asText());
		assertEquals(1, written.at("/null-section/inner-port").asInt());
		assertEquals(1, written.at("/by-name/lobby/inner-port").asInt());
	}

	private static void assertNamed(Named named) {
		assertEquals("mine", named.longName);
		assertEquals("a", named.nullSection.innerHost);
		assertEquals("b", named.setSection.innerHost);
		assertEquals("c", named.byName.get("lobby").innerHost);
	}

	@Test
	void aSectionIsWrittenOnlyUnderTheNameJacksonGivesIt() throws Exception {
		configura.update(file, Named.class);

		JsonNode written = configura.readNode(file);
		assertEquals(1, written.at("/null-section/inner-port").asInt());
		written.fieldNames().forEachRemaining(name -> assertEquals(name.toLowerCase(), name));
	}

	@Test
	void mergeRulesHoldUnderANamingStrategy() throws Exception {
		Files.writeString(file, """
				kept-section: {inner-host: a}
				keyed-list: [{inner-host: preset}, {inner-host: own, inner-port: 9}]
				""");

		Named named = configura.update(file, Named.class);

		assertEquals(List.of(5, 9), named.keyedList.stream().map(server -> server.innerPort).toList());
		JsonNode written = configura.readNode(file);
		assertFalse(written.at("/kept-section").has("inner-port"));
		assertFalse(written.has("optional-name"));

		Files.writeString(file, "closed-map: {other: {}}\n");
		assertThrows(ConfigException.class, () -> configura.update(file, Named.class));
	}

	@Test
	void anUnwrappedSectionLosesNoValue() throws Exception {
		Files.writeString(file, "host: mine\ndb-host: other\ndb-nested: {db-host: deep}\n");

		assertFlat(configura.merge(file, new Flat()));
		assertFlat(configura.update(file, Flat.class));
		assertFlat(configura.update(file, Flat.class));

		JsonNode written = configura.readNode(file);
		assertEquals(1, written.path("port").asInt());
		assertEquals(1, written.path("db-port").asInt());
		assertEquals(1, written.at("/db-nested/port").asInt());
	}

	private static void assertFlat(Flat flat) {
		assertEquals("mine", flat.server.host);
		assertEquals("other", flat.database.host);
		assertEquals("deep", flat.database.nested.host);
		assertEquals(1, flat.database.nested.port);
	}

	@Test
	void anUnwrappedSectionHasNoSectionOfItsOwn() throws Exception {
		configura.update(file, Flat.class);

		JsonNode written = configura.readNode(file);
		assertEquals(1, written.path("port").asInt());
		assertEquals(1, written.path("db-port").asInt());
		assertFalse(written.has("server"));
		assertFalse(written.has("database"));
	}

	@Test
	void aLeftoverSectionIsAnUnknownName() throws Exception {
		String content = "host: mine\nserver: {port: 5}\n";

		Files.writeString(file, content);
		assertEquals(1, configura.update(file, Flat.class).server.port);
		assertFalse(configura.readNode(file).has("server"));

		Files.writeString(file, content);
		with(UnknownFieldPolicy.PRESERVE).update(file, Flat.class);
		assertEquals(5, configura.readNode(file).at("/server/port").asInt());

		Files.writeString(file, content);
		ConfigException refused = assertThrows(ConfigException.class, () -> with(UnknownFieldPolicy.REJECT).update(file, Flat.class));
		assertTrue(refused.getMessage().endsWith(": server"), refused.getMessage());
	}

	@Test
	void mergeRulesHoldInAnUnwrappedSection() throws Exception {
		Files.writeString(file, "keyed: [{host: preset}]\nkept: {host: a}\n");

		FlatRules settings = configura.update(file, FlatRules.class);

		assertEquals(7, settings.rules.keyed.get(0).port);
		JsonNode written = configura.readNode(file);
		assertFalse(written.at("/kept").has("port"));
		assertFalse(written.has("optional"));
	}

	@Test
	void anAliasInAnUnwrappedSectionIsKept() throws Exception {
		Files.writeString(file, "db-address: mine\n");

		assertEquals("mine", configura.update(file, Flat.class).database.host);
		assertEquals("mine", configura.readNode(file).path("db-host").asText());
	}

	@Test
	void aFileConfiguraWroteIsNotRefused() {
		Configura refusing = with(UnknownFieldPolicy.REJECT);

		for (Class<?> type : List.<Class<?>>of(Named.class, Flat.class, FlatRules.class)) {
			Path own = directory.resolve(type.getSimpleName() + ".yml");
			refusing.update(own, type);

			assertDoesNotThrow(() -> refusing.update(own, type));
		}
	}

	@Test
	void aNameGivenToAMethodIsKept() throws Exception {
		Files.writeString(file, "shown: mine\n");

		assertEquals("mine", configura.update(file, Accessors.class).getInner());
		assertEquals("mine", configura.readNode(file).path("shown").asText());
	}

	@Test
	void trackedDefaultsFollowUnderJacksonsNames() throws Exception {
		Configura tracking = Configura.builder().trackDefaults().build();
		tracking.update(file, NamedBefore.class);

		NamedAfter after = tracking.update(file, NamedAfter.class);
		assertEquals("new", after.longName);
		assertEquals("new", after.section.innerName);

		Files.writeString(file, Files.readString(file).replace("inner-name: \"new\"", "inner-name: \"mine\""));
		assertEquals("mine", tracking.update(file, NamedBefore.class).section.innerName);
	}

	@Test
	void whatAnAnySetterTakesIsKept() throws Exception {
		Files.writeString(file, "name: x\nfree: mine\nopen: {deep: {own: 1}}\n");

		assertEquals("mine", configura.merge(file, new Any()).values.get("free"));
		assertEquals("mine", configura.update(file, Any.class).values.get("free"));
		assertEquals(1, configura.readNode(file).at("/open/deep/own").asInt());

		Files.writeString(file, "free: mine\n");
		assertEquals("mine", configura.update(file, FlatAny.class).any.values.get("free"));
	}

	@Test
	void whatADeserializerOfItsOwnReadsIsKept() throws Exception {
		Files.writeString(file, "byType: {text: a}\nbyProperty: {text: b}\n");

		for (Custom custom : List.of(configura.merge(file, new Custom()), configura.update(file, Custom.class))) {
			assertEquals("a", custom.byType.value);
			assertEquals("b", custom.byProperty.host);
		}
		assertEquals("a", configura.readNode(file).at("/byType/text").asText());
		assertEquals("b", configura.readNode(file).at("/byProperty/text").asText());
	}

	@Test
	void valuesOfGenericSectionsAndNestedMapsAreKept() throws Exception {
		Files.writeString(file, "box: {content: {host: a}, host: b}\nnested: {eu: {own: x}}\n");

		Generic settings = configura.update(file, Generic.class);

		assertEquals("a", settings.box.content.host);
		assertEquals("b", settings.box.flat.host);
		assertEquals(Map.of("own", "x", "preset", "y"), settings.nested.get("eu"));
	}

	@Test
	void rulesOfAPrivateFieldHoldWhenTheMapperSeesItsMethodsAlone() throws Exception {
		Configura plain = Configura.builder().format("json", modules -> new ObjectMapper()).build();
		Path target = directory.resolve("settings.json");
		Files.writeString(target, "{\"server\": {\"host\": \"a\"}}");

		assertEquals("a", plain.update(target, Hidden.class).getServer().host);
		assertFalse(plain.readNode(target).at("/server").has("port"));
	}

	@Test
	void aNameOnlyAMistakeHasIsStillDropped() throws Exception {
		Files.writeString(file, "longName: a\nset-section: {innerHost: b}\n");

		configura.update(file, Named.class);

		JsonNode written = configura.readNode(file);
		assertFalse(written.has("longName"));
		assertFalse(written.at("/set-section").has("innerHost"));
	}

	private static Configura with(UnknownFieldPolicy policy) {
		return Configura.builder().mergeBehavior(MergeBehavior.builder().unknownFields(policy).build()).build();
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class Named {
		public String longName;
		public NamedServer nullSection;
		public NamedServer setSection = new NamedServer();
		public Map<String, NamedServer> byName = new LinkedHashMap<>();

		@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
		public NamedServer keptSection = new NamedServer();

		@Merge(key = "inner-host")
		public List<NamedServer> keyedList = List.of(new NamedServer("preset", 5));

		@Merge(absent = WhenAbsent.LEAVE_ABSENT)
		public String optionalName = "default";

		@Merge(unknownEntries = UnknownEntries.REJECT)
		public Map<String, NamedServer> closedMap = new LinkedHashMap<>();
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class NamedServer {
		public String innerHost;
		public int innerPort = 1;

		public NamedServer() {
		}

		NamedServer(String innerHost, int innerPort) {
			this.innerHost = innerHost;
			this.innerPort = innerPort;
		}
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class NamedBefore {
		public String longName = "old";
		public InnerBefore section = new InnerBefore();
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class InnerBefore {
		public String innerName = "old";
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class NamedAfter {
		public String longName = "new";
		public InnerAfter section = new InnerAfter();
	}

	@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
	public static class InnerAfter {
		public String innerName = "new";
	}

	public static class Server {
		public String host;
		public int port = 1;

		public Server() {
		}

		Server(String host, int port) {
			this.host = host;
			this.port = port;
		}
	}

	public static class Database {
		@JsonAlias("address")
		public String host;
		public int port = 1;
		public Server nested;
	}

	public static class Flat {
		@JsonUnwrapped
		public Server server;

		@JsonUnwrapped(prefix = "db-")
		public Database database = new Database();
	}

	public static class FlatRules {
		@JsonUnwrapped
		public Rules rules;
	}

	public static class Rules {
		@Merge(key = "host")
		public List<Server> keyed = List.of(new Server("preset", 7));

		@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
		public Server kept = new Server();

		@Merge(absent = WhenAbsent.LEAVE_ABSENT)
		public String optional = "default";
	}

	public static class Accessors {
		private String inner;

		@JsonProperty("shown")
		public String getInner() {
			return inner;
		}

		@JsonProperty("shown")
		public void setInner(String inner) {
			this.inner = inner;
		}
	}

	public static class Any {
		public String name;
		private final Map<String, Object> values = new LinkedHashMap<>();

		@JsonAnySetter
		public void put(String name, Object value) {
			values.put(name, value);
		}

		@JsonAnyGetter
		public Map<String, Object> values() {
			return values;
		}
	}

	public static class FlatAny {
		@JsonUnwrapped
		public Any any = new Any();
	}

	public static class Custom {
		public Text byType = new Text();

		@JsonDeserialize(using = ServerOfText.class)
		public Server byProperty = new Server();
	}

	@JsonDeserialize(using = TextReader.class)
	public static class Text {
		public String value;
		public int size = 1;
	}

	public static final class TextReader extends JsonDeserializer<Text> {
		@Override
		public Text deserialize(JsonParser parser, DeserializationContext context) throws IOException {
			JsonNode node = parser.readValueAsTree();
			Text text = new Text();
			text.value = node.path("text").asText(null);

			return text;
		}
	}

	public static final class ServerOfText extends JsonDeserializer<Server> {
		@Override
		public Server deserialize(JsonParser parser, DeserializationContext context) throws IOException {
			JsonNode node = parser.readValueAsTree();

			return new Server(node.path("text").asText(null), 1);
		}
	}

	public static class Generic {
		public Box<Server> box = new Box<>();
		public Map<String, Map<String, String>> nested = new LinkedHashMap<>(Map.of("eu", Map.of("preset", "y")));
	}

	public static class Box<T> {
		public T content;

		@JsonUnwrapped
		public T flat;
	}

	public static class Hidden {
		@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
		private Server server = new Server();

		public Server getServer() {
			return server;
		}

		public void setServer(Server server) {
			this.server = server;
		}
	}
}

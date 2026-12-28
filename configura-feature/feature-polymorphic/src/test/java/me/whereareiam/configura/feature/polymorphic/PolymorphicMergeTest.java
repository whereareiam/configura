package me.whereareiam.configura.feature.polymorphic;

import com.fasterxml.jackson.databind.JsonNode;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.feature.polymorphic.api.annotation.Polymorphic;
import me.whereareiam.configura.merge.MergeBehavior;
import me.whereareiam.configura.merge.defaults.DefaultsProvider;
import me.whereareiam.configura.type.UnknownFieldPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What a merge does with a section whose subtype the file names: its discriminator, which no subtype need have a
 * field for, and its defaults, which are those of its own subtype.
 */
class PolymorphicMergeTest {
	private static final String SECTIONS = """
			one: {type: b, size: 3}
			many: {x: {type: b, size: 3}}
			keyed: [{type: b, id: x, size: 3}]
			""";

	private static final String SPARSE_SECTIONS = """
			one: {type: b}
			many: {x: {type: b}}
			keyed: [{type: b, id: x}]
			""";

	@Polymorphic(discriminator = "type", mappings = {
			@Polymorphic.Type(value = "a", target = A.class),
			@Polymorphic.Type(value = "b", target = B.class)
	})
	public interface P {
	}

	public static class A implements P {
		public String id;
		public String color = "red";
	}

	public static class B implements P {
		public String id;
		public int size = 1;
	}

	public static class Empty {
		public P one;
		public Map<String, P> many = new LinkedHashMap<>();
		@Merge(key = "id")
		public List<P> keyed = new ArrayList<>();
	}

	public static class WithA extends Empty {
		public WithA() {
			A entry = new A();
			entry.id = "x";
			one = new A();
			many.put("x", new A());
			keyed.add(entry);
		}
	}

	public static class WithB extends Empty {
		public WithB() {
			B entry = new B();
			entry.id = "x";
			one = new B();
			many.put("x", new B());
			keyed.add(entry);
		}
	}

	public static class WithGreenA extends WithA {
		public WithGreenA() {
			((A) one).color = "green";
			((A) many.get("x")).color = "green";
			((A) keyed.get(0)).color = "green";
		}
	}

	/** Has another default than the type of its section has there itself. */
	public static class Nested {
		public WithA section = new SectionWithB();
		public Map<String, Map<String, P>> groups = new LinkedHashMap<>(Map.of("all", new LinkedHashMap<>(Map.of("x", new A()))));
	}

	public static class SectionWithB extends WithA {
		public SectionWithB() {
			one = new B();
			many.put("x", new B());
		}
	}

	public static class LargeB implements DefaultsProvider<B> {
		@Override
		public B supply(B value) {
			value.size = 7;
			return value;
		}
	}

	@Polymorphic(inferBy = {
			@Polymorphic.Infer(field = "servers", target = Servers.class),
			@Polymorphic.Infer(field = "worlds", target = Worlds.class)
	})
	public interface Scope {
	}

	public static class Servers implements Scope {
		public List<String> servers = List.of("hub");
	}

	public static class Worlds implements Scope {
		public List<String> worlds = List.of("nether");
	}

	public static class WithServers {
		public Scope scope = new Servers();

		public WithServers() {
			((Servers) scope).servers = List.of("arena");
		}
	}

	public static class WithWorlds {
		public Scope scope = new Worlds();
	}

	@Polymorphic(
			discriminator = "type",
			mappings = {
					@Polymorphic.Type(value = "a", target = TypedA.class),
					@Polymorphic.Type(value = "b", target = TypedB.class)
			},
			defaultValue = "a"
	)
	public abstract static class Typed {
		public String type;
	}

	public static class TypedA extends Typed {
		public String color;
	}

	public static class TypedB extends Typed {
		public Integer size;
	}

	public static class TypedHolder {
		public Typed one = new TypedB();
		public Map<String, Typed> many = new LinkedHashMap<>();
	}

	@Polymorphic(discriminator = "kind", mappings = {
			@Polymorphic.Type(value = "PLAIN", target = Shape.class),
			@Polymorphic.Type(value = "CIRCLE", target = Circle.class)
	})
	public static class Shape {
		public String name = "shape";
	}

	public static class Circle extends Shape {
		public Integer radius;
		public int corners = 360;
	}

	public static class Shapes {
		public Map<String, List<Shape>> groups = new LinkedHashMap<>(Map.of("all", List.of(new Circle(), new Shape())));
		public Circle circle = new Circle();
	}

	@Test
	void updateKeepsTheDiscriminatorTheUserWrote(@TempDir Path directory) throws Exception {
		for (Class<? extends Empty> model : List.of(Empty.class, WithA.class, WithB.class)) {
			Path file = write(directory, SECTIONS);

			for (int round = 0; round < 2; round++) {
				assertUsersSections(configura().update(file, model));
				JsonNode written = configura().readNode(file);
				assertEquals("b", written.at("/one/type").asText());
				assertEquals("b", written.at("/many/x/type").asText());
				assertEquals("b", written.at("/keyed/0/type").asText());
			}
		}
	}

	@Test
	void mergeKeepsTheDiscriminatorTheUserWrote(@TempDir Path directory) throws Exception {
		for (Empty model : List.of(new Empty(), new WithA(), new WithB()))
			assertUsersSections(configura().merge(write(directory, SECTIONS), model));
	}

	@Test
	void updateStillDropsAKeyNeitherTheSubtypeNorTheFeatureReads(@TempDir Path directory) throws Exception {
		Path file = write(directory, "many: {x: {type: b, size: 3, sise: 4}}\n");

		configura().update(file, Empty.class);

		assertFalse(configura().readNode(file).at("/many/x").has("sise"));
	}

	@Test
	void defaultsAreWrittenWithTheirDiscriminator(@TempDir Path directory) throws Exception {
		Path file = write(directory, "");

		for (int round = 0; round < 2; round++) {
			WithB updated = configura().update(file, WithB.class);
			assertInstanceOf(B.class, updated.one);
			assertInstanceOf(B.class, updated.many.get("x"));
			assertInstanceOf(B.class, updated.keyed.get(0));
		}
		assertInstanceOf(B.class, configura().read(file, WithB.class).one);
	}

	@Test
	void aFileConfiguraWroteIsNotRefused(@TempDir Path directory) throws Exception {
		Configura configura = configura(UnknownFieldPolicy.REJECT);
		Path file = write(directory, "");

		configura.update(file, WithB.class);
		assertInstanceOf(B.class, configura.update(file, WithB.class).one);

		configura.update(write(directory, ""), Shapes.class);
		configura.update(file, Shapes.class);
	}

	@Test
	void anUnsetDiscriminatorFieldDoesNotTurnADefaultIntoTheDefaultSubtype(@TempDir Path directory) throws Exception {
		TypedHolder updated = configura().update(write(directory, ""), TypedHolder.class);

		assertEquals("b", assertInstanceOf(TypedB.class, updated.one).type);
	}

	@Test
	void entriesAreMergedAsTheirOwnSubtypeRatherThanTheDefaultOne(@TempDir Path directory) throws Exception {
		Path file = write(directory, "many: {x: {type: b, size: 3}}\n");

		TypedHolder updated = configura().update(file, TypedHolder.class);

		assertEquals(3, assertInstanceOf(TypedB.class, updated.many.get("x")).size);
	}

	@Test
	void theMappingClosestToTheValueNamesItWhereItsBaseIsDeclared(@TempDir Path directory) throws Exception {
		Path file = write(directory, "");

		Shapes updated = configura().update(file, Shapes.class);

		JsonNode written = configura().readNode(file);
		assertInstanceOf(Circle.class, updated.groups.get("all").get(0));
		assertEquals("CIRCLE", written.at("/groups/all/0/kind").asText());
		assertEquals("PLAIN", written.at("/groups/all/1/kind").asText());
		assertFalse(written.get("circle").has("kind"));
	}

	@Test
	void aRootNamedByItsDiscriminatorKeepsWhatOnlyTheSubtypeReads(@TempDir Path directory) throws Exception {
		Path file = write(directory, "kind: CIRCLE\nradius: 3\n");

		for (int round = 0; round < 2; round++)
			assertEquals(3, assertInstanceOf(Circle.class, configura().update(file, Shape.class)).radius);
	}

	@Test
	void aTrackedSectionKeepsItsTypeWhenTheDefaultTypeChanges(@TempDir Path directory) throws Exception {
		Configura configura = configura().toBuilder().trackDefaults().build();
		Path file = write(directory, "");

		configura.update(file, WithA.class);
		for (int round = 0; round < 2; round++) {
			WithB updated = configura.update(file, WithB.class);
			assertEquals("red", assertInstanceOf(A.class, updated.one).color);
			assertInstanceOf(A.class, updated.many.get("x"));
			assertInstanceOf(A.class, updated.keyed.get(0));
		}
	}

	@Test
	void aDiscriminatorTheUserChangedIsKeptWhileDefaultsAreTracked(@TempDir Path directory) throws Exception {
		Configura configura = configura().toBuilder().trackDefaults().build();
		Path file = write(directory, "");

		configura.update(file, WithA.class);
		Files.writeString(file, SECTIONS);

		for (int round = 0; round < 2; round++) assertUsersSections(configura.update(file, WithA.class));
		assertUsersSections(configura.update(file, WithB.class));
	}

	@Test
	void updateGivesASectionTheDefaultsOfItsOwnSubtype(@TempDir Path directory) throws Exception {
		for (UnknownFieldPolicy policy : UnknownFieldPolicy.values()) {
			for (Class<? extends Empty> model : List.of(WithA.class, WithB.class)) {
				Path file = write(directory, SPARSE_SECTIONS);

				for (int round = 0; round < 2; round++) {
					configura(policy).update(file, model);
					assertOwnDefaults(configura().readNode(file), 1);
				}
			}
		}
	}

	@Test
	void updateAcceptsTheUsersSubtypeAgainWhileNamesAreRefused(@TempDir Path directory) throws Exception {
		Path file = write(directory, SECTIONS);

		for (int round = 0; round < 2; round++) {
			assertUsersSections(configura(UnknownFieldPolicy.REJECT).update(file, WithA.class));
			assertOwnDefaults(configura().readNode(file), 3);
		}
	}

	@Test
	void mergeGivesASectionTheDefaultsOfItsOwnSubtype(@TempDir Path directory) throws Exception {
		for (UnknownFieldPolicy policy : UnknownFieldPolicy.values()) {
			Configura configura = configura(policy).toBuilder().defaults(LargeB.class).build();

			WithA merged = configura.merge(write(directory, SPARSE_SECTIONS), new WithA());

			assertEquals(7, assertInstanceOf(B.class, merged.one).size);
			assertEquals(7, assertInstanceOf(B.class, merged.many.get("x")).size);
			assertEquals(7, assertInstanceOf(B.class, merged.keyed.get(0)).size);
		}
	}

	@Test
	void aSectionWithoutADefaultGetsThoseOfItsSubtype(@TempDir Path directory) throws Exception {
		Path file = write(directory, "one: {type: b}\n");

		configura().update(file, Empty.class);

		assertEquals(1, configura().readNode(file).at("/one/size").asInt());
	}

	@Test
	void aSectionThatNamesNoSubtypeIsNotTurnedIntoThatOfTheDefault(@TempDir Path directory) throws Exception {
		Path file = write(directory, "one: {color: green}\n");

		for (int round = 0; round < 2; round++) {
			TypedHolder updated = configura().update(file, TypedHolder.class);
			assertEquals("green", assertInstanceOf(TypedA.class, updated.one).color);
		}
	}

	@Test
	void aSectionThatChoosesNoSubtypeTakesTheDefault(@TempDir Path directory) throws Exception {
		assertEquals("red", assertInstanceOf(A.class, configura().update(write(directory, "one: {}\n"), WithA.class).one).color);

		Path file = write(directory, "one: {color: blue}\n");
		assertEquals("blue", assertInstanceOf(A.class, configura().update(file, WithA.class).one).color);
	}

	@Test
	void aRootGetsTheDefaultsOfTheSubtypeItNames(@TempDir Path directory) throws Exception {
		Path file = write(directory, "kind: CIRCLE\n");

		for (int round = 0; round < 2; round++) {
			configura(UnknownFieldPolicy.REJECT).update(file, Shape.class);
			assertEquals(360, configura().readNode(file).get("corners").asInt());
		}
	}

	@Test
	void defaultsOfDifferentSubtypesAreNotMixed(@TempDir Path directory) throws Exception {
		Path file = write(directory, "");

		for (int round = 0; round < 2; round++) {
			configura(UnknownFieldPolicy.REJECT).update(file, Nested.class);
			JsonNode section = configura().readNode(file).get("section");
			assertFalse(section.get("one").has("color"));
			assertFalse(section.at("/many/x").has("color"));
		}
	}

	@Test
	void anEntryOfAMapInAMapGetsTheDefaultsOfItsOwnSubtype(@TempDir Path directory) throws Exception {
		Path file = write(directory, "groups: {all: {x: {type: b}}}\n");

		for (int round = 0; round < 2; round++) {
			configura(UnknownFieldPolicy.REJECT).update(file, Nested.class);
			JsonNode entry = configura().readNode(file).at("/groups/all/x");
			assertEquals(1, entry.get("size").asInt());
			assertFalse(entry.has("color"));
		}
	}

	@Test
	void aTrackedSectionThatKeepsItsTypeGetsNothingOfTheNewDefault(@TempDir Path directory) throws Exception {
		Configura configura = configura(UnknownFieldPolicy.REJECT).toBuilder().trackDefaults().build();
		Path file = write(directory, "");

		configura.update(file, WithGreenA.class);
		for (int round = 0; round < 3; round++) {
			configura.update(file, WithB.class);
			JsonNode written = configura.readNode(file);
			for (String section : List.of("/one", "/many/x", "/keyed/0")) {
				assertEquals("green", written.at(section + "/color").asText());
				assertFalse(written.at(section).has("size"));
			}
		}
	}

	@Test
	void aTrackedSectionKeepsItsInferredTypeAndValues(@TempDir Path directory) throws Exception {
		Configura configura = configura().toBuilder().trackDefaults().build();
		Path file = write(directory, "");

		configura.update(file, WithServers.class);
		for (int round = 0; round < 3; round++) {
			WithWorlds updated = configura.update(file, WithWorlds.class);
			assertEquals(List.of("arena"), assertInstanceOf(Servers.class, updated.scope).servers);
		}
		assertFalse(configura.readNode(file).get("scope").has("worlds"));
	}

	@Test
	void valuesOfASubtypeTheUserChoseFollowItsDefaults(@TempDir Path directory) throws Exception {
		Configura first = configura().toBuilder().trackDefaults().build();
		Configura second = first.toBuilder().defaults(LargeB.class).build();
		Path file = write(directory, "");

		first.update(file, WithA.class);
		Files.writeString(file, SPARSE_SECTIONS);
		first.update(file, WithA.class);
		assertOwnDefaults(first.readNode(file), 1);

		second.update(file, WithA.class);
		assertOwnDefaults(second.readNode(file), 7);
	}

	private static void assertOwnDefaults(JsonNode written, int size) {
		for (String section : List.of("/one", "/many/x", "/keyed/0")) {
			assertEquals("b", written.at(section + "/type").asText());
			assertEquals(size, written.at(section + "/size").asInt());
			assertFalse(written.at(section).has("color"));
		}
	}

	private static void assertUsersSections(Empty model) {
		assertEquals(3, assertInstanceOf(B.class, model.one).size);
		assertEquals(3, assertInstanceOf(B.class, model.many.get("x")).size);
		assertEquals(3, assertInstanceOf(B.class, model.keyed.get(0)).size);
	}

	private static Path write(Path directory, String content) throws Exception {
		return Files.writeString(directory.resolve("settings.yml"), content);
	}

	private static Configura configura() {
		return configura(UnknownFieldPolicy.DROP);
	}

	private static Configura configura(UnknownFieldPolicy policy) {
		return Configura.builder()
				.feature(PolymorphicFeature.defaults())
				.mergeBehavior(MergeBehavior.builder().unknownFields(policy).build())
				.build();
	}
}

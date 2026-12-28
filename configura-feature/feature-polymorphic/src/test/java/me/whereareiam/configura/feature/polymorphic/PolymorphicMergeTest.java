package me.whereareiam.configura.feature.polymorphic;

import com.fasterxml.jackson.databind.JsonNode;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.feature.polymorphic.api.annotation.Polymorphic;
import me.whereareiam.configura.merge.MergeBehavior;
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
 * What a merge does with a discriminator that no subtype has a field for, in the file and in the defaults.
 */
class PolymorphicMergeTest {
	private static final String SECTIONS = """
			one: {type: b, size: 3}
			many: {x: {type: b, size: 3}}
			keyed: [{type: b, id: x, size: 3}]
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
		Configura configura = Configura.builder()
				.feature(PolymorphicFeature.defaults())
				.mergeBehavior(MergeBehavior.builder().unknownFields(UnknownFieldPolicy.REJECT).build())
				.build();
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

	private static void assertUsersSections(Empty model) {
		assertEquals(3, assertInstanceOf(B.class, model.one).size);
		assertEquals(3, assertInstanceOf(B.class, model.many.get("x")).size);
		assertEquals(3, assertInstanceOf(B.class, model.keyed.get(0)).size);
	}

	private static Path write(Path directory, String content) throws Exception {
		return Files.writeString(directory.resolve("settings.yml"), content);
	}

	private static Configura configura() {
		return Configura.builder().feature(PolymorphicFeature.defaults()).build();
	}
}

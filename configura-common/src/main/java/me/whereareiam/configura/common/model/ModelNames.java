package me.whereareiam.configura.common.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyName;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.util.NameTransformer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names one model type has in a document: what Jackson reads or writes for it. A property has one
 * name of its own, under which it is written, and may be read by aliases. An unwrapped property has no
 * name; those of its type stand in its place.
 */
public final class ModelNames {
	private final Map<String, ModelProperty> properties = new LinkedHashMap<>();
	private final List<ModelProperty> held = new ArrayList<>();
	private final Map<ModelProperty, NameTransformer> unwrapped = new LinkedHashMap<>();
	private final Map<String, List<String>> aliases = new HashMap<>();
	private final Map<String, String> ownNames = new HashMap<>();
	private final Set<String> ignored;
	private final boolean ignoresUnknown;
	private boolean readsAny;

	ModelNames(Models models, ObjectMapper mapper, JavaType type) {
		DeserializationConfig config = mapper.getDeserializationConfig();
		BeanDescription model = config.introspect(type);
		JsonIgnoreProperties.Value ignorals = config.getAnnotationIntrospector().findPropertyIgnoralByName(config, model.getClassInfo());

		this.ignored = ignorals.getIgnored();
		this.ignoresUnknown = ignorals.getIgnoreUnknown();
		this.readsAny = model.findAnySetterAccessor() != null;
		if (type.isContainerType()) return;

		for (BeanPropertyDefinition definition : model.findProperties())
			add(new ModelProperty(definition, config, type.getRawClass(), isRead(definition)), definition);

		// A name a type only writes, such as that of a getter, counts too: Configura puts it into the file.
		List<BeanPropertyDefinition> written = mapper.getSerializationConfig().<BeanDescription>introspect(type).findProperties();
		for (BeanPropertyDefinition definition : written) {
			ModelProperty property = new ModelProperty(definition, config, type.getRawClass(), false);
			if (property.unwrapper() == null) properties.putIfAbsent(property.name(), property);
		}

		unwrapped.forEach((property, transformer) -> addUnwrapped(models, property.type(), transformer));
		aliases.forEach((name, others) -> others.forEach(alias -> ownNames.putIfAbsent(alias, name)));
		ownNames.keySet().removeAll(properties.keySet());
	}

	/**
	 * Returns the property of a name.
	 *
	 * @param ownName name that is not an alias
	 * @return its property, or null when the type has none of that name
	 */
	public @Nullable ModelProperty property(@NotNull String ownName) {
		return properties.get(ownName);
	}

	/**
	 * Returns the properties that fields hold, in the order Jackson has them. An unwrapped one
	 * is among them itself, rather than the properties of its type.
	 *
	 * @return properties that can have defaults of their own
	 */
	public @NotNull List<ModelProperty> held() {
		return List.copyOf(held);
	}

	/**
	 * Puts the values of a section where the property that holds it has them in its owner: as they are,
	 * or under the names the owner gives them when the property is unwrapped.
	 *
	 * @param property one of the {@link #held()}
	 * @param values   values by the names of the property's type
	 * @return the values by the names of this type, or null when the property has a section of its own
	 */
	public @Nullable ObjectNode unwrap(@NotNull ModelProperty property, @NotNull ObjectNode values) {
		NameTransformer transformer = unwrapped.get(property);
		if (transformer == null) return null;

		ObjectNode outer = values.objectNode();
		values.properties().forEach(entry -> outer.set(transformer.transform(entry.getKey()), entry.getValue()));

		return outer;
	}

	/**
	 * Returns the own name of the property an alias stands for.
	 *
	 * @param name name in a document
	 * @return the property's own name, or the name itself when it is no alias
	 */
	public @NotNull String ownName(@NotNull String name) {
		return ownNames.getOrDefault(name, name);
	}

	/**
	 * Picks the name a section gives a property by: its own, or else the first of its aliases, in the
	 * order the model declares them, that the section has.
	 *
	 * @param section section of this type
	 * @param ownName own name of the property
	 * @return the name to read, which is the own name when the section has none of them
	 */
	public @NotNull String writtenName(@NotNull JsonNode section, @NotNull String ownName) {
		if (section.has(ownName)) return ownName;

		return aliases.getOrDefault(ownName, List.of()).stream()
				.filter(alias -> section.has(alias) && ownName(alias).equals(ownName))
				.findFirst()
				.orElse(ownName);
	}

	/**
	 * Tells whether the model takes a name none of its properties has.
	 *
	 * @param name name in a document
	 * @return whether it is no mistake there
	 */
	public boolean accepts(@NotNull String name) {
		return readsAny || ignoresUnknown || ignored.contains(name);
	}

	/**
	 * Tells whether a value of that name reaches the model.
	 *
	 * @param name name in a document
	 * @return whether Jackson reads it, into a property or an any-setter
	 */
	public boolean reads(@NotNull String name) {
		if (ignored.contains(name)) return false;

		ModelProperty property = properties.get(name);

		return readsAny || property != null && property.isRead();
	}

	private void add(ModelProperty property, BeanPropertyDefinition definition) {
		if (property.field() != null) held.add(property);

		NameTransformer transformer = property.unwrapper();
		if (transformer != null) {
			unwrapped.put(property, transformer);
			return;
		}

		add(property, definition.findAliases().stream().map(PropertyName::getSimpleName).toList());
	}

	private void add(ModelProperty property, List<String> others) {
		if (properties.putIfAbsent(property.name(), property) == null && !others.isEmpty())
			aliases.put(property.name(), others);
	}

	/** An unwrapped type gets every name its owner has no property for, so it reads what the owner may. */
	private void addUnwrapped(Models models, JavaType type, NameTransformer transformer) {
		ModelNames inner = models.names(type);
		readsAny |= inner.readsAny || !models.tellsNames(type);

		inner.properties.forEach((name, property) -> add(
				property.unwrappedAs(transformer.transform(name)),
				inner.aliases.getOrDefault(name, List.of()).stream().map(transformer::transform).toList()
		));
	}

	/** Jackson reads a property it can set, and fills a collection or map it can only get. */
	private static boolean isRead(BeanPropertyDefinition definition) {
		return definition.couldDeserialize() || definition.getPrimaryType().isContainerType();
	}
}

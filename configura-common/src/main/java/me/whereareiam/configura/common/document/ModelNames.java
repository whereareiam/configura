package me.whereareiam.configura.common.document;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyName;
import com.fasterxml.jackson.databind.deser.DefaultDeserializationContext;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.util.NameTransformer;
import me.whereareiam.configura.exception.ConfigException;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The names one model type has in a document: what Jackson reads or writes for it. A property has one
 * name of its own, under which it is written, and may be read by aliases.
 */
final class ModelNames {
	private final Map<String, BeanPropertyDefinition> properties = new HashMap<>();
	private final Map<String, List<String>> aliases = new HashMap<>();
	private final Map<String, String> ownNames = new HashMap<>();
	private final Set<String> ignored;
	private final boolean open;

	private ModelNames(ObjectMapper mapper, JavaType type) {
		DeserializationConfig config = mapper.getDeserializationConfig();
		BeanDescription model = config.introspect(type);
		JsonIgnoreProperties.Value ignorals = config.getAnnotationIntrospector().findPropertyIgnoralByName(config, model.getClassInfo());

		this.ignored = ignorals.getIgnored();
		this.open = model.findAnySetterAccessor() != null || ignorals.getIgnoreUnknown();

		for (BeanPropertyDefinition property : model.findProperties()) {
			// An unwrapped section also has its own name: the defaults write it there.
			add(property.getName(), property, property.findAliases().stream().map(PropertyName::getSimpleName).toList());

			NameTransformer unwrapped = unwrapped(config, property);
			if (unwrapped != null) addUnwrapped(new ModelNames(mapper, property.getPrimaryType()), unwrapped);
		}

		// A name a type only writes, such as that of a getter, counts too: Configura puts it into the file.
		List<BeanPropertyDefinition> written = mapper.getSerializationConfig().<BeanDescription>introspect(type).findProperties();
		for (BeanPropertyDefinition property : written)
			properties.putIfAbsent(property.getName(), property);

		aliases.forEach((name, others) -> others.forEach(alias -> ownNames.putIfAbsent(alias, name)));
		ownNames.keySet().removeAll(properties.keySet());
	}

	/**
	 * Reads the names of a type.
	 *
	 * @return the names, or null when the type is read by a deserializer that does not tell them
	 */
	static @Nullable ModelNames of(ObjectMapper mapper, JavaType type) {
		return tellsNames(mapper, type) ? new ModelNames(mapper, type) : null;
	}

	/** Returns the property of a name that is its own, not an alias. */
	@Nullable BeanPropertyDefinition property(String ownName) {
		return properties.get(ownName);
	}

	/** Returns the own name of the property an alias stands for, or the name itself. */
	String ownName(String name) {
		return ownNames.getOrDefault(name, name);
	}

	/**
	 * Picks the name a section gives a property by: its own, or else the first of its aliases, in the
	 * order the model declares them, that the section has.
	 */
	String writtenName(JsonNode section, String ownName) {
		if (section.has(ownName)) return ownName;

		return aliases.getOrDefault(ownName, List.of()).stream()
				.filter(alias -> section.has(alias) && ownName(alias).equals(ownName))
				.findFirst()
				.orElse(ownName);
	}

	/** Tells whether the model takes a name none of its properties has. */
	boolean accepts(String name) {
		return open || ignored.contains(name);
	}

	private void add(String name, BeanPropertyDefinition property, List<String> others) {
		properties.put(name, property);
		if (!others.isEmpty()) aliases.put(name, others);
	}

	private void addUnwrapped(ModelNames inner, NameTransformer transformer) {
		inner.properties.forEach((name, property) -> {
			List<String> others = new ArrayList<>();
			for (String alias : inner.aliases.getOrDefault(name, List.of())) others.add(transformer.transform(alias));

			add(transformer.transform(name), property, others);
		});
	}

	private static @Nullable NameTransformer unwrapped(DeserializationConfig config, BeanPropertyDefinition property) {
		AnnotatedMember member = property.getPrimaryMember();
		if (member == null) return null;

		return config.getAnnotationIntrospector().findUnwrappingNameTransformer(member);
	}

	/** Tells whether a type is read property by property, rather than by a deserializer of its own. */
	private static boolean tellsNames(ObjectMapper mapper, JavaType type) {
		DeserializationConfig config = mapper.getDeserializationConfig();
		AnnotationIntrospector annotations = config.getAnnotationIntrospector();
		if (annotations.findTypeResolver(config, config.introspectClassAnnotations(type).getClassInfo(), type) != null) return false;

		try {
			DefaultDeserializationContext blueprint = (DefaultDeserializationContext) mapper.getDeserializationContext();
			return blueprint.createDummyInstance(config).findRootValueDeserializer(type).getKnownPropertyNames() != null;
		} catch (JsonMappingException e) {
			throw new ConfigException("Failed to read the names of " + type.getRawClass().getName(), e);
		}
	}
}

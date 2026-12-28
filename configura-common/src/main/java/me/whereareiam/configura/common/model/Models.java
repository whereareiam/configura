package me.whereareiam.configura.common.model;

import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DefaultDeserializationContext;
import lombok.RequiredArgsConstructor;
import me.whereareiam.configura.document.DocumentProcessor;
import me.whereareiam.configura.document.DocumentTypeContext;
import me.whereareiam.configura.exception.ConfigException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What documents are bound to, as Jackson sees it: which model type a section has and which names that
 * type has. Everything that relates a document to a model asks here, so all of them agree with what
 * Jackson reads and writes.
 */
@RequiredArgsConstructor
public final class Models {
	private final ObjectMapper mapper;
	private final DocumentProcessor documents;

	private final Map<JavaType, ModelNames> names = new ConcurrentHashMap<>();
	private final Map<JavaType, Boolean> told = new ConcurrentHashMap<>();

	/**
	 * Returns the type of a class as Jackson describes it.
	 *
	 * @param type model class
	 * @return its type
	 */
	public @NotNull JavaType type(@NotNull Class<?> type) {
		return mapper.constructType(type);
	}

	/**
	 * Returns what a section is bound to, whose type a feature may make a more specific one.
	 *
	 * @param declared type the model declares
	 * @param context  where the section is, or null for the root
	 * @return the section's types and what is read in it
	 */
	public @NotNull ModelSection section(@NotNull JavaType declared, @Nullable DocumentTypeContext context) {
		Class<?> raw = declared.getRawClass();
		Class<?> resolved = documents.resolveType(raw, context);

		return new ModelSection(this, declared, resolved == raw ? declared : type(resolved), documents.ownKeys(raw));
	}

	/**
	 * Finds out what a section is bound to and whether the model's default there is of the same type.
	 * A section that is missing, empty, or of a base type nothing can be made of chooses no type, so
	 * it has the one of the default.
	 *
	 * @param declared type the model declares
	 * @param written  where the section is in the file, without a node when the file lacks it
	 * @param supplied where the section is in the defaults, without a node when they lack it
	 * @return the section beside its default
	 */
	public @NotNull SectionMatch match(
			@NotNull JavaType declared,
			@NotNull DocumentTypeContext written,
			@NotNull DocumentTypeContext supplied
	) {
		JavaType defaultType = section(declared, supplied).type();
		JsonNode node = written.getCurrentNode();
		if (node != null && !(node.isObject() && node.isEmpty())) {
			ModelSection section = section(declared, written);
			if (!section.type().isAbstract()) return new SectionMatch(section, defaultType);
		}

		DocumentTypeContext completed = new DocumentTypeContext(
				supplied.getCurrentNode(),
				written.getParentNode(),
				written.getField(),
				written.getFieldName(),
				written.getMapKey(),
				written.getKeyedListEntryKey()
		);

		return new SectionMatch(section(declared, completed), defaultType);
	}

	/**
	 * Returns the declared type of what a type has under a key.
	 *
	 * @param owner type of a section or map
	 * @param key   own name of a property, or key of a map
	 * @return type of the property or of the map's values, or {@link Object} when nothing is known of the key
	 */
	public @NotNull JavaType declaredType(@NotNull JavaType owner, @NotNull String key) {
		if (owner.isMapLikeType()) return owner.getContentType();

		ModelProperty property = names(owner).property(key);

		return property == null ? type(Object.class) : property.type();
	}

	/**
	 * Returns the names of a type, also of one that is read by a deserializer that does not
	 * {@linkplain #tellsNames(JavaType) tell them}; its names are then those of its properties, which
	 * is what Jackson writes.
	 *
	 * @param type type of a section
	 * @return its names
	 */
	public @NotNull ModelNames names(@NotNull JavaType type) {
		ModelNames known = names.get(type);
		if (known != null) return known;

		ModelNames read = new ModelNames(this, mapper, type);
		ModelNames earlier = names.putIfAbsent(type, read);

		return earlier == null ? read : earlier;
	}

	/**
	 * Tells whether a type is read property by property, rather than by a deserializer of its own,
	 * which may read any name.
	 *
	 * @param type type of a section
	 * @return whether its names are all it reads
	 */
	public boolean tellsNames(@NotNull JavaType type) {
		return told.computeIfAbsent(type, this::askDeserializer);
	}

	private boolean askDeserializer(JavaType type) {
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

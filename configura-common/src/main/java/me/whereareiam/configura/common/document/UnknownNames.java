package me.whereareiam.configura.common.document;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DefaultDeserializationContext;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.util.NameTransformer;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.document.DocumentProcessor;
import me.whereareiam.configura.document.DocumentTypeContext;
import me.whereareiam.configura.document.DocumentTypeResolver;
import me.whereareiam.configura.exception.ConfigException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the names of a document that no model has, at every level, before anything is merged or bound.
 * <p>
 * Which names a type has is what Jackson reads or writes for it, so that a file Configura wrote is
 * never refused. An alias is not among them: the merge knows a value by its own name alone and would
 * put the default beside it. Below {@link PreserveUnknownFields}, and in a value whose deserializer
 * does not tell its names, nothing is looked at.
 */
public final class UnknownNames {
	private final ObjectMapper mapper;
	private final DocumentProcessor documents;
	private final List<DocumentTypeResolver> typeResolvers;
	private final Set<String> reservedKeys;

	/**
	 * @param mapper        mapper documents are bound with
	 * @param documents     resolves the types of a document's sections
	 * @param typeResolvers resolvers of the registered features, which name the keys they read themselves
	 * @param reservedKeys  top-level keys the registered features own
	 */
	public UnknownNames(
			@NotNull ObjectMapper mapper,
			@NotNull DocumentProcessor documents,
			@NotNull List<DocumentTypeResolver> typeResolvers,
			@NotNull Set<String> reservedKeys
	) {
		this.mapper = mapper;
		this.documents = documents;
		this.typeResolvers = List.copyOf(typeResolvers);
		this.reservedKeys = Set.copyOf(reservedKeys);
	}

	/**
	 * Refuses a document that has a name its model does not know.
	 *
	 * @param document what was read
	 * @param type     model of the document
	 * @param origin   where the document comes from, for the message
	 * @throws ConfigException naming every such place, as in {@code servers[1].retry.atempts}
	 */
	public void refuse(@Nullable JsonNode document, @NotNull Class<?> type, @NotNull String origin) {
		List<String> unknown = new ArrayList<>();
		DocumentTypeContext context = new DocumentTypeContext(document, null, null, null, null, null);
		section(document, mapper.constructType(type), context, "", unknown);
		if (unknown.isEmpty()) return;

		throw new ConfigException((unknown.size() == 1 ? "Unknown name in " : "Unknown names in ") + origin + ": " + String.join(", ", unknown));
	}

	private void value(JsonNode node, JavaType type, DocumentTypeContext context, String path, List<String> unknown) {
		if (type.isMapLikeType()) {
			if (!node.isObject()) return;

			node.properties().forEach(entry -> value(
					entry.getValue(),
					type.getContentType(),
					entryContext(entry.getValue(), context.getField(), entry.getKey(), null),
					child(path, entry.getKey()),
					unknown
			));
			return;
		}

		if (type.isCollectionLikeType() || type.isArrayType()) {
			for (int position = 0; node.isArray() && position < node.size(); position++) {
				JsonNode entry = node.get(position);
				DocumentTypeContext entryContext = entryContext(entry, context.getField(), null, entryKey(context.getField(), entry));
				value(entry, type.getContentType(), entryContext, path + "[" + position + "]", unknown);
			}
			return;
		}

		section(node, type, context, path, unknown);
	}

	private void section(
			@Nullable JsonNode node,
			JavaType declaredType,
			DocumentTypeContext context,
			String path,
			List<String> unknown
	) {
		if (node == null || !node.isObject()) return;

		Class<?> declared = declaredType.getRawClass();
		Class<?> resolved = documents.resolveType(declared, context);
		if (declared.isAnnotationPresent(PreserveUnknownFields.class) || resolved.isAnnotationPresent(PreserveUnknownFields.class)) return;

		JavaType type = resolved == declared ? declaredType : mapper.constructType(resolved);
		if (!tellsNames(type)) return;

		BeanDescription model = mapper.getDeserializationConfig().introspect(type);
		Map<String, BeanPropertyDefinition> properties = properties(type);
		boolean open = acceptsAnyName(model);

		node.properties().forEach(entry -> {
			String name = entry.getKey();
			BeanPropertyDefinition property = properties.get(name);
			if (property != null) {
				property(entry.getValue(), node, property, child(path, name), unknown);
				return;
			}

			if (!open && !ignored(model).contains(name) && !ownedByFeature(name, declared, path))
				unknown.add(child(path, name));
		});
	}

	private void property(
			JsonNode node,
			JsonNode parent,
			BeanPropertyDefinition property,
			String path,
			List<String> unknown
	) {
		if (readsValueItself(property)) return;

		Field field = property.getField() == null ? null : property.getField().getAnnotated();
		if (field != null && field.isAnnotationPresent(PreserveUnknownFields.class)) return;

		value(node, property.getPrimaryType(), new DocumentTypeContext(node, parent, field, property.getName(), null, null), path, unknown);
	}

	/**
	 * Lists what a type reads or writes by name. A name it only writes, such as that of a getter, counts
	 * too, since Configura puts it into the file.
	 */
	private Map<String, BeanPropertyDefinition> properties(JavaType type) {
		Map<String, BeanPropertyDefinition> properties = new HashMap<>();
		List<BeanPropertyDefinition> read = mapper.getDeserializationConfig().introspect(type).findProperties();
		for (BeanPropertyDefinition property : read) {
			// An unwrapped section also has its own name: the defaults write it there.
			properties.put(property.getName(), property);

			NameTransformer unwrapped = unwrapped(property);
			if (unwrapped != null) properties(property.getPrimaryType()).forEach((name, inner) -> properties.put(unwrapped.transform(name), inner));
		}

		List<BeanPropertyDefinition> written = mapper.getSerializationConfig().<BeanDescription>introspect(type).findProperties();
		for (BeanPropertyDefinition property : written)
			properties.putIfAbsent(property.getName(), property);

		return properties;
	}

	/** Tells whether a type is read property by property, rather than by a deserializer of its own. */
	private boolean tellsNames(JavaType type) {
		DeserializationConfig config = mapper.getDeserializationConfig();
		BeanDescription model = config.introspectClassAnnotations(type);
		if (config.getAnnotationIntrospector().findTypeResolver(config, model.getClassInfo(), type) != null) return false;

		try {
			DefaultDeserializationContext blueprint = (DefaultDeserializationContext) mapper.getDeserializationContext();
			return blueprint.createDummyInstance(config).findRootValueDeserializer(type).getKnownPropertyNames() != null;
		} catch (JsonMappingException e) {
			throw new ConfigException("Failed to read the names of " + type.getRawClass().getName(), e);
		}
	}

	/** Tells whether annotations of a property read its value in another way than its type does. */
	private boolean readsValueItself(BeanPropertyDefinition property) {
		AnnotatedMember member = property.getPrimaryMember();
		if (member == null) return true;

		DeserializationConfig config = mapper.getDeserializationConfig();
		AnnotationIntrospector annotations = config.getAnnotationIntrospector();
		JavaType type = property.getPrimaryType();

		return annotations.findDeserializer(member) != null
				|| annotations.findContentDeserializer(member) != null
				|| annotations.findDeserializationConverter(member) != null
				|| annotations.findDeserializationContentConverter(member) != null
				|| annotations.findPropertyTypeResolver(config, member, type) != null
				|| type.isContainerType() && annotations.findPropertyContentTypeResolver(config, member, type) != null;
	}

	private @Nullable NameTransformer unwrapped(BeanPropertyDefinition property) {
		AnnotatedMember member = property.getPrimaryMember();
		if (member == null) return null;

		return mapper.getDeserializationConfig().getAnnotationIntrospector().findUnwrappingNameTransformer(member);
	}

	private boolean acceptsAnyName(BeanDescription model) {
		return model.findAnySetterAccessor() != null || ignorals(model).getIgnoreUnknown();
	}

	private Set<String> ignored(BeanDescription model) {
		return ignorals(model).getIgnored();
	}

	private JsonIgnoreProperties.Value ignorals(BeanDescription model) {
		DeserializationConfig config = mapper.getDeserializationConfig();
		return config.getAnnotationIntrospector().findPropertyIgnoralByName(config, model.getClassInfo());
	}

	private boolean ownedByFeature(String name, Class<?> declaredType, String path) {
		if (path.isEmpty() && reservedKeys.contains(name)) return true;

		return typeResolvers.stream().anyMatch(resolver -> resolver.ownKeys(declaredType).contains(name));
	}

	private static DocumentTypeContext entryContext(
			JsonNode entry,
			@Nullable Field field,
			@Nullable String mapKey,
			@Nullable String keyedListEntryKey
	) {
		return new DocumentTypeContext(entry, null, field, field == null ? null : field.getName(), mapKey, keyedListEntryKey);
	}

	private static @Nullable String entryKey(@Nullable Field list, JsonNode entry) {
		Merge merge = list == null ? null : list.getAnnotation(Merge.class);
		if (merge == null || merge.key().isEmpty()) return null;

		JsonNode key = entry.get(merge.key());
		return key == null || !key.isValueNode() || key.isNull() ? null : key.asText();
	}

	private static String child(String path, String name) {
		return path.isEmpty() ? name : path + "." + name;
	}
}

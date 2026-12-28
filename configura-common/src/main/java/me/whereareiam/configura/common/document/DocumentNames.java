package me.whereareiam.configura.common.document;

import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.node.ObjectNode;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.document.DocumentProcessor;
import me.whereareiam.configura.document.DocumentTypeResolver;
import me.whereareiam.configura.exception.ConfigException;
import me.whereareiam.configura.type.UnknownFieldPolicy;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relates the names of a document to its model, at every level, before anything is merged or bound.
 * <p>
 * A value written under a {@code @JsonAlias} is put under the property's own name, the only one the
 * merge, the defaults and their record know. Where a section has both, the own name wins and the alias
 * is dropped. {@link UnknownFieldPolicy#REJECT} refuses a document instead of dropping an alias, or
 * when it has a name no model has.
 * <p>
 * Which names a type has is what Jackson reads or writes for it, so that a file Configura wrote is never
 * refused. A value whose deserializer does not tell its names is not looked into. Below
 * {@link PreserveUnknownFields} every name is accepted.
 */
public final class DocumentNames {
	private final ObjectMapper mapper;
	private final DocumentProcessor documents;
	private final List<DocumentTypeResolver> typeResolvers;
	private final Set<String> reservedKeys;
	private final boolean rejects;

	private final Map<JavaType, Optional<ModelNames>> models = new ConcurrentHashMap<>();

	/**
	 * @param mapper        mapper documents are bound with
	 * @param documents     resolves the types of a document's sections
	 * @param typeResolvers resolvers of the registered features, which name the keys they read themselves
	 * @param reservedKeys  top-level keys the registered features own
	 * @param policy        what happens to names no model has
	 */
	public DocumentNames(
			@NotNull ObjectMapper mapper,
			@NotNull DocumentProcessor documents,
			@NotNull List<DocumentTypeResolver> typeResolvers,
			@NotNull Set<String> reservedKeys,
			@NotNull UnknownFieldPolicy policy
	) {
		this.mapper = mapper;
		this.documents = documents;
		this.typeResolvers = List.copyOf(typeResolvers);
		this.reservedKeys = Set.copyOf(reservedKeys);
		this.rejects = policy == UnknownFieldPolicy.REJECT;
	}

	/**
	 * Puts every value of a document under its property's own name.
	 *
	 * @param document what was read, which is changed
	 * @param type     model of the document
	 * @param origin   where the document comes from, for the message
	 * @throws ConfigException when unknown names are refused, naming every such place as the document
	 *                         writes it, as in {@code servers[1].retry.atempts}
	 */
	public void resolve(@NotNull JsonNode document, @NotNull Class<?> type, @NotNull String origin) {
		resolve(document, type, origin, DocumentPlace.root(null, false));
	}

	/**
	 * Does so for one of several files, before it is laid over the ones below it. The files below may
	 * be what tells the type of a section, and the files above as well, so a name is not called unknown
	 * before the combined document is resolved.
	 *
	 * @param layer  what the file has, which is changed
	 * @param below  what the files below it say together
	 * @param type   model of the document
	 * @param origin where the file is, for the message
	 * @throws ConfigException when unknown names are refused and the file gives a property twice
	 */
	public void resolveLayer(
			@NotNull JsonNode layer,
			@NotNull JsonNode below,
			@NotNull Class<?> type,
			@NotNull String origin
	) {
		resolve(layer, type, origin, DocumentPlace.root(below, true));
	}

	private void resolve(JsonNode document, Class<?> type, String origin, DocumentPlace root) {
		Findings findings = new Findings(new ArrayList<>(), new ArrayList<>());
		section(document, mapper.constructType(type), root, findings);

		if (rejects) findings.refuse(origin);
	}

	private void value(JsonNode node, JavaType type, DocumentPlace place, Findings findings) {
		if (type.isMapLikeType()) {
			if (!node.isObject()) return;

			node.properties().forEach(entry -> value(entry.getValue(), type.getContentType(), place.mapEntry(entry.getKey()), findings));
			return;
		}

		if (type.isCollectionLikeType() || type.isArrayType()) {
			for (int position = 0; node.isArray() && position < node.size(); position++) {
				JsonNode entry = node.get(position);
				String key = entryKey(place.field(), entry, type.getContentType());
				value(entry, type.getContentType(), place.listEntry(position, key), findings);
			}
			return;
		}

		section(node, type, place, findings);
	}

	private void section(JsonNode node, JavaType declaredType, DocumentPlace place, Findings findings) {
		if (!(node instanceof ObjectNode section)) return;

		JsonNode whole = place.over(section);
		Class<?> declared = declaredType.getRawClass();
		Class<?> resolved = documents.resolveType(declared, place.context(whole));
		ModelNames model = names(resolved == declared ? declaredType : mapper.constructType(resolved));
		if (model == null) return;

		boolean open = place.open() || keepsUnknown(declared) || keepsUnknown(resolved);
		Map<String, String> writtenNames = rename(section, model, declared, place, findings);
		writtenNames.forEach((name, written) -> {
			BeanPropertyDefinition property = model.property(name);
			if (property != null) {
				property(section.get(name), property, place.property(property, written, whole, open), findings);
				return;
			}

			if (!open && !model.accepts(name) && !ownedByFeature(name, declared, place))
				findings.unknown().add(place.child(name));
		});
	}

	/**
	 * Puts the values of a section under the own names of their properties, in the order they have.
	 *
	 * @return the name each value was written under, by the one it has now
	 */
	private Map<String, String> rename(
			ObjectNode section,
			ModelNames model,
			Class<?> declared,
			DocumentPlace place,
			Findings findings
	) {
		Map<String, String> writtenNames = new LinkedHashMap<>();
		Map<String, JsonNode> values = new LinkedHashMap<>();
		section.properties().forEach(entry -> {
			String written = entry.getKey();
			String name = ownedByFeature(written, declared, place) ? written : model.ownName(written);
			String chosen = model.writtenName(section, name);
			if (!name.equals(written) && !chosen.equals(written)) {
				findings.repeated().add(place.child(written) + " (also written as " + chosen + ")");
				return;
			}

			writtenNames.put(name, written);
			values.put(name, entry.getValue());
		});

		section.removeAll();
		section.setAll(values);

		return writtenNames;
	}

	private void property(JsonNode node, BeanPropertyDefinition property, DocumentPlace place, Findings findings) {
		if (!readsValueItself(property)) value(node, property.getPrimaryType(), place, findings);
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

	private @Nullable ModelNames names(JavaType type) {
		return models.computeIfAbsent(type, model -> Optional.ofNullable(ModelNames.of(mapper, model))).orElse(null);
	}

	private boolean ownedByFeature(String name, Class<?> declaredType, DocumentPlace place) {
		if (place.path().isEmpty() && reservedKeys.contains(name)) return true;

		return typeResolvers.stream().anyMatch(resolver -> resolver.ownKeys(declaredType).contains(name));
	}

	/** Returns the key of a keyed list's entry, which the entry may still give by an alias. */
	private @Nullable String entryKey(@Nullable Field list, JsonNode entry, JavaType entryType) {
		Merge merge = list == null ? null : list.getAnnotation(Merge.class);
		if (merge == null || merge.key().isEmpty() || !entry.isObject()) return null;

		ModelNames model = names(entryType);
		JsonNode key = entry.get(model == null ? merge.key() : model.writtenName(entry, merge.key()));

		return key == null || !key.isValueNode() || key.isNull() ? null : key.asText();
	}

	private static boolean keepsUnknown(Class<?> type) {
		return type.isAnnotationPresent(PreserveUnknownFields.class);
	}

	/** What a document has that {@link UnknownFieldPolicy#REJECT} refuses. */
	private record Findings(List<String> unknown, List<String> repeated) {
		void refuse(String origin) {
			List<String> problems = new ArrayList<>();
			if (!unknown.isEmpty())
				problems.add((unknown.size() == 1 ? "Unknown name in " : "Unknown names in ") + origin + ": " + String.join(", ", unknown));
			if (!repeated.isEmpty())
				problems.add("Values written twice in " + origin + ": " + String.join(", ", repeated));

			if (!problems.isEmpty()) throw new ConfigException(String.join("; ", problems));
		}
	}
}

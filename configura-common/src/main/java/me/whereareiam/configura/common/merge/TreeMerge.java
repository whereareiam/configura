package me.whereareiam.configura.common.merge;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.common.merge.defaults.ModelDefaults;
import me.whereareiam.configura.common.merge.track.TrackedDefaults;
import me.whereareiam.configura.common.model.ModelNames;
import me.whereareiam.configura.common.model.ModelProperty;
import me.whereareiam.configura.common.model.Models;
import me.whereareiam.configura.document.DocumentTypeContext;
import me.whereareiam.configura.exception.ConfigException;
import me.whereareiam.configura.type.PrimitiveDefaultPolicy;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Merges what a user wrote with the defaults of the model, key by key, following each property's
 * {@link FieldRule}. The user's values always win; the rules only decide what is added around them.
 * <p>
 * With {@link TrackedDefaults}, a value that is still the default the previous write put there is
 * not the user's: it is replaced by the current default. Every default the merge meets is recorded
 * for the next write. Fields kept as written are never tracked, and neither are the entries of a
 * map or keyed list that the defaults do not have. A section never changes its type by following:
 * when a followed value, such as a discriminator, would make the section another type than the one
 * it was merged as, the section is merged again without following.
 */
@RequiredArgsConstructor
final class TreeMerge {
	private final ObjectMapper mapper;
	private final Models models;
	private final ModelDefaults modelDefaults;
	private final PrimitiveDefaultPolicy defaultsPolicy;
	private final @Nullable TrackedDefaults tracked;

	/**
	 * Merges two objects bound to a model type.
	 *
	 * @param source       what the file has, if anything
	 * @param defaults     what the model has by default, if anything
	 * @param ownerType    model type the keys belong to
	 * @param keepsUnknown whether keys the model does not know are kept
	 * @param path         JSON Pointer of the object for tracking, or null when it is not tracked
	 */
	ObjectNode object(
			@Nullable JsonNode source,
			@Nullable JsonNode defaults,
			JavaType ownerType,
			boolean keepsUnknown,
			@Nullable String path
	) {
		ObjectNode result = mapper.createObjectNode();
		ObjectNode sourceObject = source instanceof ObjectNode object ? object : mapper.createObjectNode();
		ObjectNode defaultObject = defaults instanceof ObjectNode object ? object : mapper.createObjectNode();
		ObjectNode current = sourceObject.isEmpty() ? defaultObject : sourceObject;

		ModelNames names = models.names(ownerType);
		boolean readsAnyName = !models.tellsNames(ownerType);

		Set<String> keys = new LinkedHashSet<>();
		sourceObject.fieldNames().forEachRemaining(keys::add);
		defaultObject.fieldNames().forEachRemaining(keys::add);

		for (String key : keys) {
			JsonNode sourceValue = sourceObject.get(key);
			JsonNode defaultValue = defaultObject.get(key);
			ModelProperty property = names.property(key);
			if (sourceValue != null && sourceValue.isNull()) {
				result.set(key, sourceValue);
				continue;
			}

			if (defaultValue == null) {
				if (keepsUnknown || readsAnyName || names.reads(key)) result.set(key, sourceValue.deepCopy());
				continue;
			}

			DocumentTypeContext context = new DocumentTypeContext(
					sourceValue != null ? sourceValue : defaultValue,
					current,
					property == null ? null : property.field(),
					key,
					null,
					null
			);
			JavaType declaredType = property == null ? models.type(Object.class) : property.valueType();
			JavaType valueType = models.resolve(declaredType, context);
			boolean valueKeepsUnknown = keepsUnknown || keepsUnknown(property) || keepsUnknown(valueType.getRawClass());

			FieldRule rule = FieldRule.of(property);
			String valuePath = path == null ? null : TrackedDefaults.child(path, key);
			JsonNode merged = field(rule, property, sourceValue, defaultValue, valueType, valueKeepsUnknown, valuePath);
			if (sourceValue != null && !rule.isMap() && !rule.isKeyedList() && changesType(merged, declaredType, valueType, context))
				merged = withoutFollowing().field(rule, property, sourceValue, defaultValue, valueType, valueKeepsUnknown, valuePath);

			if (merged != null && !merged.isNull()) result.set(key, merged);
		}

		return result;
	}

	static boolean keepsUnknown(@Nullable Class<?> type) {
		return type != null && type.isAnnotationPresent(PreserveUnknownFields.class);
	}

	private static boolean keepsUnknown(@Nullable ModelProperty property) {
		return property != null && (property.annotation(PreserveUnknownFields.class) != null || property.readsValueItself());
	}

	private @Nullable JsonNode field(
			FieldRule rule,
			@Nullable ModelProperty property,
			@Nullable JsonNode source,
			JsonNode defaults,
			JavaType valueType,
			boolean keepsUnknown,
			@Nullable String path
	) {
		if (source == null && !rule.addsDefaultWhenAbsent()) return null;
		if (source != null && !rule.fillsMissing()) return source.deepCopy();

		if (rule.isMap()) return map(rule, property, source, defaults, valueType, keepsUnknown, path);
		if (rule.isKeyedList()) return keyedList(rule, property, source, defaults, valueType, keepsUnknown, path);
		if (source == null) return added(rule, property, defaults, valueType, keepsUnknown, path);
		if (source.isObject() && defaults.isObject()) return object(source, defaults, valueType, keepsUnknown, path);

		return value(source, defaults, path);
	}

	/**
	 * Adds a default the file lacks as it is. When tracked, the default is also merged with itself,
	 * only to record its values at the paths the next merge will look them up by.
	 */
	private JsonNode added(
			FieldRule rule,
			@Nullable ModelProperty property,
			JsonNode defaults,
			JavaType valueType,
			boolean keepsUnknown,
			@Nullable String path
	) {
		if (tracks(path)) field(rule, property, defaults, defaults, valueType, keepsUnknown, path);

		return defaults.deepCopy();
	}

	/**
	 * Decides a value the merge does not descend into: the user's value, unless tracking shows it is
	 * the default the previous write put there, in which case the current default takes its place.
	 */
	private JsonNode value(JsonNode source, JsonNode defaults, @Nullable String path) {
		if (!tracks(path)) return source.deepCopy();

		boolean untouched = tracked.untouched(path, source);
		tracked.record(path, defaults);

		return untouched ? defaults.deepCopy() : source.deepCopy();
	}

	private boolean tracks(@Nullable String path) {
		return tracked != null && path != null;
	}

	/** Tells whether following made a merged section resolve to another type than it was merged as. */
	private boolean changesType(
			@Nullable JsonNode merged,
			JavaType declaredType,
			JavaType mergedType,
			DocumentTypeContext context
	) {
		if (tracked == null || !tracked.follows() || merged == null || !merged.isObject()) return false;

		DocumentTypeContext result = new DocumentTypeContext(
				merged,
				context.getParentNode(),
				context.getField(),
				context.getFieldName(),
				context.getMapKey(),
				context.getKeyedListEntryKey()
		);

		return !models.resolve(declaredType, result).equals(mergedType);
	}

	/** Merges like this one, recording defaults without letting any value follow them. */
	private TreeMerge withoutFollowing() {
		return new TreeMerge(mapper, models, modelDefaults, defaultsPolicy, tracked.recordingOnly());
	}

	private ObjectNode map(
			FieldRule rule,
			ModelProperty property,
			@Nullable JsonNode source,
			JsonNode defaults,
			JavaType valueType,
			boolean keepsUnknown,
			@Nullable String path
	) {
		if (source != null && !source.isObject()) throw wrongNode(property, "a map", source);
		if (!defaults.isObject()) throw wrongNode(property, "a map", defaults);

		Map<String, JsonNode> sourceEntries = new LinkedHashMap<>();
		if (source != null) source.properties().forEach(entry -> sourceEntries.put(entry.getKey(), entry.getValue()));

		Map<String, JsonNode> defaultEntries = new LinkedHashMap<>();
		defaults.properties().forEach(entry -> defaultEntries.put(entry.getKey(), entry.getValue()));

		ObjectNode result = mapper.createObjectNode();
		entries(rule, property, sourceEntries, defaultEntries, source == null, valueType, keepsUnknown, false, path)
				.forEach(result::set);

		return result;
	}

	private ArrayNode keyedList(
			FieldRule rule,
			ModelProperty property,
			@Nullable JsonNode source,
			JsonNode defaults,
			JavaType entryType,
			boolean keepsUnknown,
			@Nullable String path
	) {
		if (source != null && !source.isArray()) throw wrongNode(property, "a list", source);
		if (!defaults.isArray()) throw wrongNode(property, "a list", defaults);

		Map<String, JsonNode> sourceEntries = source == null ? new LinkedHashMap<>() : index(rule, property, source, "file");
		Map<String, JsonNode> defaultEntries = index(rule, property, defaults, "default");

		ArrayNode result = mapper.createArrayNode();
		entries(rule, property, sourceEntries, defaultEntries, source == null, entryType, keepsUnknown, true, path)
				.values()
				.forEach(result::add);

		return result;
	}

	/**
	 * Merges the entries of a map or keyed list: the user's entries first, each completed from the
	 * default entry of the same key and the defaults of the entry type, then the default entries the
	 * user does not have, if the rule adds them or the user has no collection at all.
	 */
	private Map<String, JsonNode> entries(
			FieldRule rule,
			ModelProperty property,
			Map<String, JsonNode> sourceEntries,
			Map<String, JsonNode> defaultEntries,
			boolean sourceAbsent,
			JavaType entryType,
			boolean keepsUnknown,
			boolean list,
			@Nullable String path
	) {
		Map<String, JsonNode> result = new LinkedHashMap<>();
		for (Map.Entry<String, JsonNode> entry : sourceEntries.entrySet()) {
			String key = entry.getKey();
			JsonNode defaultEntry = defaultEntries.get(key);
			if (defaultEntry == null && rule.rejectsUnknownEntries())
				throw new ConfigException("Field " + property + " does not allow the entry '" + key + "'");

			String entryPath = path == null || defaultEntry == null ? null : TrackedDefaults.child(path, key);
			result.put(key, entry(property, key, entry.getValue(), defaultEntry, entryType, keepsUnknown, list, entryPath));
		}

		if (!rule.addsMissingEntries() && !sourceAbsent) return result;

		for (Map.Entry<String, JsonNode> entry : defaultEntries.entrySet()) {
			String key = entry.getKey();
			if (sourceEntries.containsKey(key)) continue;

			String entryPath = path == null ? null : TrackedDefaults.child(path, key);
			result.put(key, entry(property, key, null, entry.getValue(), entryType, keepsUnknown, list, entryPath));
		}

		return result;
	}

	private JsonNode entry(
			ModelProperty property,
			String key,
			@Nullable JsonNode source,
			@Nullable JsonNode keyedDefault,
			JavaType declaredType,
			boolean keepsUnknown,
			boolean list,
			@Nullable String path
	) {
		DocumentTypeContext context = new DocumentTypeContext(
				source != null ? source : keyedDefault,
				null,
				property.field(),
				property.javaName(),
				list ? null : key,
				list ? key : null
		);
		JavaType entryType = models.resolve(declaredType, context);
		JsonNode defaults = entryDefaults(modelDefaults.ofType(entryType, defaultsPolicy, context), keyedDefault, entryType, keepsUnknown);

		if (defaults == null) return source == null ? mapper.nullNode() : source.deepCopy();
		if (list && !defaults.isObject())
			throw new ConfigException("Field " + property + " is merged by key, so its entries must be objects");

		if (defaults.isObject()) {
			JsonNode merged = object(source, defaults, entryType, keepsUnknown, path);
			if (source == null || !changesType(merged, declaredType, entryType, context)) return merged;

			return withoutFollowing().object(source, defaults, entryType, keepsUnknown, path);
		}

		return value(source == null || source.isNull() ? defaults : source, defaults, path);
	}

	/** Lays the default entry of a key over the defaults every entry of that type has. */
	private @Nullable JsonNode entryDefaults(
			@Nullable JsonNode typeDefaults,
			@Nullable JsonNode keyedDefault,
			JavaType entryType,
			boolean keepsUnknown
	) {
		boolean keyed = keyedDefault != null && !keyedDefault.isNull();
		if (typeDefaults == null) return keyed ? keyedDefault.deepCopy() : null;
		if (!keyed) return typeDefaults.deepCopy();
		if (!typeDefaults.isObject() || !keyedDefault.isObject()) return keyedDefault.deepCopy();

		return object(keyedDefault, typeDefaults, entryType, keepsUnknown, null);
	}

	private Map<String, JsonNode> index(FieldRule rule, ModelProperty property, JsonNode list, String origin) {
		Map<String, JsonNode> indexed = new LinkedHashMap<>();
		for (int position = 0; position < list.size(); position++) {
			JsonNode entry = list.get(position);
			if (entry == null || !entry.isObject())
				throw new ConfigException("Field " + property + " is merged by key, but entry " + position + " of the " + origin + " list is not an object");

			JsonNode key = entry.get(rule.key());
			if (key == null || !key.isValueNode() || key.isNull() || key.asText().isBlank())
				throw new ConfigException("Field " + property + " has no '" + rule.key() + "' in entry " + position + " of the " + origin + " list");

			if (indexed.put(key.asText(), entry) != null)
				throw new ConfigException("Field " + property + " has the entry '" + key.asText() + "' twice in the " + origin + " list");
		}

		return indexed;
	}

	private static ConfigException wrongNode(ModelProperty property, String expected, JsonNode actual) {
		return new ConfigException("Field " + property + " expects " + expected + " but found " + actual.getNodeType());
	}
}

package me.whereareiam.configura.common.merge.defaults;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import me.whereareiam.configura.common.model.ModelNames;
import me.whereareiam.configura.common.model.ModelProperty;
import me.whereareiam.configura.common.model.Models;
import me.whereareiam.configura.common.model.SectionMatch;
import me.whereareiam.configura.document.DocumentTypeContext;
import me.whereareiam.configura.merge.defaults.DefaultsProvider;
import me.whereareiam.configura.type.PrimitiveDefaultPolicy;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Builds the document a model stands for when nobody has written a file yet.
 * <p>
 * The defaults of a type are what its {@link DefaultsProvider} returns for a freshly constructed
 * instance, or that instance itself when the type and its superclasses have no provider. An object
 * field left null takes the defaults of its own type, so a section does not need an initializer to
 * have defaults.
 */
@RequiredArgsConstructor
public final class ModelDefaults {
	private final ObjectMapper mapper;
	private final DefaultsProviderRegistry providers;
	private final Models models;

	/**
	 * Returns the defaults of a model instance: its own values, completed by providers and by the
	 * defaults of its sections.
	 */
	public @NotNull ObjectNode of(@NotNull Object model, @NotNull Class<?> type, @NotNull PrimitiveDefaultPolicy policy) {
		JavaType effectiveType = models.section(models.type(type), null).type();
		ObjectNode node = mapper.valueToTree(model) instanceof ObjectNode object ? object : mapper.createObjectNode();
		if (provided(effectiveType.getRawClass()) instanceof ObjectNode provided) fill(node, provided, effectiveType, policy);

		completeSections(node, effectiveType, policy);

		return node;
	}

	/**
	 * Returns the defaults of a model type, or null when the type is not a model or has none.
	 *
	 * @param type   type a section is bound to, after a feature chose it
	 * @param policy whether zeros and falses count as set where two defaults meet
	 * @return defaults, or null
	 */
	public @Nullable ObjectNode ofType(@NotNull JavaType type, @NotNull PrimitiveDefaultPolicy policy) {
		Class<?> raw = type.getRawClass();
		if (!isModel(raw) || !hasDefaults(type)) return null;

		ObjectNode node = provided(raw) instanceof ObjectNode provided ? provided : constructed(raw);
		removeNulls(node);
		completeSections(node, type, policy);

		return node.isEmpty() ? null : node;
	}

	/**
	 * Gives every section its type's defaults: all of them when it is null, what it lacks when it is
	 * set. Those of an unwrapped section go where the document has its values, among its owner's.
	 */
	private void completeSections(ObjectNode node, JavaType type, PrimitiveDefaultPolicy policy) {
		ModelNames names = models.names(type);
		for (ModelProperty property : names.held()) {
			if (property.type().isContainerType()) continue;

			String key = property.name();
			JsonNode existing = node.get(key);
			DocumentTypeContext context = new DocumentTypeContext(existing, node, property.field(), key, null, null);
			JavaType sectionType = models.section(property.type(), context).type();
			ObjectNode section = ofType(sectionType, policy);
			if (section == null) continue;

			ObjectNode unwrapped = names.unwrap(property, section);
			if (unwrapped != null) fill(node, unwrapped, type, policy);
			else if (isMissing(existing, policy)) node.set(key, section);
			else if (existing.isObject()) fill((ObjectNode) existing, section, sectionType, policy);
		}
	}

	/**
	 * Copies defaults into a document wherever it has nothing, descending into sections both have. A
	 * section of another type than its default takes the defaults of its own type instead.
	 */
	private void fill(ObjectNode target, ObjectNode defaults, JavaType type, PrimitiveDefaultPolicy policy) {
		for (Map.Entry<String, JsonNode> entry : defaults.properties()) {
			String key = entry.getKey();
			JsonNode existing = target.get(key);
			if (isMissing(existing, policy)) {
				target.set(key, entry.getValue().deepCopy());
				continue;
			}

			if (!(existing instanceof ObjectNode section) || !(entry.getValue() instanceof ObjectNode value)) continue;

			ModelProperty property = models.names(type).property(key);
			Field field = property == null ? null : property.field();
			String mapKey = type.isMapLikeType() ? key : null;
			SectionMatch match = models.match(
					models.declaredType(type, key),
					new DocumentTypeContext(section, target, field, key, mapKey, null),
					new DocumentTypeContext(value, defaults, field, key, mapKey, null)
			);

			JavaType sectionType = match.section().type();
			ObjectNode fitting = match.fits() ? value : ofType(sectionType, policy);
			if (fitting != null) fill(section, fitting, sectionType, policy);
		}
	}

	/** Runs the providers of a type and of its superclasses, most general first, over one instance. */
	@SuppressWarnings({"rawtypes", "unchecked"})
	private @Nullable JsonNode provided(Class<?> type) {
		Object instance = null;
		for (Class<?> current : hierarchy(type)) {
			DefaultsProvider provider = providers.getProvider((Class) current);
			if (provider == null) continue;

			if (instance == null) instance = instantiate(type);
			Object supplied = provider.supply(instance);
			if (supplied != null) instance = supplied;
		}

		return instance == null ? null : mapper.valueToTree(instance);
	}

	private boolean hasDefaults(JavaType type) {
		for (Class<?> current : hierarchy(type.getRawClass()))
			if (providers.getProvider(current) != null) return true;

		return !models.names(type).held().isEmpty();
	}

	private ObjectNode constructed(Class<?> type) {
		if (!hasNoArgumentConstructor(type)) return mapper.createObjectNode();

		return mapper.valueToTree(instantiate(type)) instanceof ObjectNode node ? node : mapper.createObjectNode();
	}

	private static void removeNulls(ObjectNode node) {
		List<String> nulls = new ArrayList<>();
		node.properties().forEach(entry -> {
			if (entry.getValue().isNull()) nulls.add(entry.getKey());
		});
		node.remove(nulls);
	}

	/** A primitive cannot be null, so a zero, a false or an empty list in a model may count as "not set". */
	private static boolean isMissing(@Nullable JsonNode node, PrimitiveDefaultPolicy policy) {
		if (node == null || node.isNull()) return true;
		if (policy != PrimitiveDefaultPolicy.AS_MISSING) return false;

		return (node.isNumber() && node.asDouble() == 0.0)
				|| (node.isBoolean() && !node.asBoolean())
				|| (node.isArray() && node.isEmpty());
	}

	private static boolean isModel(Class<?> type) {
		if (type == null || type.isPrimitive() || type.isArray() || type.isEnum()) return false;
		if (type.isInterface() || Modifier.isAbstract(type.getModifiers())) return false;
		if (type == Object.class || JsonNode.class.isAssignableFrom(type)) return false;

		return !CharSequence.class.isAssignableFrom(type)
				&& !Number.class.isAssignableFrom(type)
				&& Boolean.class != type
				&& Character.class != type
				&& !Collection.class.isAssignableFrom(type)
				&& !Map.class.isAssignableFrom(type)
				&& !type.getPackageName().startsWith("java.time");
	}

	private static List<Class<?>> hierarchy(Class<?> type) {
		List<Class<?>> hierarchy = new ArrayList<>();
		for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass())
			hierarchy.add(current);

		Collections.reverse(hierarchy);
		return hierarchy;
	}

	private static boolean hasNoArgumentConstructor(Class<?> type) {
		try {
			type.getDeclaredConstructor();
			return true;
		} catch (NoSuchMethodException missing) {
			return false;
		}
	}

	private static Object instantiate(Class<?> type) {
		try {
			var constructor = type.getDeclaredConstructor();
			constructor.setAccessible(true);

			return constructor.newInstance();
		} catch (Exception failure) {
			throw new IllegalStateException("Cannot create " + type.getName() + " to read its defaults", failure);
		}
	}
}

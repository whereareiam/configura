package me.whereareiam.configura.common.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.node.ObjectNode;
import me.whereareiam.configura.annotation.PreserveUnknownFields;
import me.whereareiam.configura.common.merge.LayeredDocument;
import me.whereareiam.configura.document.DocumentTypeContext;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;

/**
 * Where {@link DocumentNames} is in a document.
 *
 * @param below what the files below have there, if the document is laid over others
 * @param path  the place as the document writes it
 * @param open  whether any name is accepted there
 */
record DocumentPlace(
		@Nullable JsonNode below,
		@Nullable JsonNode parent,
		@Nullable Field field,
		@Nullable String fieldName,
		@Nullable String mapKey,
		@Nullable String entryKey,
		String path,
		boolean open
) {
	static DocumentPlace root(@Nullable JsonNode below, boolean open) {
		return new DocumentPlace(below, null, null, null, null, null, "", open);
	}

	DocumentPlace property(BeanPropertyDefinition property, String written, JsonNode parent, boolean open) {
		Field field = property.getField() == null ? null : property.getField().getAnnotated();
		boolean keepsUnknown = field != null && field.isAnnotationPresent(PreserveUnknownFields.class);

		return new DocumentPlace(belowAt(property.getName()), parent, field, property.getName(), null, null, child(written), open || keepsUnknown);
	}

	DocumentPlace mapEntry(String key) {
		return new DocumentPlace(belowAt(key), null, field, javaName(), key, null, child(key), open);
	}

	DocumentPlace listEntry(int position, @Nullable String key) {
		return new DocumentPlace(null, null, field, javaName(), null, key, path + "[" + position + "]", open);
	}

	/** Returns what a section says together with the files below, which decides its type. */
	JsonNode over(ObjectNode section) {
		if (!(below instanceof ObjectNode lower)) return section;

		LayeredDocument whole = new LayeredDocument(lower.deepCopy());
		whole.add(section);

		return whole.document();
	}

	DocumentTypeContext context(JsonNode section) {
		return new DocumentTypeContext(section, parent, field, fieldName, mapKey, entryKey);
	}

	String child(String name) {
		return path.isEmpty() ? name : path + "." + name;
	}

	private @Nullable JsonNode belowAt(String name) {
		return below == null ? null : below.get(name);
	}

	private @Nullable String javaName() {
		return field == null ? null : field.getName();
	}
}

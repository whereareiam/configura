package me.whereareiam.configura.feature.comment.document;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import me.whereareiam.configura.common.model.ModelNames;
import me.whereareiam.configura.common.model.ModelProperty;
import me.whereareiam.configura.common.model.Models;
import me.whereareiam.configura.document.DocumentTypeContext;
import me.whereareiam.configura.feature.comment.api.annotation.Comment;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects the {@link Comment}s of a model for the keys a document actually has, following the
 * document into sections, map values and list entries.
 */
@RequiredArgsConstructor
public final class CommentResolver {
	private final Models models;

	/**
	 * Resolves the comments of a document bound to the given type.
	 *
	 * @param document the document as it will be written
	 * @param type     the model type of the document
	 * @return the comments, empty when the model declares none for the document's keys
	 */
	public @NotNull DocumentComments resolve(@Nullable JsonNode document, @Nullable Class<?> type) {
		if (document == null || type == null) return DocumentComments.none();

		Map<String, List<String>> lines = new HashMap<>();
		JavaType rootType = models.section(models.type(type), new DocumentTypeContext(document, null, null, null, null, null)).type();
		Comment header = rootType.getRawClass().getAnnotation(Comment.class);
		if (header != null) lines.put("", List.of(header.value()));

		object(document, rootType, new ArrayList<>(), lines);

		return DocumentComments.of(lines);
	}

	private void object(JsonNode node, JavaType type, List<String> path, Map<String, List<String>> lines) {
		if (!node.isObject() || isOpaque(type.getRawClass())) return;

		ModelNames names = models.names(type);
		node.properties().forEach(entry -> {
			ModelProperty property = names.property(entry.getKey());
			if (property == null) return;

			path.add(entry.getKey());
			Comment comment = property.annotation(Comment.class);
			if (comment != null) lines.put(DocumentComments.key(path), List.of(comment.value()));

			value(entry.getValue(), node, property, path, lines);
			path.remove(path.size() - 1);
		});
	}

	private void value(
			JsonNode value,
			JsonNode parent,
			ModelProperty property,
			List<String> path,
			Map<String, List<String>> lines
	) {
		if (property.isMap() && value.isObject()) {
			value.properties().forEach(entry -> entry(entry.getValue(), property, entry.getKey(), entry.getKey(), path, lines));
			return;
		}

		if (property.isList() && value.isArray()) {
			for (int index = 0; index < value.size(); index++)
				entry(value.get(index), property, null, String.valueOf(index), path, lines);
			return;
		}

		DocumentTypeContext context = new DocumentTypeContext(value, parent, property.field(), property.name(), null, null);
		object(value, models.section(property.valueType(), context).type(), path, lines);
	}

	/** Collects the comments of one entry of a map or list, which has a key only in a map. */
	private void entry(
			JsonNode entry,
			ModelProperty property,
			@Nullable String mapKey,
			String step,
			List<String> path,
			Map<String, List<String>> lines
	) {
		DocumentTypeContext context = new DocumentTypeContext(entry, null, property.field(), property.javaName(), mapKey, null);

		path.add(step);
		object(entry, models.section(property.valueType(), context).type(), path, lines);
		path.remove(path.size() - 1);
	}

	/** Types whose fields are not settings of the document: the JDK's own and Jackson trees. */
	private static boolean isOpaque(Class<?> type) {
		return type.isPrimitive()
				|| type.isEnum()
				|| type.isArray()
				|| type.getName().startsWith("java.")
				|| JsonNode.class.isAssignableFrom(type);
	}
}

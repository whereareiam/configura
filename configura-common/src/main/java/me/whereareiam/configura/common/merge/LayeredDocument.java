package me.whereareiam.configura.common.merge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jetbrains.annotations.NotNull;

/**
 * Lays the documents of several files over each other into the one document they say together, before
 * any default is filled in, so a zero or false written in a lower file counts as written.
 */
public final class LayeredDocument {
	private final ObjectNode document;

	/**
	 * @param empty document the layers are added to, which it changes
	 */
	public LayeredDocument(@NotNull ObjectNode empty) {
		this.document = empty;
	}

	/**
	 * Adds a file over the ones added before. Objects are combined key by key; every other value, a
	 * list and an explicit null among them, replaces the one below it. A file without content adds
	 * nothing.
	 *
	 * @param layer what the file has
	 */
	public void add(@NotNull JsonNode layer) {
		if (layer instanceof ObjectNode object) lay(object, document);
	}

	/**
	 * Returns what the added files say together.
	 *
	 * @return combined document
	 */
	public @NotNull ObjectNode document() {
		return document;
	}

	private static void lay(ObjectNode above, ObjectNode below) {
		above.properties().forEach(entry -> {
			JsonNode covered = below.get(entry.getKey());
			if (covered instanceof ObjectNode section && entry.getValue() instanceof ObjectNode object) {
				lay(object, section);
				return;
			}

			below.set(entry.getKey(), entry.getValue().deepCopy());
		});
	}
}

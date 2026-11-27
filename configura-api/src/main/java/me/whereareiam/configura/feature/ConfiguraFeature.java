package me.whereareiam.configura.feature;

import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import me.whereareiam.configura.document.DocumentPhase;
import me.whereareiam.configura.document.DocumentTypeResolver;
import me.whereareiam.configura.document.DocumentWriteHook;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Set;

/**
 * Contributes optional Configura behavior such as type resolution, document phases, mapper
 * modules, or hooks into writing documents.
 */
public interface ConfiguraFeature {
	/**
	 * Returns additional mapper modules contributed by this feature.
	 *
	 * @param plainMapper plain mapper before feature modules are added
	 * @return contributed mapper modules
	 */
	default @NotNull List<Module> modules(@NotNull ObjectMapper plainMapper) {
		return List.of();
	}

	/**
	 * Returns document type resolvers contributed by this feature.
	 *
	 * @return contributed type resolvers
	 */
	default @NotNull List<DocumentTypeResolver> typeResolvers() {
		return List.of();
	}

	/**
	 * Returns document phases contributed by this feature.
	 *
	 * @return contributed document phases
	 */
	default @NotNull List<DocumentPhase> phases() {
		return List.of();
	}

	/**
	 * Returns the top-level document keys this feature owns. Such a key is not part of any model:
	 * Configura never binds it, and when it writes a model over an existing file it carries the
	 * key's value over from that file, ahead of the model's own values.
	 *
	 * @return reserved top-level keys
	 */
	default @NotNull Set<String> reservedKeys() {
		return Set.of();
	}

	/**
	 * Returns hooks that take part in writing documents, for example to add to what is written.
	 *
	 * @return contributed write hooks
	 */
	default @NotNull List<DocumentWriteHook> writeHooks() {
		return List.of();
	}
}

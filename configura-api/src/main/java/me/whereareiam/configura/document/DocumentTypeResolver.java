package me.whereareiam.configura.document;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Resolves an effective document type for a declared type in a structural context.
 */
public interface DocumentTypeResolver {
	/**
	 * Resolves a more specific document type for the declared type.
	 *
	 * @param declaredType declared document type
	 * @param context structural document context
	 * @return resolved type, or {@code null} when this resolver does not apply
	 */
	@Nullable Class<?> resolve(@NotNull Class<?> declaredType, @NotNull DocumentTypeContext context);

	/**
	 * Returns the keys this resolver reads itself in a section of the declared type, such as one that
	 * names the subtype. No model has to have a field for them:
	 * {@code update} and {@code merge} keep them, and
	 * {@link me.whereareiam.configura.type.UnknownFieldPolicy#REJECT} accepts them there.
	 *
	 * @param declaredType declared document type
	 * @return keys of the resolver's own, none by default
	 */
	default @NotNull Set<String> ownKeys(@NotNull Class<?> declaredType) {
		return Set.of();
	}
}

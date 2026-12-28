package me.whereareiam.configura.common.model;

import com.fasterxml.jackson.databind.JavaType;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * What one section of a document is bound to: the type the model declares there, the one a feature
 * chose for it, and the keys that have a meaning in it. A key may be read by Jackson or by the feature
 * that chose the type, which goes by the declared type.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ModelSection {
	private final Models models;
	private final JavaType declaredType;
	private final JavaType type;
	private final Set<String> ownKeys;

	/**
	 * Returns the type the model declares for the section.
	 *
	 * @return declared type, before a feature chose another
	 */
	public @NotNull JavaType declaredType() {
		return declaredType;
	}

	/**
	 * Returns the type the section is bound to.
	 *
	 * @return the declared type, with its type arguments, unless a feature chose another
	 */
	public @NotNull JavaType type() {
		return type;
	}

	/**
	 * Returns the names the section's type has.
	 *
	 * @return its names, which are not all it reads unless it {@linkplain #tellsNames() tells them}
	 */
	public @NotNull ModelNames names() {
		return models.names(type);
	}

	/**
	 * Tells whether the section is read property by property, rather than by a deserializer of its own.
	 *
	 * @return whether nothing but its names and the features' keys is read
	 */
	public boolean tellsNames() {
		return models.tellsNames(type);
	}

	/**
	 * Tells whether a feature reads a key of the section itself, such as a discriminator. The model
	 * need not have a property of that name.
	 *
	 * @param name name in the section
	 * @return whether the key is a feature's
	 */
	public boolean ownsKey(@NotNull String name) {
		return ownKeys.contains(name);
	}

	/**
	 * Tells whether a value of that name is read by anything, so that dropping it would lose it.
	 *
	 * @param name name in the section
	 * @return whether Jackson or a feature reads it
	 */
	public boolean reads(@NotNull String name) {
		return ownsKey(name) || !tellsNames() || names().reads(name);
	}
}

package me.whereareiam.configura.common.model;

import com.fasterxml.jackson.databind.JavaType;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * What a section is bound to beside what the model has there by default. A file may choose another
 * type than the default has, and the values of that default then say nothing about the section.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class SectionMatch {
	private final ModelSection section;
	private final JavaType defaultType;

	/**
	 * Returns what the section is bound to.
	 *
	 * @return the section, as the file has it, or as the default has it when the file chooses no type
	 */
	public @NotNull ModelSection section() {
		return section;
	}

	/**
	 * Returns the type of the model's default.
	 *
	 * @return its type, which is the declared one when the model has no default there
	 */
	public @NotNull JavaType defaultType() {
		return defaultType;
	}

	/**
	 * Tells whether the section and the default have the same type, so that the default can complete it.
	 *
	 * @return whether the default is one of this section
	 */
	public boolean fits() {
		return section.type().equals(defaultType);
	}

	/**
	 * Tells whether a feature chose the type of the section or of the default.
	 *
	 * @return whether either is another type than the model declares
	 */
	public boolean isChosen() {
		return !fits() || !defaultType.equals(section.declaredType());
	}
}

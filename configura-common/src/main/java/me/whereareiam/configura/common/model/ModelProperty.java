package me.whereareiam.configura.common.model;

import com.fasterxml.jackson.databind.AnnotationIntrospector;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.util.NameTransformer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.util.List;

/**
 * One property of a model type, under the name a document gives it.
 */
public final class ModelProperty {
	private final String name;
	private final BeanPropertyDefinition definition;
	private final DeserializationConfig config;
	private final boolean read;
	private final Class<?> owner;
	private final @Nullable Field field;

	ModelProperty(BeanPropertyDefinition definition, DeserializationConfig config, Class<?> owner, boolean read) {
		this(definition.getName(), definition, config, owner, read, declaredField(definition, owner));
	}

	private ModelProperty(
			String name,
			BeanPropertyDefinition definition,
			DeserializationConfig config,
			Class<?> owner,
			boolean read,
			@Nullable Field field
	) {
		this.name = name;
		this.definition = definition;
		this.config = config;
		this.owner = owner;
		this.read = read;
		this.field = field;
	}

	/** Returns the same property as a section it is unwrapped into names it. */
	ModelProperty unwrappedAs(String outerName) {
		return new ModelProperty(outerName, definition, config, owner, read, field);
	}

	/**
	 * Returns the name the property has in a document.
	 *
	 * @return its own name, not an alias
	 */
	public @NotNull String name() {
		return name;
	}

	/**
	 * Returns the name the property has in Java.
	 *
	 * @return name of its field, or the one its methods stand for
	 */
	public @NotNull String javaName() {
		return field == null ? definition.getInternalName() : field.getName();
	}

	/**
	 * Returns the field that holds the property, whose annotations say how it is merged.
	 *
	 * @return the field, or null when the property has only methods
	 */
	public @Nullable Field field() {
		return field;
	}

	/**
	 * Returns an annotation of the property's field.
	 *
	 * @param type annotation type
	 * @param <A>  annotation type
	 * @return the annotation, or null without one
	 */
	public <A extends Annotation> @Nullable A annotation(@NotNull Class<A> type) {
		return field == null ? null : field.getAnnotation(type);
	}

	/**
	 * Returns the type of the property.
	 *
	 * @return its type, with type arguments
	 */
	public @NotNull JavaType type() {
		return definition.getPrimaryType();
	}

	/**
	 * Returns the type of the sections the property holds: the values of a map, the elements of a
	 * list, or its own type.
	 *
	 * @return type of a value
	 */
	public @NotNull JavaType valueType() {
		return isMap() || isList() ? type().getContentType() : type();
	}

	/**
	 * Tells whether the property is a map, whose keys are the user's own names.
	 *
	 * @return whether it is a map
	 */
	public boolean isMap() {
		return type().isMapLikeType();
	}

	/**
	 * Tells whether the property is a list.
	 *
	 * @return whether it is a list
	 */
	public boolean isList() {
		return type().isCollectionLikeType() && List.class.isAssignableFrom(type().getRawClass());
	}

	/**
	 * Tells whether the property reads its value in another way than its type does, so nothing is known
	 * of the names in it. Annotations can do so, and so does the prefix of an unwrapped section: Jackson
	 * then expects it in the sections inside as well, though it writes them without.
	 *
	 * @return whether the property reads its value itself
	 */
	public boolean readsValueItself() {
		AnnotatedMember member = definition.getPrimaryMember();
		if (member == null) return true;
		if (!name.equals(definition.getName()) && !type().isContainerType()) return true;

		AnnotationIntrospector annotations = config.getAnnotationIntrospector();

		return annotations.findDeserializer(member) != null
				|| annotations.findContentDeserializer(member) != null
				|| annotations.findDeserializationConverter(member) != null
				|| annotations.findDeserializationContentConverter(member) != null
				|| annotations.findPropertyTypeResolver(config, member, type()) != null
				|| type().isContainerType() && annotations.findPropertyContentTypeResolver(config, member, type()) != null;
	}

	/** Tells whether Jackson takes a value for the property, rather than only writing one. */
	boolean isRead() {
		return read;
	}

	/** Returns how the names of the property's type stand in its owner, or null when it has a section of its own. */
	@Nullable NameTransformer unwrapper() {
		AnnotatedMember member = definition.getPrimaryMember();

		return member == null ? null : config.getAnnotationIntrospector().findUnwrappingNameTransformer(member);
	}

	/**
	 * Names the property in a message.
	 *
	 * @return its class and Java name
	 */
	@Override
	public String toString() {
		return (field == null ? owner : field.getDeclaringClass()).getName() + "#" + javaName();
	}

	/** Jackson leaves out a field it sets through a method when fields are not visible to it. */
	private static @Nullable Field declaredField(BeanPropertyDefinition definition, Class<?> owner) {
		if (definition.getField() != null) return definition.getField().getAnnotated();

		for (Class<?> current = owner; current != null; current = current.getSuperclass())
			for (Field field : current.getDeclaredFields())
				if (field.getName().equals(definition.getInternalName())) return field;

		return null;
	}
}

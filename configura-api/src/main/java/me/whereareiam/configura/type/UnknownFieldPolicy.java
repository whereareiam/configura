package me.whereareiam.configura.type;

/**
 * Controls how Configura handles keys present in source data but missing from the current model.
 * {@link me.whereareiam.configura.annotation.PreserveUnknownFields} accepts them for a part of a model
 * whatever the policy is.
 */
public enum UnknownFieldPolicy {
	/**
	 * Drops unknown source keys during merge/update.
	 */
	DROP,
	/**
	 * Keeps unknown source keys during merge/update.
	 */
	PRESERVE,
	/**
	 * Refuses them: {@code read}, {@code update} and {@code merge} throw a
	 * {@link me.whereareiam.configura.exception.ConfigException} that names the file and every such
	 * place, such as {@code keep.player}, and leave the file as it was. Keys a feature reserves or
	 * reads itself are accepted. A {@code @JsonAlias} is accepted too, but not beside the property's own
	 * name, where one of the two values would be dropped.
	 */
	REJECT
}

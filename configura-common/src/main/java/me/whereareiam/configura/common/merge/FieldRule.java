package me.whereareiam.configura.common.merge;

import me.whereareiam.configura.annotation.merge.Merge;
import me.whereareiam.configura.common.model.ModelProperty;
import me.whereareiam.configura.type.merge.MissingEntries;
import me.whereareiam.configura.type.merge.UnknownEntries;
import me.whereareiam.configura.type.merge.WhenAbsent;
import me.whereareiam.configura.type.merge.WhenPresent;
import org.jetbrains.annotations.Nullable;

/**
 * How one property is merged: what the {@link Merge} annotation of its field says, or the defaults without one.
 */
final class FieldRule {
	private static final FieldRule UNANNOTATED = new FieldRule(
			null,
			WhenAbsent.ADD_DEFAULT,
			WhenPresent.FILL_MISSING,
			"",
			MissingEntries.ADD,
			UnknownEntries.ALLOW
	);

	private final @Nullable ModelProperty property;
	private final WhenAbsent absent;
	private final WhenPresent present;
	private final String key;
	private final MissingEntries missingEntries;
	private final UnknownEntries unknownEntries;

	private FieldRule(
			@Nullable ModelProperty property,
			WhenAbsent absent,
			WhenPresent present,
			String key,
			MissingEntries missingEntries,
			UnknownEntries unknownEntries
	) {
		this.property = property;
		this.absent = absent;
		this.present = present;
		this.key = key;
		this.missingEntries = missingEntries;
		this.unknownEntries = unknownEntries;
	}

	static FieldRule of(@Nullable ModelProperty property) {
		if (property == null) return UNANNOTATED;

		Merge merge = property.annotation(Merge.class);
		if (merge == null)
			return new FieldRule(property, UNANNOTATED.absent, UNANNOTATED.present, "", UNANNOTATED.missingEntries, UNANNOTATED.unknownEntries);

		return new FieldRule(property, merge.absent(), merge.present(), merge.key(), merge.missingEntries(), merge.unknownEntries());
	}

	boolean addsDefaultWhenAbsent() {
		return absent == WhenAbsent.ADD_DEFAULT;
	}

	boolean fillsMissing() {
		return present == WhenPresent.FILL_MISSING;
	}

	boolean addsMissingEntries() {
		return missingEntries == MissingEntries.ADD;
	}

	boolean rejectsUnknownEntries() {
		return unknownEntries == UnknownEntries.REJECT;
	}

	boolean isMap() {
		return property != null && property.isMap();
	}

	boolean isKeyedList() {
		return property != null && property.isList() && !key.isEmpty();
	}

	String key() {
		return key;
	}
}

# Defaults and merging

`update` reads a file, completes it with the defaults of your model, binds the result and writes it
back. What the user wrote always wins; the rules on this page decide what is added around it, and
[tracked defaults](#let-untouched-values-follow-new-defaults) let values the user never changed
follow your later defaults.

## Where defaults come from

**Field initializers.**

```java
public class Settings {
	public String name = "lobby";
	public int timeout = 30;
	public Retry retry;                      // a section: takes the defaults of Retry
}

public class Retry {
	public int attempts = 3;
}
```

A section left null takes the defaults of its own type, so `retry.attempts` is 3 without an
initializer on `retry`.

**A provider**, when defaults need code or live apart from the model.

```java
public final class SettingsDefaults implements DefaultsProvider<Settings> {
	@Override
	public Settings supply(Settings settings) {
		settings.name = "lobby";
		settings.servers = List.of(server("hub"), server("arena"));
		return settings;
	}
}

Configura configura = Configura.builder()
		.defaults(SettingsDefaults.class)
		.build();
```

A provider receives a freshly constructed model and returns it filled in. Providers of superclasses
run first. At the root of a document a provider fills what the initializers left unset; for a
section, what the provider of its type returns is that section's default.

Java cannot tell an `int` or `boolean` that was never set from one set to `0` or `false`. Where two
defaults meet (a provider and an initializer, or a section's value and its type's defaults), a `0`,
a `false` or an empty list therefore counts as unset. `MergeBehavior.builder()
.primitiveDefaults(PrimitiveDefaultPolicy.PRESERVE)` turns that off. This only concerns defaults:
a `0`, `false` or `[]` a user writes in the file is always kept.

## Names

A property has the name Jackson gives it: its field's name, or what `@JsonProperty` or a `@JsonNaming`
strategy makes of it. Defaults, `@Merge` and [comments](features/COMMENTS.md) follow that name.

The properties of a `@JsonUnwrapped` section stand among those of its owner, with the prefix it gives them:

```java
@JsonNaming(PropertyNamingStrategies.KebabCaseStrategy.class)
public class Settings {
	public String serverName = "lobby";

	@JsonUnwrapped(prefix = "db-")
	public Database database;                // its host is db-host, its port db-port
}
```

Put `@Merge` on the fields inside an unwrapped section. The section itself has no name in the file, so the
annotation does nothing on the unwrapped field.

## What happens to a field

Without an annotation:

| The file | Result |
| --- | --- |
| lacks the field | the default is written |
| has a value | the user's value is kept |
| has a section | the user's values are kept and missing ones are filled in from the default |
| has a list | the user's list is taken as a whole |
| has a map | the user's entries are kept and default entries they lack are added |
| has `null` | `null` is kept |
| has a key the model does not read | it is dropped, unless the instance [keeps or refuses](#refuse-names-the-model-does-not-know) it |

`@Merge` changes this per field:

```java
public class Providers {
	@Merge(absent = WhenAbsent.LEAVE_ABSENT)
	public Session session;

	@Merge(present = WhenPresent.KEEP_AS_WRITTEN)
	public Layout layout;

	@Merge(key = "id", missingEntries = MissingEntries.OMIT)
	public List<ProviderEntry> providers;

	@Merge(unknownEntries = UnknownEntries.REJECT)
	public Map<String, Listener> listeners;
}
```

| Option | Values | Effect |
| --- | --- | --- |
| `absent` | `ADD_DEFAULT` (default), `LEAVE_ABSENT` | Whether a field the file lacks is written. `LEAVE_ABSENT` keeps an optional section out of the file until the user adds it; from then on it is filled like any other. |
| `present` | `FILL_MISSING` (default), `KEEP_AS_WRITTEN` | Whether what the user left out below a field they wrote is filled in. `KEEP_AS_WRITTEN` takes a section, list or map exactly as it is in the file. |
| `key` | property name | Makes a list of objects keyed: entries of the file and of the default are matched by this property and merged one by one. Entries without it, or two with the same value, fail the load. |
| `missingEntries` | `ADD` (default), `OMIT` | For a map or keyed list the file has: whether default entries the user does not have are added. When the file has no such map or list at all, the whole default is used either way. |
| `unknownEntries` | `ALLOW` (default), `REJECT` | For a map or keyed list: whether entries the default does not have are accepted. |

Each entry of a map or keyed list is completed from the default entry with the same key and from the
defaults of the entry's type, so an entry the user adds on their own still gets its type's defaults.

A section or entry the user made another [subtype](features/POLYMORPHIC.md#defaults-of-the-chosen-subtype) than
the default has takes the defaults of its own type; nothing of the default is filled in.

A key an `@JsonAnySetter` takes is read, so it is kept. So is one a feature reads, such as the discriminator
of a [polymorphic](features/POLYMORPHIC.md#the-discriminator-in-the-file) section, whether or not the model has a field for it. Nothing is dropped from a value with a deserializer
of its own, or read through Jackson's `@JsonTypeInfo`, since only the deserializer knows its names.

`@PreserveUnknownFields` on a class or a field keeps keys the model does not know, below that point.
`MergeBehavior.builder().unknownFields(UnknownFieldPolicy.PRESERVE)` does so for a whole instance.

### Refuse names the model does not know

A misspelled name is dropped like any other unknown key, and `update` writes the default in its place.
Where that would do harm, let the instance refuse such a file:

```java
Configura configura = Configura.builder()
		.mergeBehavior(MergeBehavior.builder()
				.unknownFields(UnknownFieldPolicy.REJECT)
				.build())
		.build();
```

`read`, `update` and `merge` then throw a `ConfigException` that names every such place, and the file
stays as it was:

```text
Unknown names in config/settings.yml: keep.player, servers[1].adress
```

- The whole document is looked at: sections, the entries of lists and maps, and fields marked
  `KEEP_AS_WRITTEN`. The keys of a map are names of the user's own;
  [`unknownEntries`](#what-happens-to-a-field) restricts those.
- `@PreserveUnknownFields` still accepts any key below that point. So does a model with a Jackson
  `@JsonAnySetter` or `@JsonIgnoreProperties(ignoreUnknown = true)`, for its own keys.
- Reserved keys of a feature and the discriminator of a [polymorphic](features/POLYMORPHIC.md) section
  are accepted.
- A [`@JsonAlias`](#rename-a-field) is accepted. A file that has it beside the property's own name is
  refused, since one of the two values would be dropped.
- A value with a deserializer of its own, or read through Jackson's `@JsonTypeInfo`, is not looked into.
- `save` and `write` take their values from the model and replace the file without this check.

### Rename a field

Give the field its new name and list the old one as a Jackson `@JsonAlias`. Files that still use the old
name keep their value:

```java
public class Settings {
	@JsonAlias("motd")
	public String greeting = "Welcome";
}
```

`update` reads `motd: Hello` as the user's `greeting` and writes it back as `greeting: Hello`. `read` and
`merge` take the value the same way.

- This holds at every level: sections, the entries of lists and maps, the `key` of a keyed list, and
  fields marked `KEEP_AS_WRITTEN`, whose values stay as written.
- When a file has both names, the property's own name wins, wherever it stands in the file, and `update`
  drops the alias. Of several aliases, the first one in the annotation wins.
  [`REJECT`](#refuse-names-the-model-does-not-know) refuses such a file instead.
- Among [files laid over each other](#lay-files-over-each-other), a later file wins whichever name it uses.
- With [tracked defaults](#let-untouched-values-follow-new-defaults), a value found under an alias is kept
  as the user's, even when it is only the default an earlier release wrote there.
- A value with a deserializer of its own, or read through Jackson's `@JsonTypeInfo`, is not looked into.

The rules describe the file. A model's field initializers still run when Jackson constructs it, so
after `KEEP_AS_WRITTEN` on `layout: {}` the file stays `{}` while the bound `Layout` has its
initializer values. Use a provider for defaults that must not appear on a bound object unasked.

## Let untouched values follow new defaults

By default a value in the file is kept, even when it is only the default an earlier release wrote
there. Improve a message in the next release and every existing file keeps the old wording. Build
the instance with `trackDefaults()` to tell the two apart:

```java
Configura configura = Configura.builder()
		.defaults(MessagesDefaults.class)
		.trackDefaults()
		.build();

Messages messages = configura.update("languages/en/messages", Messages.class);
```

Each `update` then records the defaults it wrote, as fingerprints, in a hidden file beside the
document: `languages/en/.configura/messages.yml.defaults.json`. On the next `update`:

| The file | Result |
| --- | --- |
| lacks the value | the default is written, as always |
| has the default recorded for it | the current default replaces it |
| has anything else | it is the user's and is kept |

A user's edit therefore stays through every later release, and an untouched value moves with your
defaults. When the user changes a value back to the recorded default, it follows again.

Tracking works on the values the merge decides one by one: a value, a whole list without a `key`,
and each value inside sections, map entries and keyed list entries. For example, with this change
between two releases:

```java
// Release 1
public Map<String, String> lines = Map.of("join", "{player} joined");

// Release 2
public Map<String, String> lines = Map.of("join", "{player} joined the game");
```

a file that still says `join: "{player} joined"` is updated, and one where the user wrote
`join: "{player} arrived"` is not. A map or keyed list entry your defaults no longer have is left
as it is in the file.

A section never changes its type by itself. When a [polymorphic](features/POLYMORPHIC.md) section's
default moves to another type, a file still holding the old default keeps its type and its values,
and gets nothing of the new default, because that would mix the fields of two types. The user switches
the type by editing the section. Values inside a section follow as usual when it has the type of the
default, or when the user chose its type; they then follow the defaults of that type.

Some values must never change by themselves, such as a server address the user may have left at
its default on purpose. Mark them with `@Merge(present = WhenPresent.KEEP_AS_WRITTEN)`; a value
already in the file then stays, with nothing recorded for it.

The record is only a hint, so a missing, unreadable or corrupt one never loses an edit: every value
the file has is kept, as without tracking, and a fresh record is written. This is also what happens
on the first tracked `update` of a file written before you enabled tracking. Values still equal to
the current default are recorded then, and follow from the release after.

Only `update` reads and writes the record. Keep the `.configura` directory with the document when
you copy or move it; without it the next `update` keeps every value.

## Lay files over each other

An application that serves several tenants can keep shared settings in one file and let each tenant
change some of them in its own:

```java
Settings settings = configura.merge(
		List.of(shared.resolve("settings"), tenant.resolve("settings")),
		new Settings()
);
```

The files are combined before any default is filled in, a later one over the earlier ones:

- a section or map is combined key by key, so the tenant's file holds only what it changes;
- any other value replaces the one below it. A list is taken as a whole, also one with a `key`;
- `null` clears the value below it;
- a missing or empty file adds nothing.

What none of the files has takes the model's value. Nothing is written, since the result belongs to no
single file. `readNode(paths)` gives the combined document itself, with the names as the files write them.

## Which method merges

| Method | Reads the file | Applies defaults | Writes |
| --- | --- | --- | --- |
| `update(path, type)` | yes | yes, and moves untouched values when [tracking](#let-untouched-values-follow-new-defaults) | yes |
| `merge(path, model)` | yes | yes, with the model's values as defaults | no |
| `merge(paths, model)` | yes, [all of them](#lay-files-over-each-other) | yes, with the model's values as defaults | no |
| `save(path, model)` | only for keys a feature reserves | yes, into the model's values | yes |
| `read(path, type)` | yes | no | no |
| `write(path, model)` | no | no | yes |

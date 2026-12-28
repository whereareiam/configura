## Polymorphic Models

The polymorphic feature resolves a base type to a subtype based on a discriminator or inference rules.

### Annotation-based polymorphism

```java
import me.whereareiam.configura.feature.polymorphic.api.annotation.Polymorphic;

@Polymorphic(
		discriminator = "type",
		mappings = {
				@Polymorphic.Type(value = "SYMBOL", target = SymbolTrigger.class),
				@Polymorphic.Type(value = "REGEX", target = RegexTrigger.class),
				@Polymorphic.Type(value = "COMMAND", target = CommandTrigger.class)
		},
		defaultValue = "SYMBOL"
)
class TriggerBase {
	public String type;
}
```

Wire the feature:

```java
import me.whereareiam.configura.Config;
import me.whereareiam.configura.Configura;
import me.whereareiam.configura.feature.polymorphic.PolymorphicFeature;

Configura config = Config.builder()
		.feature(PolymorphicFeature.defaults())
		.build();
```

### Builder-based registration

```java
PolymorphicFeature feature = PolymorphicFeature.defaults();
feature.register(TriggerBase.class)
		.discriminator("type")
		.map("SYMBOL", SymbolTrigger.class)
		.map("REGEX", RegexTrigger.class)
		.defaultValue("SYMBOL")
		.build();

Configura config = Config.builder()
		.feature(feature)
		.build();
```

### Inference-only

```java
feature.register(InferBase.class)
		.inferByField("servers", InferServers.class)
		.inferByField("worlds", InferWorlds.class)
		.build();
```

### How a subtype is chosen

For each document node bound to the base type, the first rule that applies decides:

1. The node has the discriminator as text: the mapping of that value.
2. The node has no discriminator, or one that is not text: the mapping of `defaultValue`.
3. The first `inferBy` field the node has.
4. `defaultTarget`.

Values are matched exactly, including case.

A base type may be a target of its own mapping, and a base type that is not abstract is also what
a node without a discriminator is bound to when no rule applies.

### The discriminator in the file

A subtype does not need a field for the discriminator. `update` and `merge` keep the one the user wrote, and
a value without one, such as a default, is written with the value of the mapping closest to its class:

```java
class Settings {
	public Storage storage = new FileStorage();   // written with "type: FILE"
}
```

This holds where the base type is declared: a field, or the entries of a list or map. A field declared as a
subtype needs no discriminator and gets none, and neither does a subtype written as the root of a document.

### Defaults of the chosen subtype

`update` and `merge` fill a section with the defaults of the subtype the file chose, also when the model's
default is another one:

```java
class Settings {
	public Storage storage = new FileStorage();   // folder = "data"
}
```

```yaml
storage:
  type: SQLITE      # the user's choice
  timeout: 30       # added: a default of SqliteStorage, never "folder"
```

- The defaults come from the subtype's field initializers or its `DefaultsProvider`. What the model set on its own
  default, such as a value of the base type, is not carried over to another subtype.
- A field without a default, such as `public Storage storage;`, is filled the same way once the file chooses a
  subtype. So are the entries of a map or keyed list and the root of a document.
- A section without the discriminator that a rule still gives a subtype, such as `defaultValue`, keeps that subtype
  even when the model's default is another.
- An empty section, or one no rule gives a subtype while the base type is abstract, takes the model's default with
  its subtype.

### When no subtype can be chosen

Loading fails with a `ConfigException` instead of guessing. Inside a larger document the message
says where the node is.

| The node | Message |
| --- | --- |
| names a value without a mapping, and neither inference nor `defaultTarget` applies | `Unknown 'type' value 'ORACLE' for com.example.Storage at /storages/1; accepted values: SQLITE, POSTGRES` |
| has no discriminator, no rule applies, and the base type is abstract or an interface | `Cannot choose a subtype of com.example.Storage: 'type' is missing; accepted values: SQLITE, POSTGRES` |
| has none of the inference fields of a base type without a discriminator, and that type is abstract or an interface | `Cannot choose a subtype of com.example.Scope: it has none of the fields servers, worlds` |

The exception is the cause of the `ConfigException` that `read`, `update` and `merge` throw for the
file; for a node inside a document Jackson adds the property chain in between.

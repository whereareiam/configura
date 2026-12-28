---
version: 3.1.0
---

# Configura 3.1.0 - Misspelled Names and Layered Files

An application can now refuse a configuration file with a name its model does not know: with
`UnknownFieldPolicy.REJECT`, `read`, `update` and `merge` name every such place, such as `keep.player`, and leave
the file as it was. Several files can be merged into one model, such as shared settings with one tenant's own over
them, and a field can be renamed without losing what users wrote under its old name.

## Upgrading

- No code has to change, and unknown names are still dropped unless you set `REJECT`.
- `update` now keeps a value written under a Jackson `@JsonAlias` and writes it back under the field's own name.
  Before, it replaced the value with the default. When a file has both names, the field's own name wins and the
  alias is removed from the file.
- `read` follows the same order. Before, the name that stood last in the file won.
- `update` and `merge` now keep values under names given by `@JsonNaming` or `@JsonUnwrapped`, and what a
  `@JsonAnySetter` or a deserializer of its own reads. `@Merge` and `@Comment` take effect on such fields.
- `update` no longer writes a second section Jackson never reads, such as `server:` for an unwrapped `server`. It
  removes one that 3.0.0 wrote; with `REJECT`, delete it from the file first.
- `update` drops the key of a `@JsonIgnore` field, which the model never reads.
- `update` and `merge` keep the discriminator of a polymorphic section when its subtype has no field for it, and
  write the discriminator of a default that does not set one.
- `update` and `merge` fill a polymorphic section with the defaults of the subtype the file chose. Before, they added
  those of the model's default, such as `color` of an `A` in a section the user made a `B`, and could turn a section
  without a discriminator into the default's subtype. What 3.0.0 added this way is dropped by the next `update`; with
  `REJECT`, delete it from the file first.
- A value the model sets on its default is no longer filled into a section of another subtype. Set it in the
  subtype's own initializer or `DefaultsProvider` when both need it.
- A polymorphic field without a default is now completed too, so `update` may add keys to such a section.

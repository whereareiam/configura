---
version: 3.0.0
---

# Configura 3.0.0 - Tracked Defaults and Java Modules

Configuration files can now follow new defaults: with `trackDefaults()`, a value nobody changed takes the
default of the new release, and every value a user edited stays as written. Immutable models, such as records
downgraded to an older Java, are read through their constructor, and every jar is a Java module of its own, so
Configura loads on the module path.

## Upgrading

- `ConfiguraFeature` moved from `me.whereareiam.configura` to `me.whereareiam.configura.feature`.
  Change the import of every feature you wrote:
  `import me.whereareiam.configura.feature.ConfiguraFeature;`.
- Every jar is a named Java module (`Automatic-Module-Name`) and no two jars share a package, so
  Configura loads on the module path, for example as game libraries on NeoForge. The names are
  `me.whereareiam.configura`, `me.whereareiam.configura.api`, `me.whereareiam.configura.common` and
  `me.whereareiam.configura.feature.<feature>` with `.api` for a feature's API, such as
  `me.whereareiam.configura.feature.comment.api`.

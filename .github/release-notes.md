---
version: 2.2.0
---

# Configura 2.2.0 - [Short subtitle]

[1-2 sentence summary of the release.]

## Upgrading

- `ConfiguraFeature` moved from `me.whereareiam.configura` to `me.whereareiam.configura.feature`.
  Change the import of every feature you wrote:
  `import me.whereareiam.configura.feature.ConfiguraFeature;`.
- Every jar is a named Java module (`Automatic-Module-Name`) and no two jars share a package, so
  Configura loads on the module path, for example as game libraries on NeoForge. The names are
  `me.whereareiam.configura`, `me.whereareiam.configura.api`, `me.whereareiam.configura.common` and
  `me.whereareiam.configura.feature.<feature>` with `.api` for a feature's API, such as
  `me.whereareiam.configura.feature.comment.api`.

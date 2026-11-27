import org.gradle.api.provider.Property

/**
 * The Java module a project's jar is, named in its manifest as `Automatic-Module-Name` so that the
 * jar loads as a named module on the module path.
 */
interface JavaModuleExtension {
	/**
	 * The module name, such as `me.whereareiam.configura.api`. Every project with Java sources
	 * names its module.
	 */
	val name: Property<String>
}

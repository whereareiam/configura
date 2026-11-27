import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.jar.JarFile

/**
 * Checks that the jars of the build are clean Java modules together: each names its module, no two
 * name the same module, and no package is shipped by two of them. A package split between two jars
 * cannot be loaded from the module path.
 */
abstract class ModulePackagesCheck : DefaultTask() {
	/** The jars the build publishes. */
	@get:Classpath
	abstract val modules: ConfigurableFileCollection

	/** The report of the modules and their packages, written when the check passes. */
	@get:OutputFile
	abstract val report: RegularFileProperty

	@TaskAction
	fun check() {
		val problems = mutableListOf<String>()
		val packageOwners = sortedMapOf<String, MutableList<String>>()
		val moduleOwners = sortedMapOf<String, MutableList<String>>()

		for (jar in modules.files.sortedBy(File::getName)) {
			JarFile(jar).use { file ->
				val moduleName = file.manifest?.mainAttributes?.getValue("Automatic-Module-Name")
				if (moduleName == null)
					problems += "${jar.name} names no module: its manifest has no Automatic-Module-Name."
				else
					moduleOwners.getOrPut(moduleName) { mutableListOf() } += jar.name

				file.entries().asSequence()
					.map { it.name }
					.filter { it.endsWith(".class") && !it.startsWith("META-INF/") && it.contains('/') }
					.filter { it.substringAfterLast('/') != "module-info.class" }
					.map { it.substringBeforeLast('/').replace('/', '.') }
					.toSortedSet()
					.forEach { packageOwners.getOrPut(it) { mutableListOf() } += jar.name }
			}
		}

		moduleOwners.filterValues { it.size > 1 }
			.forEach { (name, jars) -> problems += "Module $name is named by ${jars.joinToString()}." }
		packageOwners.filterValues { it.size > 1 }
			.forEach { (name, jars) -> problems += "Package $name is shipped by ${jars.joinToString()}." }

		if (problems.isNotEmpty())
			throw GradleException(
				"The jars are not clean Java modules:\n" + problems.joinToString("\n") { "- $it" }
			)

		report.get().asFile.writeText(
			packageOwners.entries.joinToString("\n", postfix = "\n") { (name, jars) -> "$name ${jars.single()}" }
		)
	}
}

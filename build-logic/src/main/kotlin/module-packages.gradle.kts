// Applied to the root project: checks the jars of every published project together.
plugins {
	base
}

val checkModulePackages = tasks.register<ModulePackagesCheck>("checkModulePackages") {
	description = "Checks that every published jar names its Java module and that no package is shipped by two jars."
	group = LifecycleBasePlugin.VERIFICATION_GROUP
	report.set(layout.buildDirectory.file("reports/module-packages.txt"))
}

subprojects {
	val subproject = this
	pluginManager.withPlugin("publish") {
		checkModulePackages.configure {
			modules.from(subproject.tasks.named("jar"))
		}
	}
}

tasks.named("check") {
	dependsOn(checkModulePackages)
}

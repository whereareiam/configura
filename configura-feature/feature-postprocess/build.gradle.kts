plugins {
    id("publish")
}

javaModule {
    name = "me.whereareiam.configura.feature.postprocess"
}

group = "me.whereareiam.configura.feature"

dependencies {
    api(project(":configura-feature:feature-postprocess:api"))
    implementation(project(":configura-api"))
    testImplementation(project(":configura"))
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            artifactId = "postprocess"
        }
    }
}

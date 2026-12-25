import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	java
	kotlin("jvm") version "2.3.0"
	id("xyz.jpenilla.run-paper") version "2.3.1"
	`maven-publish`
}

group = "io.github.team-sneakymouse"

version = providers.exec {
	workingDir(rootDir)
	commandLine("git", "show", "-s", "--format=%ct:%h", "--abbrev=12", "HEAD")
}.standardOutput.asText.map { commit ->
	val (timestamp, hash) = commit.trim().split(":", limit = 2)
	val date = DateTimeFormatter.ofPattern("yyyy.MM.dd").withZone(ZoneOffset.UTC)
		.format(Instant.ofEpochSecond(timestamp.toLong()))
	"$date-$hash"
}.get()

repositories {
	maven {
		url = uri("https://plugins.gradle.org/m2/")
	}
	maven {
		url = uri("https://repo.extendedclip.com/content/repositories/placeholderapi/")
	}
	mavenCentral()
	maven("https://repo.papermc.io/repository/maven-public/")
	maven("https://maven.sneakyrp.com/sneakymouse")
}

dependencies {
	implementation("org.jetbrains.kotlin:kotlin-stdlib:2.3.0")
	compileOnly("io.papermc.paper:paper-api:26.2.build.+")
	compileOnly("me.clip:placeholderapi:2.11.5")
	compileOnly("io.github.team-sneakymouse:sneakyutils:2026.11.21-004234a9a835")
	// soft: Paladin Squire Badge license (SneakyWishesApi.hasLicense)
	compileOnly("io.github.team-sneakymouse:sneakywishes:2026.11.10-78665e140963") { isTransitive = false }
	// soft: duty tracking (DutyChangedEvent) hears character switches and carried squire badges
	compileOnly("io.github.team-sneakymouse:sneakycharactermanager-paper:2026.11.21-298ecf5699b6") { isTransitive = false }
	// optional at runtime: the Duel Disks' card bonuses (cards/CardBonus)
	compileOnly("io.github.team-sneakymouse:sneakycardgames:2026.12.25-724dbe84e2fe") { isTransitive = false }
	compileOnly("io.github.team-sneakymouse:sneakyitems:2026.11.18-96c4561272da") { isTransitive = false }
	compileOnly("io.github.team-sneakymouse:sneakyvariables:2026.11.17-986d278ae7a9") { isTransitive = false }
}

tasks.processResources {
	inputs.property("version", project.version.toString())
	filesMatching("paper-plugin.yml") {
		expand("version" to project.version.toString())
	}
}

tasks.jar {
	archiveBaseName.set(rootProject.name)
	manifest {
		attributes["Main-Class"] = "net.sneakydispatch.SneakyDispatch"
	}

	from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
	duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

sourceSets {
	main {
		// Non-standard resources dir (src/resources); keep in sync if files move.
		java.srcDir("src/main/kotlin")
		resources.srcDir(file("src/resources"))
	}
}

java {
	toolchain {
		languageVersion.set(JavaLanguageVersion.of(25))
	}
	withSourcesJar()
}

kotlin {
	compilerOptions {
		jvmTarget.set(JvmTarget.JVM_25)
	}
}

tasks {
	runServer {
		minecraftVersion("26.2")
	}
}

publishing {
	publications {
		create<MavenPublication>("maven") {
			artifactId = rootProject.name
			from(components["java"])
			pom {
				name.set("SneakyDispatch")
				description.set("Paper plugin for dispatching Paladins on the LoM2 server")
				url.set("https://github.com/Team-Sneakymouse/SneakyDispatch")
				properties.put("sneakyrp.deployment.type", "paper-plugin")
				scm {
					url.set("https://github.com/Team-Sneakymouse/SneakyDispatch")
					connection.set("scm:git:https://github.com/Team-Sneakymouse/SneakyDispatch.git")
				}
			}
		}
	}
	repositories {
		maven {
			name = "sneakyrp"
			url = uri("https://maven.sneakyrp.com/sneakymouse")
			credentials(PasswordCredentials::class)
			authentication {
				create<org.gradle.authentication.http.BasicAuthentication>("basic")
			}
		}
	}
}

tasks.withType<PublishToMavenRepository>().configureEach {
	dependsOn(tasks.check)
}

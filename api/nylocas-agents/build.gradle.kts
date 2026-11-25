plugins { `java-library` }

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
}

// Freeze each training invocation independently of concurrent strategy edits.
providers.gradleProperty("nylo.policySource").orNull?.let { source ->
    sourceSets.main { java.setSrcDirs(listOf(source)) }
}

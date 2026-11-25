plugins {
    id("base-conventions")
    id("integration-test-suite")
}

configurations.named("integrationImplementation") {
    extendsFrom(configurations.implementation.get())
}

tasks.named<Test>("integration") {
    systemProperty("junit.jupiter.execution.parallel.enabled", false)
    providers.gradleProperty("nylo.queuedDamageForecast").orNull?.let {
        systemProperty("nylo.queuedDamageForecast", it)
    }
}

dependencies {
    implementation(libs.rsprot.api)
    implementation(libs.rsprot.shared)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.nylocasAgents)
    implementation(projects.api.net)
    implementation(projects.api.invPlugin)
    implementation(projects.api.combat.combatCommons)
    implementation(projects.api.registry)
    implementation(projects.api.route)
    implementation(projects.api.specials)
    implementation(projects.api.spells)
    implementation(projects.api.weapons)
    implementation(projects.content.areas.dungeons.nylocas)
    implementation(projects.content.interfaces.prayerTab)
    implementation(projects.content.other.specialWeapons)
    implementation(projects.content.other.specialAttacks)
    implementation(projects.content.skills.magic.spellAttacks)
    implementation(projects.content.skills.magic.utilitySpells)
    implementation(projects.content.other.consumables)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.combat.combatWeapon)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.api.spellsAutocast)
    integrationImplementation(projects.content.other.consumables)
}

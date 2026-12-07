plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.detekt)
    `java-test-fixtures`
    jacoco
}

kotlin {
    jvmToolchain(17)
}

jacoco {
    toolVersion = libs.versions.jacoco.get()
}

dependencies {
    testImplementation(libs.junit)
}

val protocolDoc = rootProject.file("docs/protocol.md")

tasks.test {
    maxHeapSize = "512m"
    // The tests parse the worked examples and tables in the protocol document.
    inputs.file(protocolDoc)
    systemProperty("velocast.protocolDoc", protocolDoc.absolutePath)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.jacocoTestReport)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.82".toBigDecimal()
            }
        }
    }
}

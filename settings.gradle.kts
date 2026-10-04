rootProject.name = "hyperraft"

include(
    "hyperraft-tools",
    "hyperraft-core",
    "hyperraft-consensus",
    "hyperraft-replication",
    "hyperraft-storage",
    "hyperraft-transport",
    "hyperraft-transport-aeron",
    "hyperraft-discovery",
    "hyperraft-runtime",
    "hyperraft-server",
    "hyperraft-observability",
    "hyperraft-client",
    "hyperraft-control-plane",
    "hyperraft-control-app",
    "hyperraft-spring-boot-starter",
    "hyperraft-integration-test"
)

// Keep the long-running benchmark module out of normal builds.
// Opt in only when benchmark work is intentionally resumed.
if (providers.gradleProperty("includeBenchmark").orNull == "true") {
    include("hyperraft-benchmark")
}

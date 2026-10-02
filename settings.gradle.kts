rootProject.name = "hyperraft"

include(
    "hyperraft-core",
    "hyperraft-consensus",
    "hyperraft-replication",
    "hyperraft-storage",
    "hyperraft-transport",
    "hyperraft-transport-aeron",
    "hyperraft-discovery",
    "hyperraft-runtime",
    "hyperraft-server",
    "hyperraft-client",
    "hyperraft-spring-boot-starter",
    "hyperraft-integration-test"
    ,"hyperraft-benchmark"
)

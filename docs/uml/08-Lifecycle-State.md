# Lifecycle State UML

```mermaid
stateDiagram-v2
 [*] --> STARTING
 STARTING --> RECOVERING
 RECOVERING --> RUNNING
 RUNNING --> QUIESCING: graceful shutdown / drain
 QUIESCING --> RUNNING: transfer fails / abort
 QUIESCING --> STOPPING: barriers satisfied
 STOPPING --> STOPPED
 RUNNING --> FAILED: crash / kill -9
 QUIESCING --> FAILED: crash
```

```mermaid
flowchart LR
 A["Leader RUNNING"] --> B("Enter QUIESCING") --> C("Stop new Commands") --> D("Select caught-up voter") --> E{"Target caught up?"}
 E -->|No| ABORT["Return RUNNING"]
 E -->|Yes| F("Request leadership transfer") --> G{"New Leader confirmed?"}
 G -->|No| ABORT
 G -->|Yes| H("Shutdown barrier") --> I("Complete durability/apply") --> J("Stop Agents/resources") --> K["STOPPED"]
```
